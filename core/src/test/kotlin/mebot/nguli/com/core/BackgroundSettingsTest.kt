package mebot.nguli.com.core

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class BackgroundSettingsTest {
    @Test fun independentEditsPreserveUsageAndExistingPreferences() {
        val initial = FeedState(dailyRequestLimit = 12, requestsToday = 9, quietStartHour = 22)
        val first = BackgroundSettings.from(initial).copy(hours = 3).writeTo(initial)
        val concurrent = first.copy(requestsToday = 10)
        val second = BackgroundSettings.from(concurrent).copy(enabled = true, wifiOnly = false).writeTo(concurrent)
        assertEquals(3, second.refreshHours)
        assertEquals(12, second.dailyRequestLimit)
        assertEquals(10, second.requestsToday)
        assertEquals(22, second.quietStartHour)
        assertFalse(second.notifications)
    }

    @Test fun normalizeLegacyEnableStateAndDoNotRearmAlertsAfterDisable() {
        val legacy = FeedState(notifications = true, backgroundEnabled = false)
        val on = BackgroundSettings.from(legacy)
        assertTrue(on.enabled)
        val off = on.copy(enabled = false, notifications = false).writeTo(legacy)
        assertFalse(off.notifications)
        assertTrue(on.changesSchedule(BackgroundSettings.from(off)))
        assertFalse(BackgroundSettings.from(off).copy(enabled = true).writeTo(off).notifications)
    }

    @Test fun onlyEffectiveWorkerChangesRequireRescheduling() {
        val off = BackgroundSettings.from(FeedState())
        assertFalse(off.changesSchedule(off.copy(hours = 2, wifiOnly = false)))
        val on = off.copy(enabled = true)
        assertTrue(off.changesSchedule(on))
        assertTrue(on.changesSchedule(on.copy(hours = 8)))
        assertTrue(on.changesSchedule(on.copy(wifiOnly = false)))
        assertTrue(on.changesSchedule(on.copy(batteryNotLow = false)))
        assertFalse(on.changesSchedule(on.copy(quietEnd = 19, notifications = true, batches = 2,
            reading = on.reading.copy(notificationPreview = false))))
    }
}
