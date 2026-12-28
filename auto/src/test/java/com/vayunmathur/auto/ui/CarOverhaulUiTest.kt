package com.vayunmathur.auto.ui

import android.content.Context
import android.os.Bundle
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.ActiveCallInfo
import com.vayunmathur.auto.platform.CallDirection
import com.vayunmathur.auto.platform.CarArtworkLoader
import com.vayunmathur.auto.platform.CarMediaActionIcon
import com.vayunmathur.auto.platform.CarMediaBrowserHost
import com.vayunmathur.auto.platform.CarMediaBrowserState
import com.vayunmathur.auto.platform.CarMediaCustomAction
import com.vayunmathur.auto.platform.CarMediaItem
import com.vayunmathur.auto.platform.CarMediaMetadataExtras
import com.vayunmathur.auto.platform.CarMediaQueueItem
import com.vayunmathur.auto.platform.CarMirroredMessage
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.auto.platform.PhoneContactItem
import com.vayunmathur.auto.platform.PhoneDirectorySnapshot
import com.vayunmathur.auto.platform.RecentCallItem
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Unit tests for the Android Auto UI overhaul:
 * Android Auto `MediaConstants` extra parsing, safe artwork URI filtering,
 * Media grid/mini-dock/custom-actions/Up-Next queue, grouped Messaging quick replies
 * & TTS speaking state, and In-Call resolved caller name + DTMF keypad overlay.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h600dp-mdpi")
class CarOverhaulUiTest {
    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `CarMediaBrowserHost parses MediaConstants groupTitle, grid hint, explicit, and download extras`() {
        val extras =
            Bundle().apply {
                putString(CarMediaMetadataExtras.EXTRA_CONTENT_STYLE_GROUP_TITLE_HINT, "Made for you")
                putInt(
                    CarMediaMetadataExtras.EXTRA_CONTENT_STYLE_BROWSABLE_HINT,
                    CarMediaMetadataExtras.CONTENT_STYLE_GRID_ITEM,
                )
                putLong(CarMediaMetadataExtras.EXTRA_IS_EXPLICIT, 1L)
                putLong(CarMediaMetadataExtras.EXTRA_DOWNLOAD_STATUS, CarMediaMetadataExtras.DOWNLOAD_STATUS_DOWNLOADED)
            }
        val raw =
            MediaItem
                .Builder()
                .setMediaId("album-1")
                .setMediaMetadata(
                    MediaMetadata
                        .Builder()
                        .setTitle("Synthwave Essentials")
                        .setArtist("TIDAL")
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setExtras(extras)
                        .build(),
                ).build()
        val mapped = CarMediaBrowserHost.mapMediaItem(raw)
        assertEquals("Made for you", mapped.groupTitle)
        assertEquals(true, mapped.preferGrid)
        assertTrue(mapped.isExplicit)
        assertTrue(mapped.isDownloaded)

        // Parent folder grid hint propagates to child without its own style extra.
        val parentExtras =
            Bundle().apply {
                putInt(
                    CarMediaMetadataExtras.EXTRA_CONTENT_STYLE_PLAYABLE_HINT,
                    CarMediaMetadataExtras.CONTENT_STYLE_CATEGORY_GRID_ITEM,
                )
            }
        val child =
            MediaItem
                .Builder()
                .setMediaId("track-2")
                .setMediaMetadata(
                    MediaMetadata
                        .Builder()
                        .setTitle("Drive")
                        .setIsPlayable(true)
                        .build(),
                ).build()
        val mappedChild = CarMediaBrowserHost.mapMediaItem(child, parentExtras = parentExtras)
        assertEquals(true, mappedChild.preferGrid)
    }

    @Test
    fun `CarArtworkLoader permits only local URI schemes and computes sample sizes`() {
        assertTrue(CarArtworkLoader.isAllowedArtworkUriScheme("content://com.tidal.art/album/42"))
        assertTrue(CarArtworkLoader.isAllowedArtworkUriScheme("android.resource://com.app/drawable/cover"))
        assertFalse(CarArtworkLoader.isAllowedArtworkUriScheme("https://example.com/cover.jpg"))
        assertFalse(CarArtworkLoader.isAllowedArtworkUriScheme("http://example.com/cover.jpg"))
        assertFalse(CarArtworkLoader.isAllowedArtworkUriScheme("file:///sdcard/cover.jpg"))
        assertFalse(CarArtworkLoader.isAllowedArtworkUriScheme(null))

        assertEquals(1, CarArtworkLoader.computeSampleSize(256, 256, 384))
        assertEquals(2, CarArtworkLoader.computeSampleSize(1024, 1024, 384))
        assertEquals(4, CarArtworkLoader.computeSampleSize(2048, 2048, 384))
    }

    @Test
    fun `CarMediaAppScreen renders grouped grid, mini dock, custom actions, and Up Next queue selection`() {
        val customClicks = mutableListOf<String>()
        val queueSelections = mutableListOf<Int>()
        val browserState =
            CarMediaBrowserState(
                appId = "tidal",
                appLabel = "TIDAL",
                connected = true,
                tabs = listOf(CarMediaItem("home", "For You", browsable = true)),
                activeTabId = "home",
                items =
                    listOf(
                        CarMediaItem(
                            "a1",
                            "Night Mix",
                            "Playlist",
                            browsable = true,
                            groupTitle = "Recommended",
                            preferGrid = true,
                            isExplicit = true,
                        ),
                    ),
            )
        val nowPlaying =
            NowPlayingInfo(
                title = "Midnight Drive",
                artist = "Night Signals",
                albumTitle = "After Hours",
                playing = true,
                positionMs = 60_000L,
                durationMs = 180_000L,
                hasPrevious = true,
                hasNext = true,
                isExplicit = true,
                customActions = listOf(CarMediaCustomAction("act-like", "Like", CarMediaActionIcon.HEART)),
                queue =
                    listOf(
                        CarMediaQueueItem(0, "q0", "Midnight Drive", "Night Signals", active = true),
                        CarMediaQueueItem(1, "q1", "Coastal Highway", "Sunset Echo"),
                    ),
                activeQueueIndex = 0,
            )
        rule.setContent {
            CarTheme(darkTheme = true) {
                CarMediaAppScreen(
                    browserState = browserState,
                    nowPlaying = nowPlaying,
                    callbacks =
                        CarMediaAppCallbacks(
                            onCustomAction = { customClicks += it },
                            onPlayQueueIndex = { queueSelections += it },
                        ),
                    initialMode = CarMediaAppMode.BROWSE,
                )
            }
        }
        rule.onNodeWithText("Recommended").assertExists()
        rule.onNodeWithText("Night Mix").assertExists()
        // Tap persistent mini dock to expand Now Playing.
        rule.onNodeWithContentDescription(ctx.getString(R.string.car_media_expand_player)).performClick()
        rule.onNodeWithText("After Hours").assertExists()
        rule.onNodeWithContentDescription("Like").performClick()
        assertEquals(listOf("act-like"), customClicks)

        // Open Up Next queue and tap second track.
        rule.onNodeWithContentDescription(ctx.getString(R.string.car_media_queue_toggle)).performClick()
        rule.onNodeWithText("Coastal Highway").performClick()
        assertEquals(listOf(1), queueSelections)
    }

    @Test
    fun `CarNotificationsScreen groups threads, shows speaking state, and dispatches 1-tap quick reply chips`() {
        val quickReplies = mutableListOf<Pair<String, String>>()
        val now = 1_768_651_200_000L
        val messages =
            listOf(
                CarMirroredMessage(
                    id = "m2",
                    threadId = "t1",
                    sender = "Alex",
                    body = "See you soon!",
                    timestampMs = now - 10_000L,
                    canReply = true,
                    packageName = "com.whatsapp",
                    appLabel = "WhatsApp",
                ),
                CarMirroredMessage(
                    id = "m1",
                    threadId = "t1",
                    sender = "Alex",
                    body = "Parked outside",
                    timestampMs = now - 120_000L,
                    canReply = true,
                    packageName = "com.whatsapp",
                    appLabel = "WhatsApp",
                ),
            )
        rule.setContent {
            CarTheme(darkTheme = true) {
                CarNotificationsScreen(
                    messages = messages,
                    canOpenMessaging = true,
                    speakingMessageId = "m2",
                    nowMillis = now,
                    callbacks =
                        CarNotificationsCallbacks(
                            onClearAll = {},
                            onClose = {},
                            onReply = {},
                            onDismiss = {},
                            onQuickReply = { msg, text -> quickReplies += msg.id to text },
                        ),
                )
            }
        }
        rule.onNodeWithText(ctx.getString(R.string.car_notifications_reading)).assertExists()
        rule.onNodeWithText(ctx.getString(R.string.car_notifications_time_just_now)).assertExists()
        rule.onNodeWithText("Parked outside").assertExists()
        rule.onNodeWithText("See you soon!").assertExists()

        val chip = ctx.getString(R.string.car_notifications_quick_reply_soon)
        rule.onNodeWithText(chip).performClick()
        assertEquals(listOf("m2" to chip), quickReplies)
    }

    @Test
    fun `CarInCallScreen shows resolved caller name, toggles inline DTMF keypad, and dispatches tones`() {
        val tones = mutableListOf<Char>()
        rule.setContent {
            CarTheme(darkTheme = true) {
                CarInCallScreen(
                    call =
                        ActiveCallInfo(
                            telecomState = 4,
                            number = "+15551234567",
                            callerName = "Alex Morgan",
                            acceptedMs = 1_768_651_100_000L,
                        ),
                    callbacks =
                        CarInCallCallbacks(
                            onBack = {},
                            onAnswer = {},
                            onEnd = {},
                            onMuteToggle = {},
                            onHoldToggle = {},
                            onSendDtmf = { tones += it },
                        ),
                    nowMillis = 1_768_651_200_000L,
                )
            }
        }
        rule.onNodeWithText("Alex Morgan").assertExists()
        rule.onNodeWithText("+1 (555) 123-4567").assertExists()
        rule.onNodeWithContentDescription(ctx.getString(R.string.car_call_keypad)).performClick()
        rule.onNodeWithText("5").performClick()
        rule.onNodeWithText("#").performClick()
        assertEquals(listOf('5', '#'), tones)
        rule.onNodeWithText(ctx.getString(R.string.car_call_hide_keypad)).performClick()
        rule.onNodeWithText("Alex Morgan").assertExists()
    }

    @Test
    fun `CarPhoneScreen renders Favorites tiles, directional Recents, and Dialpad matching contact banner`() {
        val called = mutableListOf<String>()
        val directory =
            PhoneDirectorySnapshot(
                recents =
                    listOf(
                        RecentCallItem("r1", "Alex Morgan", "5550101", 1_768_651_200_000L, CallDirection.MISSED),
                    ),
                contacts =
                    listOf(
                        PhoneContactItem("c1", "Alex Morgan", "5550101", starred = true),
                        PhoneContactItem("c2", "Jordan Lee", "5550104", starred = false),
                    ),
                hasCallLogPermission = true,
                hasContactsPermission = true,
                hasCallPermission = true,
            )
        rule.setContent {
            CarTheme(darkTheme = true) {
                CarPhoneScreen(
                    directory = directory,
                    onPlaceCall = { called += it },
                    initialTab = CarPhoneTab.FAVORITES,
                )
            }
        }
        rule.onNodeWithText("Alex Morgan").performClick()
        assertEquals(listOf("5550101"), called)

        // Switch to Dialpad and dial "0104" to match Jordan Lee.
        rule.onNodeWithText(ctx.getString(R.string.car_phone_tab_dialpad)).performClick()
        rule.onNodeWithText("0").performClick()
        rule.onNodeWithText("1").performClick()
        rule.onNodeWithText("0").performClick()
        rule.onNodeWithText("4").performClick()
        rule.onNodeWithText("Jordan Lee").performClick()
        assertEquals(listOf("5550101", "5550104"), called)
    }
}
