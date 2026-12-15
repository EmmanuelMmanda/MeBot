package mebot.nguli.com.ui

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import mebot.nguli.com.MainActivity
import mebot.nguli.com.R
import mebot.nguli.com.core.*
import mebot.nguli.com.feed.FeedTestApplication
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Launch real routes with isolated data. The preview must never silently connect a provider. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = FeedTestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorialReadingJourneyTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val app get() = compose.activity.application as FeedTestApplication


    @Test fun compactPhone() = read("en", "light", "phone")
    @Test @Config(qualifiers = "sw-rTZ-w320dp-h800dp-xhdpi")
    fun narrowSwahiliPhone() = read("sw", "light", "narrow-sw")
    @Test @Config(qualifiers = "w900dp-h1024dp-xhdpi")
    fun darkTablet() = read("en", "dark", "tablet-dark")

    private fun read(language: String, theme: String, device: String) {
        compose.waitForIdle()
        val sw = language == "sw"
        val story = FeedItem(id = "reading", moduleId = "opportunities",
            kind = "opportunities",
            title = if (sw) "Jinsi ya kusoma tangazo la ufadhili" else "How to read a grant notice",
            summary = if (sw) "Angalia nani anastahili, tarehe ya mwisho na nyaraka zinazohitajika."
                else "Check who can apply, when applications close and which documents to prepare.",
            sourceName = if (sw) "Mfano" else "Example", sourceUrl = "https://example.com/grants")
        runBlocking {
            app.feedEngine.disconnect()
            app.repository.update { AppState(profile = Profile(onboardingComplete = true),
                settings = Settings(language = language, theme = theme)) }
            app.feedRepository.update { FeedState(onboardingComplete = true, region = "Tanzania", timezone = "Africa/Dar_es_Salaam",
                setup099 = Setup099State(stage = Setup099Stage.COMPLETE, preferredConnectionEntry099 = Setup099ConnectionEntry.CHATGPT),
                interestsConfigured = true,
                quickGuideSeen = true, personalSeedApplied = true, lastRefreshMillis = System.currentTimeMillis(),
                modules = listOf(FeedModule(id = "opportunities", kind = "opportunities")),
                items = listOf(story), savedIds = setOf(story.id)) }
        }
        waitForTag("feed-screen")
        compose.onNodeWithTag("feed-search").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithTag("feed-all-modules").assertIsDisplayed().assertHasClickAction()
        for (id in listOf("feed", "jobs", "ai", "saved", "you")) {
            compose.onNodeWithTag("nav-$id").assertIsDisplayed().assertHasClickAction()
                .assertWidthIsAtLeast(MeBotTokens.TouchTarget).assertHeightIsAtLeast(MeBotTokens.TouchTarget)
        }
        capture("$device-feed")
        compose.onNodeWithTag("item-reading").performClick()
        waitForTag("detail-screen")
        compose.onNodeWithTag("detail-save").assertHasClickAction()
        compose.onNodeWithTag("detail-share").assertHasClickAction()
        compose.onNodeWithTag("detail-source").assertIsDisplayed().assertHasClickAction()
        capture("$device-reading")
        back()
        waitForTag("feed-screen")
        compose.onNodeWithTag("feed-screen").performScrollToNode(hasTestTag("feed-saved-library"))
        compose.onNodeWithTag("feed-saved-library").performClick()
        waitForTag("saved-library")
        compose.onNodeWithTag("nav-saved").assertIsSelected()
        compose.onNodeWithTag("nav-ai").performClick()
        waitForTag("ai-workspace")
        compose.onNodeWithTag("workspace-send").assertIsNotEnabled()
        compose.onNodeWithTag("workspace-model").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithTag("setup-notice-missing_ai").assertDoesNotExist()
        compose.onAllNodesWithText(text(R.string.feed_connect)).assertCountEquals(1)
        capture("$device-question")
        compose.onNodeWithTag("nav-you").performClick()
        waitForTag("you-context")
        capture("$device-profile")
        compose.onNodeWithTag("you-context").performClick()
        waitForTag("context-screen")
        compose.onNodeWithTag("context-region").assertIsDisplayed()
        capture("$device-about")
        back()
        waitForTag("you-context")
        compose.onNodeWithTag("you-app-lock").performScrollTo().performClick()
        waitForTag("app-lock-settings")
        compose.activityRule.scenario.recreate()
        waitForTag("app-lock-settings")
        back()
        waitForTag("you-context")
        compose.onNodeWithTag("nav-you").assertIsSelected()
        compose.onNodeWithText(text(R.string.feed_connection)).performScrollTo().performClick()
        waitForTag("connection-screen")
        compose.onNodeWithTag("chatgpt-sign-in").assertIsDisplayed()
        compose.onNodeWithTag("connection-continue").assertDoesNotExist()
        compose.onNodeWithTag("connection-key").assertDoesNotExist()
        capture("$device-connect")
        compose.onNodeWithTag("connection-api-alternative").performScrollTo().performClick()
        compose.onNodeWithTag("chatgpt-sign-in-alternative-099").assertDoesNotExist()
        compose.onNodeWithTag("connection-key").performScrollTo().performTextInput("only-a-fixture")
        compose.onNodeWithTag("connection-connect").performScrollTo().assertIsEnabled()
        compose.activityRule.scenario.recreate()
        waitForTag("connection-key")
        compose.onNodeWithTag("connection-connect").performScrollTo().assertIsNotEnabled()
        val state = runBlocking { app.feedRepository.current() }
        assertEquals(AiConnection(), state.connection)
        assertEquals(setOf(story.id), state.savedIds)
        assertEquals(0, state.requestsToday)
    }

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
    private fun text(resource: Int) = compose.activity.getString(resource)
    private fun waitForTag(tag: String) {
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun capture(name: String) {
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val window = compose.activity.window
        val view = window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        var status = -1
        compose.runOnUiThread { PixelCopy.request(window, bitmap, { status = it }, Handler(Looper.getMainLooper())) }
        compose.waitUntil(10_000) { status != -1 }
        assertEquals(PixelCopy.SUCCESS, status)
        File("build/outputs/screenshots/editorial/$name.png").also { it.parentFile!!.mkdirs() }
            .outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
    }
}
