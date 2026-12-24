package com.vayunmathur.youpipe.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelStore
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.youpipe.R
import com.vayunmathur.youpipe.Route
import com.vayunmathur.youpipe.data.SubscriptionDatabase
import com.vayunmathur.youpipe.data.SubscriptionRepository
import com.vayunmathur.youpipe.domain.ClickbaitResult
import com.vayunmathur.youpipe.platform.ActiveBackgroundPlayback
import com.vayunmathur.youpipe.platform.YouPipeViewModel
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class YouPipeNowPlayingBarTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun rendersMetadataAndFiresOpenToggleCloseCallbacks() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        var opened = 0
        var toggled = 0
        var closed = 0

        rule.setContent {
            YouPipeNowPlayingBar(
                title = "Background Talk",
                author = "Channel Name",
                thumbnailUrl = "",
                isPlaying = true,
                onOpen = { opened++ },
                onTogglePlayPause = { toggled++ },
                onClose = { closed++ },
            )
        }

        rule.onNodeWithText("Background Talk").assertIsDisplayed().performClick()
        assertEquals(1, opened)

        rule.onNodeWithText("Channel Name").assertIsDisplayed()
        rule.onNodeWithContentDescription(app.getString(R.string.cd_mini_player_pause)).performClick()
        assertEquals(1, toggled)

        rule.onNodeWithContentDescription(app.getString(R.string.cd_close_mini_player)).performClick()
        assertEquals(1, closed)
    }

    @Test
    fun resolveMiniPlayerTitle_honoursClickbaitEnabledAndShowOriginalToggle() {
        val playback = ActiveBackgroundPlayback(
            videoId = 55L,
            title = "YOU WON'T BELIEVE THIS!!!",
            author = "Channel Name",
            thumbnailUrl = "",
        )
        val clickbait = ClickbaitResult(score = 0.94f, honestTitle = "Bridge cable inspection")

        assertEquals(
            "Bridge cable inspection",
            resolveMiniPlayerTitle(playback, clickbaitEnabled = true, clickbaitResult = clickbait),
        )
        assertEquals(
            "YOU WON'T BELIEVE THIS!!!",
            resolveMiniPlayerTitle(playback, clickbaitEnabled = false, clickbaitResult = clickbait),
        )
        assertEquals(
            "YOU WON'T BELIEVE THIS!!!",
            resolveMiniPlayerTitle(
                playback.copy(showOriginalTitle = true),
                clickbaitEnabled = true,
                clickbaitResult = clickbait,
            ),
        )
        assertEquals(
            "YOU WON'T BELIEVE THIS!!!",
            resolveMiniPlayerTitle(playback, clickbaitEnabled = true, clickbaitResult = null),
        )
        assertEquals(
            "YOU WON'T BELIEVE THIS!!!",
            resolveMiniPlayerTitle(
                playback,
                clickbaitEnabled = true,
                clickbaitResult = ClickbaitResult(score = 0.94f, honestTitle = "   "),
            ),
        )
    }

    @Test
    fun playingBottomBar_switchesBetweenHonestAndRawTitleWithClickbaitSetting() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        org.robolectric.Shadows.shadowOf(app)
            .declareActionUnbindable("androidx.media3.session.MediaSessionService")
        runCatching { WorkManager.initialize(app, Configuration.Builder().build()) }
        val db = Room.inMemoryDatabaseBuilder(app, SubscriptionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val vmStore = ViewModelStore()
        val vm = YouPipeViewModel(app, SubscriptionRepository(app, db))
        vmStore.put("vm", vm)
        val backStack = NavBackStack(arrayOf<Route>(Route.Home))
        try {
            vm.setClickbaitEnabled(true)
            vm.clickbaitCacheMutable.value = mapOf(
                55L to ClickbaitResult(score = 0.93f, honestTitle = "Bridge load test results"),
            )
            vm.setActivePlayback(
                ActiveBackgroundPlayback(
                    videoId = 55L,
                    title = "INSANE BRIDGE FAILURE???",
                    author = "Engineering Channel",
                    thumbnailUrl = "",
                ),
            )

            rule.setContent {
                YouPipePlayingBottomBar(ypvm = vm, backStack = backStack)
            }
            rule.waitForIdle()
            rule.onNodeWithText("Bridge load test results").assertIsDisplayed()

            vm.setClickbaitEnabled(false)
            rule.waitUntil(5_000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                !vm.clickbaitEnabled.value
            }
            rule.waitForIdle()
            rule.onNodeWithText("INSANE BRIDGE FAILURE???").assertIsDisplayed()

            vm.setClickbaitEnabled(true)
            rule.waitUntil(5_000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                vm.clickbaitEnabled.value
            }
        } finally {
            vmStore.clear()
            db.close()
        }
    }
}
