#!/usr/bin/env bash
# Disposable emulator only. Never points at a user's phone, reads accounts or signs a release.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"
evidence="$root/device-qa-evidence"
mkdir -p "$evidence"
git rev-parse HEAD > "$evidence/source-commit.txt"
git diff --stat > "$evidence/local-change-summary.txt"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
[[ -n "$SDK" && -x "$SDK/emulator/emulator" ]] || { echo 'Official Android SDK/emulator is required.' >&2; exit 2; }
# Explicit emulator serial prevents accidentally operating any attached physical device.
export ANDROID_SERIAL=emulator-5580
export ANDROID_AVD_HOME="${RUNNER_TEMP:-$evidence}/mebot-jobs-avd"
mkdir -p "$ANDROID_AVD_HOME"
export PATH="$SDK/platform-tools:$SDK/emulator:$PATH"
AVDMANAGER=$(command -v avdmanager || true)
[[ -n "$AVDMANAGER" ]] || { echo 'avdmanager is required.' >&2; exit 2; }
TEST_CLASS=mebot.nguli.com.ui.jobs.JobsDeviceJourneyTest
[[ -f app/src/androidTest/java/mebot/nguli/com/ui/jobs/JobsDeviceJourneyTest.kt ]] || {
  echo 'Device journey test is missing. Do not substitute a host-rendered preview for device verification.' >&2; exit 2;
}
# Report the actual acceleration capability without altering host security or /dev/kvm permissions.
acceleration=on
emulator_env=()
if ! "$SDK/emulator/emulator" -accel-check > "$evidence/acceleration.txt" 2>&1; then
  # Android's official CPU emulation keeps this a real instrumented Android journey.
  # It is slower, but does not loosen host device permissions or replace assertions.
  acceleration=off
  # Emulator 37.3 requires explicit software CPU opt-in even with -accel off.
  # Scope it to the disposable process, never to Gradle or the host.
  emulator_env+=(ANDROID_I_WANT_MY_TCG=yes)
  printf '\nUsing software CPU emulation; host security settings are unchanged.\n' >> "$evidence/acceleration.txt"
fi
python3 scripts/prepare-build.py
gradle :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug --no-daemon --max-workers=2 --stacktrace > "$evidence/build.log" 2>&1
printf 'no\n' | "$AVDMANAGER" create avd --force --name MeBotJobsQA --package 'system-images;android-35;google_apis;x86_64' --device pixel_2 > "$evidence/avd.log" 2>&1
echo "Starting isolated API 35 emulator (acceleration=$acceleration)"
env "${emulator_env[@]}" "$SDK/emulator/emulator" @MeBotJobsQA -port 5580 -no-window -no-audio -no-boot-anim -no-snapshot -wipe-data -gpu swiftshader_indirect -accel "$acceleration" -cores 2 > "$evidence/emulator.log" 2>&1 &
emulator_pid=$!
# adb can otherwise wait forever for an emulator that already exited.
device() { timeout --kill-after=3s 20s adb -s "$ANDROID_SERIAL" "$@"; }
cleanup() {
  kill -0 "$emulator_pid" 2>/dev/null || return 0
  device logcat -d -t 3000 > "$evidence/logcat.txt" 2>&1 || true
  device pull /sdcard/Android/data/mebot.nguli.com.debug/files/jobs-device-qa "$evidence/" >/dev/null 2>&1 || true
  device emu kill >/dev/null 2>&1 || true
  kill "$emulator_pid" 2>/dev/null || true
}
trap cleanup EXIT
booted=false
boot_deadline=$((SECONDS + 1800))
while (( SECONDS < boot_deadline )); do
  kill -0 "$emulator_pid" 2>/dev/null || { echo 'Emulator exited before boot.' >&2; exit 3; }
  if [[ "$(device shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]]; then booted=true; break; fi
  sleep 2
done
[[ "$booted" == true ]] || { echo 'Emulator boot timeout.' >&2; exit 3; }
echo "Android booted after $SECONDS s"
device shell input keyevent 82
# Disable connectivity only inside this disposable emulator; all fixture data is local.
# sys.boot_completed can precede telephony registration on the software CPU.
# Wait for both offline commands to succeed before installing/running test code.
offline_ready=false
for _ in $(seq 1 36); do
  if timeout --kill-after=3s 15s adb -s "$ANDROID_SERIAL" shell svc wifi disable >> "$evidence/offline-setup.log" 2>&1 &&
      timeout --kill-after=3s 15s adb -s "$ANDROID_SERIAL" shell svc data disable >> "$evidence/offline-setup.log" 2>&1; then
    offline_ready=true
    break
  fi
  kill -0 "$emulator_pid" 2>/dev/null || { echo 'Emulator exited during service readiness.' >&2; exit 3; }
  sleep 5
done
[[ "$offline_ready" == true ]] || { echo 'Android network services did not become ready; no tests were run.' >&2; exit 3; }
device shell wm size 720x1440
device shell wm density 320
# This fixed disposable serial is the only device passed to the Gradle connected test runner.
for variant in phone-light phone-dark-large-text tablet-light; do
  echo "Starting $variant at $SECONDS s"
  case "$variant" in
    phone-light) device shell wm size 720x1440; device shell wm density 320; device shell settings put system font_scale 1.0 ;;
    phone-dark-large-text) device shell wm size 720x1440; device shell wm density 320; device shell settings put system font_scale 1.5 ;;
    tablet-light) device shell wm size 1200x1920; device shell wm density 240; device shell settings put system font_scale 1.0 ;;
  esac
  gradle :app:connectedDebugAndroidTest --no-daemon --max-workers=2 \
    -Pandroid.testInstrumentationRunnerArguments.class="$TEST_CLASS" \
    -Pandroid.testInstrumentationRunnerArguments.qaVariant="$variant" --stacktrace > "$evidence/instrumentation-$variant.log" 2>&1
done
device pull /sdcard/Android/data/mebot.nguli.com.debug/files/jobs-device-qa "$evidence/"
# Keep this exact discovery-journey set aligned with JobsDeviceJourneyTest.capture calls.
expected_captures=(
  01-roles 02-skills 03-location 04-review 05-matches 06-restored-matches
  07-detail 08-restored-detail 09-saved 10-fresh-launch-detail 12-ai-consent-not-sent
)
for variant in phone-light phone-dark-large-text tablet-light; do
  directory="$evidence/jobs-device-qa/$variant"
  for capture in "${expected_captures[@]}"; do
    [[ -s "$directory/$capture.png" ]] || { echo "Missing native screenshot for $variant: $capture.png" >&2; exit 4; }
  done
  actual=$(find "$directory" -name '*.png' -type f -printf '%f\n' | LC_ALL=C sort)
  expected=$(printf '%s.png\n' "${expected_captures[@]}" | LC_ALL=C sort)
  [[ "$actual" == "$expected" ]] || { echo "Unexpected native screenshot filename set for $variant." >&2; exit 4; }
done
printf 'Instrumented journey completed; screenshots still require human/model visual inspection.\n' > "$evidence/RESULT.txt"
