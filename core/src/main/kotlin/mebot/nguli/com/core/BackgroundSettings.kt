package mebot.nguli.com.core

/** Only this screen's settings can be changed by its autosave queue. The shared AI budget is not one of them. */
data class BackgroundSettings(
    val enabled: Boolean, val notifications: Boolean, val hours: Int, val quietStart: Int, val quietEnd: Int,
    val wifiOnly: Boolean, val batteryNotLow: Boolean, val batches: Int, val reading: ReadingPreferences,
) {
    companion object {
        fun from(s: FeedState) = BackgroundSettings(s.backgroundEnabled || s.notifications, s.notifications,
            s.refreshHours, s.quietStartHour, s.quietEndHour, s.backgroundWifiOnly, s.backgroundBatteryNotLow,
            s.prefetchBatches, s.readingPreferences)
    }

    fun writeTo(s: FeedState) = s.copy(backgroundEnabled = enabled, notifications = enabled && notifications,
        refreshHours = hours, quietStartHour = quietStart, quietEndHour = quietEnd, backgroundWifiOnly = wifiOnly,
        backgroundBatteryNotLow = batteryNotLow, prefetchBatches = batches, readingPreferences = reading)

    fun changesSchedule(next: BackgroundSettings) = enabled != next.enabled ||
        (next.enabled && (hours != next.hours || wifiOnly != next.wifiOnly || batteryNotLow != next.batteryNotLow))
}
