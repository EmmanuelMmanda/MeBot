package mebot.nguli.com.ui

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.work.testing.WorkManagerTestInitHelper
import mebot.nguli.com.R
import mebot.nguli.com.core.FeedState
import mebot.nguli.com.core.Settings
import mebot.nguli.com.feed.FeedTestApplication
import mebot.nguli.com.feed.FeedViewModel
import mebot.nguli.com.ui.feed.DeliveryPreferencesScreen
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = FeedTestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MeBotDeliveryPreferencesUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val restoration = StateRestorationTester(compose)
    private val app get() = compose.activity.application as FeedTestApplication
    private var models = ViewModelStore()
    private val selected = mutableStateOf<FeedViewModel?>(null)
    private val visible = mutableStateOf(true)

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        runBlocking { app.feedRepository.update { FeedState(timezone = "Africa/Dar_es_Salaam", personalSeedApplied = true) } }
        selected.value = model(models)
        compose.waitUntil(10_000) { selected.value!!.ui.value.state != null }
    }

    @After fun tearDown() {
        models.clear()
        Dispatchers.resetMain()
    }

    @Test fun backgroundIsOptionalAndSavingDoesNotChangeTheSharedAiBudget() {
        show()
        compose.onNodeWithTag("delivery-enabled").assertIsOff().performClick()
        compose.onNodeWithTag("connection-request-allowance").assertDoesNotExist()
        compose.onNodeWithTag("delivery-interval-12").performScrollTo().performClick()
        compose.onNodeWithTag("background-wifi").performScrollTo().assertIsOn().performClick()
        screenshot("mebot-0.8.2-background")
        compose.onNodeWithTag("delivery-save").assertDoesNotExist()
        awaitWrites()
        assertEquals(28, current().dailyRequestLimit)
        assertEquals(12, current().refreshHours)
        assertTrue(current().backgroundEnabled)
        assertFalse(current().backgroundWifiOnly)
        assertFalse(current().notifications)
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("delivery-interval-12").performScrollTo().assertIsSelected()
    }

    @Test fun invalidIntervalDoesNotSaveAndAValidCorrectionKeepsExistingBudgetAndUsage() {
        runBlocking { app.feedRepository.update { it.copy(dailyRequestLimit=12, requestsToday=9, refreshHours=2) } }
        compose.waitUntil(10_000) { selected.value!!.ui.value.state?.dailyRequestLimit == 12 }
        show()
        compose.onNodeWithTag("delivery-interval-custom").performScrollTo().assertIsSelected()
        compose.onNodeWithTag("delivery-interval-input").performScrollTo().assertTextContains("2").performTextReplacement("0")
        compose.onNodeWithTag("reading-notification-preview").performScrollTo().performClick()
        awaitWrites()
        assertFalse(current().readingPreferences.notificationPreview)
        assertEquals(2, current().refreshHours)
        compose.onNodeWithText(compose.activity.getString(R.string.background_hour_range, 1, 24, 2)).assertExists()
        compose.onNodeWithTag("delivery-interval-input").performScrollTo().performTextReplacement("4")
        compose.onNodeWithTag("delivery-quiet-start").performScrollTo().performTextReplacement("9")
        compose.onNodeWithTag("delivery-quiet-end").performScrollTo().performTextReplacement("9")
        compose.onNodeWithTag("delivery-save").assertDoesNotExist()
        awaitWrites()
        assertEquals(4, current().refreshHours)
        assertEquals(12, current().dailyRequestLimit)
        assertEquals(9, current().requestsToday)
        assertEquals(9, current().quietStartHour)
        assertEquals(9, current().quietEndHour)
    }

    @Test fun invalidSecondDigitExplainsWhichIntervalWillBeUsedAfterBack() {
        show()
        compose.onNodeWithTag("delivery-interval-custom").performScrollTo().performClick()
        val field = compose.onNodeWithTag("delivery-interval-input").performScrollTo()
        field.performTextReplacement("2")
        field.performTextReplacement("25")
        awaitWrites()
        compose.onNodeWithText(compose.activity.getString(R.string.background_hour_range, 1, 24, 2))
            .performScrollTo().assertIsDisplayed()
        compose.runOnIdle { visible.value = false }
        assertEquals(2, current().refreshHours)
        compose.runOnIdle { visible.value = true }
        compose.onNodeWithTag("delivery-interval-input").performScrollTo().assertTextContains("2")
    }

    @Test fun immediateBackAndFreshModelReopenTheLastOfRapidEditsWithoutSave() {
        show()
        compose.onNodeWithTag("delivery-interval-12").performScrollTo().performClick()
        compose.onNodeWithTag("delivery-interval-24").performScrollTo().performClick()
        compose.onNodeWithTag("background-battery").performScrollTo().assertIsOn().performClick()
        compose.runOnIdle { visible.value = false }
        awaitWrites()
        val fresh = ViewModelStore()
        val reopened = model(fresh)
        compose.waitUntil(10_000) { reopened.ui.value.state != null }
        compose.runOnIdle { models.clear(); models = fresh; selected.value = reopened; visible.value = true }
        compose.onNodeWithTag("delivery-interval-24").performScrollTo().assertIsSelected()
        compose.onNodeWithTag("background-battery").performScrollTo().assertIsOff()
        assertEquals(24, current().refreshHours)
        assertFalse(current().backgroundBatteryNotLow)
        assertEquals(28, current().dailyRequestLimit)
    }

    @Test fun freshModelFinishesAnInterruptedScheduleFromPersistedSettings() {
        runBlocking { app.feedRepository.update { it.copy(backgroundEnabled = true, refreshHours = 12,
            backgroundSchedulePending = true) } }
        val fresh = ViewModelStore()
        val reopened = model(fresh)
        compose.waitUntil(10_000) { reopened.ui.value.state != null && !current().backgroundSchedulePending }
        val scheduled = androidx.work.WorkManager.getInstance(app).getWorkInfosForUniqueWork("mebot-feed").get()
        assertTrue(scheduled.any { !it.state.isFinished })
        assertEquals(12, current().refreshHours)
        fresh.clear()
    }

    @Test fun rejectedWriteRollsBackWithoutDroppingTheFollowingValidEdit() {
        show()
        val vm = selected.value!!
        compose.runOnIdle {
            vm.changeBackground { it.copy(hours = 25) } // Bypass the field to exercise repository rejection.
            vm.changeBackground { it.copy(wifiOnly = false) }
        }
        awaitWrites()
        assertEquals(6, current().refreshHours)
        assertFalse(current().backgroundWifiOnly)
        compose.onNodeWithText(compose.activity.getString(R.string.background_write_retry)).assertExists()
        compose.onNodeWithTag("delivery-interval-6").performScrollTo().assertIsSelected()
        compose.onNodeWithTag("delivery-interval-12").performScrollTo().performClick()
        awaitWrites()
        assertEquals(12, current().refreshHours)
        compose.onNodeWithText(compose.activity.getString(R.string.background_write_retry)).assertDoesNotExist()
    }

    private fun awaitWrites() {
        compose.waitUntil(10_000) { selected.value!!.ui.value.pendingBackground == null }
    }

    @Test @Config(qualifiers="sw-rTZ-w320dp-h800dp-xhdpi")
    fun narrowLargeTextKeepsBackgroundControlsReachable() {
        show(largeText=true)
        compose.onNodeWithTag("delivery-enabled").assertIsOff().performClick()
        compose.onNodeWithTag("delivery-interval-custom").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("background-wifi").performScrollTo().assertIsDisplayed()
        screenshot("mebot-0.8.2-background-sw")
        compose.onNodeWithTag("delivery-quiet-start").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("delivery-quiet-end").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("reading-auto-more").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("reading-notification-preview").performScrollTo().assertIsDisplayed()
        screenshot("mebot-0.8.3-reading-sw")
        compose.onNodeWithTag("delivery-save").assertDoesNotExist()
    }

    @Test fun presentationChangesAreAtomicPersistedAndDoNotGrantBackgroundPermission() {
        show()
        compose.onNodeWithTag("reading-auto-more").performScrollTo().assertIsOn()
        compose.onNodeWithTag("reading-notification-preview").performScrollTo()
        screenshot("mebot-0.8.3-reading")
        compose.onNodeWithTag("reading-auto-more").performScrollTo().performClick()
        compose.onNodeWithTag("reading-notification-preview").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            selected.value!!.ui.value.state?.readingPreferences?.let { !it.autoLoadMore && !it.notificationPreview } == true
        }
        assertFalse(current().readingPreferences.autoLoadMore)
        assertFalse(current().readingPreferences.notificationPreview)
        assertFalse(current().notifications)
        assertFalse(current().backgroundEnabled)
        assertEquals(28, current().dailyRequestLimit)
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("reading-auto-more").performScrollTo().assertIsOff()
        compose.onNodeWithTag("reading-notification-preview").performScrollTo().assertIsOff()
    }

    private fun show(largeText: Boolean = false) {
        restoration.setContent {
            val vm = selected.value!!
            val ui by vm.ui.collectAsState()
            MeBotTheme(if (largeText) Settings(theme = "dark", language = "sw") else Settings()) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, if (largeText) 1.3f else 1f)) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        if (visible.value) DeliveryPreferencesScreen(ui, vm)
                    }
                }
            }
        }
    }

    private fun current() = runBlocking { app.feedRepository.current() }
    private fun model(store: ViewModelStore): FeedViewModel =
        ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))[FeedViewModel::class.java].also {
            assertSame(app, it.getApplication<FeedTestApplication>())
        }

    private fun screenshot(name: String) {
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        val image = compose.runOnIdle {
            val window = compose.activity.window
            val view = window.decorView
            view.invalidate()
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
                var result: Int? = null
                PixelCopy.request(window, it, { status -> result = status }, Handler(Looper.getMainLooper()))
                assertEquals(PixelCopy.SUCCESS, result)
            }
        }
        val file = File("build/outputs/screenshots/$name.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
