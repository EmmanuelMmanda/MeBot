# Test the Android reading layout

[Get MeBot QA for Android 8 or later](https://github.com/EmmanuelMmanda/MeBot/releases/tag/v0.10.2-portfolio-qa) · [View the exact source](https://github.com/EmmanuelMmanda/MeBot/tree/7a458da90c7912cc478e06966baae88760d3ad15)

This is a separate test app, not an update to MeBot. Keep your current app and its data. Use sample information and leave real accounts disconnected.

## Install

1. From **Assets**, choose `MeBot-0.10.2-portfolio-qa.apk`. The source archives are for developers.
2. Compare the file's SHA-256 with the value below. Open the APK. If Android asks to update or replace your regular MeBot, cancel.
3. Open **MeBot QA**. Choose English or Kiswahili and continue with the public feed. A fresh install has no saved stories. Internet access is needed to load new public listings.

## Five checks on your phone

| Try this | What to check |
| --- | --- |
| Open Feed, then a story with a source | The original link, publisher and relevant dates belong to that story. |
| Save the story, reopen Saved, then switch offline | The saved reading remains available. External source pages may still need a connection. |
| Open Jobs, then return to Feed | Jobs is a separate destination. Topics remain available from the feed filters and profile. |
| Change language or appearance under You, then reopen the app | Your choice persists. Back from App lock returns to the view you opened it from. |
| Open MeBot without a provider, then open and cancel Connect AI | Nothing is sent just by opening the screen. No answer or connected status is invented. |

<p align="center"><a href="screenshots/portfolio-qa/phone-profile.png"><img src="screenshots/portfolio-qa/phone-profile.png" width="205" alt="Your profile with settings and app lock"></a>
<a href="screenshots/portfolio-qa/phone-about.png"><img src="screenshots/portfolio-qa/phone-about.png" width="205" alt="Optional reading preferences, region and time zone"></a>
<a href="screenshots/portfolio-qa/phone-connect.png"><img src="screenshots/portfolio-qa/phone-connect.png" width="205" alt="AI connection options and daily limit"></a></p>

**Profile · Reading preferences · AI connection.** The screenshots show the Android app with sample data. The connection screen shows choices, not a successful sign-in.

To finish testing, uninstall only **MeBot QA**. This removes the preview's local data. [Install or update the regular app](INSTALL.md).

## Check the file

| Item | Value |
| --- | --- |
| Package | `mebot.nguli.com.portfolioqa` |
| Version | `0.10.2-portfolio-qa` (code 29) |
| Bytes | 20,848,862 |
| APK SHA-256 | `e4805c2b39062984d631a61a695e9f6bcf4412461f95121e4407162eef3e796a` |
| QA certificate SHA-256 | `3e2bc1b0778861036e632c8ed81c423fda64ea5a66de8b644ca60a91036420d4` |
| App source | `7a458da90c7912cc478e06966baae88760d3ad15` |

On Windows, run `Get-FileHash .\MeBot-0.10.2-portfolio-qa.apk -Algorithm SHA256` in the download folder. This package has a test signature. It cannot replace a production install.

## Developer notes

The preview builds on the Jobs branch at `8a039f54a61a8a697688e660278eb53546bd6809`. The source tag pins the Android code; the reading guide and gallery are maintained separately. To inspect or build from the exact tagged code in a fresh directory, use Java 17, Android SDK 36 and Build Tools 35.0.0.

```sh
git clone --branch v0.10.2-portfolio-qa --single-branch https://github.com/EmmanuelMmanda/MeBot.git mebot-reading-qa
cd mebot-reading-qa
git rev-parse HEAD
python3 scripts/prepare-build.py
./gradlew :core:test :app:assemblePreview
./gradlew :app:testPreviewUnitTest --tests '*EditorialReadingJourneyTest' --tests '*Onboarding099ShellTest' --tests '*MeBotShowcase099JourneyTest' --tests '*Settings092JourneyTest'
```

A local preview uses your own test certificate. Its bytes and signature will differ from the published APK.

The recorded run passed 296 core tests and 14 selected Android UI tests. The six gallery images come from the API 35 Robolectric runs of `EditorialReadingJourneyTest`, using an example grant notice, not a live account. The layouts exercised include an English phone, a narrow Kiswahili phone and a dark tablet. These checks do not establish physical-device compatibility, live provider access, overnight alarm delivery or production upgrade behavior.
