package com.vayunmathur.youpipe.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.youpipe.R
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
}
