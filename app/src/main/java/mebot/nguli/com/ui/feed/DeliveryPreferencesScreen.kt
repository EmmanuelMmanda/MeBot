package mebot.nguli.com.ui.feed

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import mebot.nguli.com.core.BackgroundSettings
import mebot.nguli.com.R
import mebot.nguli.com.feed.FeedUiState
import mebot.nguli.com.feed.FeedViewModel
import mebot.nguli.com.ui.*

/** Background preferences never overwrite the independent, atomic AI request allowance. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeliveryPreferencesScreen(ui: FeedUiState, vm: FeedViewModel, onConnection: (() -> Unit)? = null) {
    val state = ui.state ?: return
    val context = LocalContext.current
    val prefs = ui.pendingBackground ?: BackgroundSettings.from(state)
    val presets = listOf(1, 3, 6, 12, 24)
    var customHours by rememberSaveable { mutableStateOf(prefs.hours !in presets) }
    var denied by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        vm.changeBackground { it.copy(notifications = granted && it.enabled) }
    }
    ScreenContainer {
        ScreenTitle(stringResource(R.string.feed_delivery), stringResource(R.string.background_intro))
        if (ui.backgroundError != null) {
            Text(stringResource(if (ui.backgroundError == "schedule") R.string.background_schedule_retry
                else R.string.background_write_retry), color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (ui.backgroundError == "schedule") TextButton(onClick = { vm.retryBackgroundSchedule() }) {
                Text(stringResource(R.string.feed_retry))
            }
        } else if (ui.pendingBackground != null) {
            Text(stringResource(R.string.delivery_saving), style = MaterialTheme.typography.bodySmall)
        }
        AppCard {
            SettingsToggle(stringResource(R.string.background_refresh), prefs.enabled, true, "delivery-enabled") { on ->
                vm.changeBackground { it.copy(enabled = on, notifications = on && it.notifications) }
            }
            Text(stringResource(R.string.background_system_timing), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (state.lastRefreshMillis > 0) Text(stringResource(R.string.feed_updated, relativeTime(state.lastRefreshMillis)), style = MaterialTheme.typography.labelMedium)
            OutlinedButton(onClick = vm::refresh, enabled = !ui.refreshing, modifier = Modifier.fillMaxWidth().testTag("background-refresh-now")) {
                Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.background_refresh_now))
            }
        }
        AppCard {
            Text(stringResource(R.string.feed_refresh_interval), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEach { n -> FilterChip(prefs.hours == n && !customHours,
                    onClick = { customHours = false; vm.changeBackground { it.copy(hours = n) } },
                    label = { Text(stringResource(R.string.delivery_interval_hours, n)) }, modifier = Modifier.heightIn(min = 48.dp).testTag("delivery-interval-$n")) }
                FilterChip(customHours, onClick = { customHours = true }, label = { Text(stringResource(R.string.delivery_limit_custom)) }, modifier = Modifier.heightIn(min = 48.dp).testTag("delivery-interval-custom"))
            }
            if (customHours) HourField(prefs.hours, 1..24, R.string.delivery_interval_custom_label,
                Modifier.fillMaxWidth().testTag("delivery-interval-input")) { hour -> vm.changeBackground { it.copy(hours = hour) } }
            Text(stringResource(R.string.background_batches), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.background_batches_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { (1..3).forEach { n -> FilterChip(prefs.batches == n,
                onClick = { vm.changeBackground { it.copy(batches = n) } }, label = { Text(n.toString()) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("background-batches-$n")) } }
        }
        AppCard {
            Text(stringResource(R.string.background_conditions), style = MaterialTheme.typography.titleMedium)
            SettingsToggle(stringResource(R.string.background_wifi), prefs.wifiOnly, true, "background-wifi") { on -> vm.changeBackground { it.copy(wifiOnly = on) } }
            SettingsToggle(stringResource(R.string.background_battery), prefs.batteryNotLow, true, "background-battery") { on -> vm.changeBackground { it.copy(batteryNotLow = on) } }
            Text(stringResource(R.string.background_interactive_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AppCard {
            SettingsToggle(stringResource(R.string.background_notifications), prefs.notifications, prefs.enabled, "background-notifications") { checked ->
                if (checked && Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                else { denied = false; vm.changeBackground { it.copy(notifications = checked && it.enabled) } }
            }
            Text(stringResource(R.string.feed_delivery_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (denied) Text(stringResource(R.string.feed_permission_denied), color = MaterialTheme.colorScheme.error)
            Text(stringResource(R.string.feed_quiet_hours), style = MaterialTheme.typography.titleSmall)
            val configuration = LocalConfiguration.current
            val startField: @Composable (Modifier) -> Unit = { modifier ->
                HourField(prefs.quietStart, 0..23, R.string.feed_quiet_start, modifier.testTag("delivery-quiet-start")) {
                    hour -> vm.changeBackground { it.copy(quietStart = hour) }
                }
            }
            val endField: @Composable (Modifier) -> Unit = { modifier ->
                HourField(prefs.quietEnd, 0..23, R.string.feed_quiet_end, modifier.testTag("delivery-quiet-end")) {
                    hour -> vm.changeBackground { it.copy(quietEnd = hour) }
                }
            }
            if (configuration.screenWidthDp < 360 || configuration.fontScale > 1.15f) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { startField(Modifier.fillMaxWidth()); endField(Modifier.fillMaxWidth()) }
            } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { startField(Modifier.weight(1f)); endField(Modifier.weight(1f)) }
            Text(stringResource(R.string.delivery_quiet_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AppCard {
            Text(stringResource(R.string.reading_presentation_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.reading_presentation_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SettingsToggle(stringResource(R.string.reading_auto_more), prefs.reading.autoLoadMore, true, "reading-auto-more") {
                val checked = it
                vm.changeBackground { it.copy(reading = it.reading.copy(autoLoadMore = checked)) }
            }
            SettingsToggle(stringResource(R.string.reading_activity_details), prefs.reading.showActivityDetails, true, "reading-activity-details") {
                val checked = it
                vm.changeBackground { it.copy(reading = it.reading.copy(showActivityDetails = checked)) }
            }
            SettingsToggle(stringResource(R.string.reading_notification_images), prefs.reading.notificationImages, true, "reading-notification-images") {
                val checked = it
                vm.changeBackground { it.copy(reading = it.reading.copy(notificationImages = checked)) }
            }
            SettingsToggle(stringResource(R.string.reading_notification_preview), prefs.reading.notificationPreview, true, "reading-notification-preview") {
                val checked = it
                vm.changeBackground { it.copy(reading = it.reading.copy(notificationPreview = checked)) }
            }
            Text(stringResource(R.string.reading_notification_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onConnection != null) Surface(onClick = onConnection, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Row(Modifier.fillMaxWidth().padding(18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Tune, null); Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.feed_request_limit), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.background_allowance_link), style = MaterialTheme.typography.bodySmall)
                }; Icon(Icons.Outlined.ChevronRight, null)
            }
        }
        ui.error?.let { FeedStatus(it) }

    }
}

@Composable
private fun HourField(value: Int, range: IntRange, label: Int, modifier: Modifier, onValid: (Int) -> Unit) {
    // Only an incomplete or invalid edit lives in the field. Valid changes go to the ViewModel
    // at the input event, never a composable timer that Back or rotation could cancel.
    var invalid by rememberSaveable { mutableStateOf<String?>(null) }
    OutlinedTextField(value = invalid ?: value.toString(), onValueChange = { input ->
        if (input.length <= 2 && input.all(Char::isDigit)) {
            val number = input.toIntOrNull()
            if (number != null && number in range) { invalid = null; onValid(number) }
            else invalid = input
        }
    }, label = { Text(stringResource(label)) }, isError = invalid != null,
        supportingText = if (invalid != null) ({ Text(stringResource(R.string.background_hour_range, range.first, range.last, value),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }) else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = modifier)
}

@Composable
internal fun SettingsToggle(label: String, checked: Boolean, enabled: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked, onChange, enabled = enabled, modifier = Modifier.testTag(tag).semantics { contentDescription = label })
    }
}
