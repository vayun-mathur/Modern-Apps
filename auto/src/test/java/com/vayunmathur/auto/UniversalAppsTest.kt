package com.vayunmathur.auto

import android.content.ComponentName
import android.content.Context
import android.provider.CallLog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.auto.platform.ActiveCallInfo
import com.vayunmathur.auto.platform.CallDirection
import com.vayunmathur.auto.platform.CarAppDiscovery
import com.vayunmathur.auto.platform.CarAppKind
import com.vayunmathur.auto.platform.CarLauncherActions
import com.vayunmathur.auto.platform.CarLauncherState
import com.vayunmathur.auto.platform.CarMediaBrowserHost
import com.vayunmathur.auto.platform.CarMediaBrowserState
import com.vayunmathur.auto.platform.CarMediaItem
import com.vayunmathur.auto.platform.CarMirroredMessage
import com.vayunmathur.auto.platform.CarPhoneDirectory
import com.vayunmathur.auto.platform.DiscoveredApp
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.auto.platform.PhoneContactItem
import com.vayunmathur.auto.platform.PhoneDirectorySnapshot
import com.vayunmathur.auto.platform.PhoneStatus
import com.vayunmathur.auto.platform.RecentCallItem
import com.vayunmathur.auto.ui.CarMediaAppCallbacks
import com.vayunmathur.auto.ui.CarMediaAppMode
import com.vayunmathur.auto.ui.CarMediaAppScreen
import com.vayunmathur.auto.ui.CarNotificationsCallbacks
import com.vayunmathur.auto.ui.CarNotificationsScreen
import com.vayunmathur.auto.ui.CarPhoneScreen
import com.vayunmathur.auto.ui.CarPhoneTab
import com.vayunmathur.auto.ui.CarTheme
import com.vayunmathur.auto.ui.LauncherRoot
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.vayunmathur.auto.R as AutoR

/**
 * Coverage for universal Android Auto host capabilities:
 * [CarMediaBrowserHost] state machine, [CarMediaAppScreen], [CarPhoneDirectory],
 * [CarPhoneScreen], universal notification Read Aloud / Mark Read actions,
 * and [LauncherRoot] routing for `Route.MediaApp` and `Route.Phone`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h600dp-mdpi")
class UniversalAppsTest {
    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @BeforeTest
    fun resetState() {
        CarLauncherState.selectApp(null)
        CarLauncherState.setDiscovered(emptyList())
        CarLauncherState.setPinnedOrder(emptyList())
        CarLauncherState.setActiveCall(null)
        CarLauncherState.clearMirroredMessages()
        CarLauncherState.setPhoneStatus(PhoneStatus())
        CarLauncherState.setMediaBrowserState(CarMediaBrowserState())
        CarLauncherState.updateActions { CarLauncherActions() }
    }

    @Test
    fun `CarMediaBrowserHost reducers transition through tabs, folders, breadcrumbs, and direct playable roots`() {
        val base = CarMediaBrowserState(appId = "spotify", appLabel = "Spotify", rootId = "root", loading = true)
        val homeTab = CarMediaItem("tab-home", "Home", browsable = true)
        val libTab = CarMediaItem("tab-lib", "Library", browsable = true)
        val (withTabs, firstTab) = CarMediaBrowserHost.applyRootChildrenState(base, listOf(homeTab, libTab))
        assertEquals("tab-home", firstTab)
        assertEquals(2, withTabs.tabs.size)
        assertEquals("tab-home", withTabs.activeTabId)
        assertTrue(withTabs.loading)

        val playlist = CarMediaItem("pl-1", "Road Trip", "Playlist", browsable = true)
        val loadedTab = CarMediaBrowserHost.applyFolderChildrenState(withTabs, listOf(playlist))
        assertFalse(loadedTab.loading)
        assertEquals(listOf(playlist), loadedTab.items)

        val inPlaylist = CarMediaBrowserHost.pushFolderState(loadedTab, playlist)
        assertEquals(1, inPlaylist.breadcrumbs.size)
        assertEquals("Road Trip", inPlaylist.breadcrumbs.single().title)
        assertTrue(inPlaylist.loading)

        val popped = assertNotNull(CarMediaBrowserHost.popBreadcrumbState(inPlaylist))
        assertEquals(emptyList(), popped.first.breadcrumbs)
        assertEquals("tab-home", popped.second)
        assertNull(CarMediaBrowserHost.popBreadcrumbState(popped.first))

        val switched = CarMediaBrowserHost.selectTabState(inPlaylist, "tab-lib")
        assertEquals("tab-lib", switched.activeTabId)
        assertTrue(switched.breadcrumbs.isEmpty())

        val directSong = CarMediaItem("song-1", "Track 1", playable = true)
        val (directState, noTab) = CarMediaBrowserHost.applyRootChildrenState(base, listOf(directSong))
        assertNull(noTab)
        assertTrue(directState.tabs.isEmpty())
        assertEquals(listOf(directSong), directState.items)
        assertFalse(directState.loading)
    }

    @Test
    fun `CarMediaBrowserHost maps Media3 MediaItem metadata accurately`() {
        val raw =
            MediaItem
                .Builder()
                .setMediaId("track-42")
                .setMediaMetadata(
                    MediaMetadata
                        .Builder()
                        .setTitle("Neon Highway")
                        .setArtist("Synthwave")
                        .setIsBrowsable(false)
                        .setIsPlayable(true)
                        .build(),
                ).build()
        val mapped = CarMediaBrowserHost.mapMediaItem(raw)
        assertEquals("track-42", mapped.mediaId)
        assertEquals("Neon Highway", mapped.title)
        assertEquals("Synthwave", mapped.subtitle)
        assertFalse(mapped.browsable)
        assertTrue(mapped.playable)
    }

    @Test
    fun `CarPhoneDirectory sanitizes numbers, maps call directions, and fails closed without permissions`() {
        assertEquals("+15551234*#", CarPhoneDirectory.sanitizeDialNumber("+1 (555) 123-4*# abc"))
        assertEquals("", CarPhoneDirectory.sanitizeDialNumber("   "))
        assertEquals(CallDirection.INCOMING, CarPhoneDirectory.mapCallType(CallLog.Calls.INCOMING_TYPE))
        assertEquals(CallDirection.OUTGOING, CarPhoneDirectory.mapCallType(CallLog.Calls.OUTGOING_TYPE))
        assertEquals(CallDirection.MISSED, CarPhoneDirectory.mapCallType(CallLog.Calls.MISSED_TYPE))

        val snap = CarPhoneDirectory.load(ctx)
        assertFalse(snap.hasCallLogPermission)
        assertFalse(snap.hasContactsPermission)
        assertFalse(snap.hasCallPermission)
        assertTrue(snap.recents.isEmpty())
        assertTrue(snap.contacts.isEmpty())
        assertFalse(CarPhoneDirectory.placeCall(ctx, "+15550199"))
    }

    @Test
    fun `CarMediaAppScreen switches between Browse and Now Playing and invokes callbacks`() {
        val selectedTabs = mutableListOf<String>()
        val browsed = mutableListOf<String>()
        val played = mutableListOf<String>()
        var playPauseClicks = 0
        val state =
            CarMediaBrowserState(
                appId = "tidal",
                appLabel = "TIDAL",
                connected = true,
                tabs =
                    listOf(
                        CarMediaItem("t1", "For You", browsable = true),
                        CarMediaItem("t2", "Explore", browsable = true),
                    ),
                activeTabId = "t1",
                items =
                    listOf(
                        CarMediaItem("f1", "Favorites", "Playlist", browsable = true),
                        CarMediaItem("s1", "Night Drive", "Artist A", playable = true),
                    ),
            )
        val nowPlaying =
            NowPlayingInfo(
                title = "Night Drive",
                artist = "Artist A",
                playing = true,
                positionMs = 30_000L,
                durationMs = 180_000L,
                hasPrevious = true,
                hasNext = true,
            )
        rule.setContent {
            CarTheme(darkTheme = true) {
                CarMediaAppScreen(
                    browserState = state,
                    nowPlaying = nowPlaying,
                    callbacks =
                        CarMediaAppCallbacks(
                            onSelectTab = { selectedTabs += it },
                            onBrowseInto = { browsed += it.mediaId },
                            onPlayItem = { played += it.mediaId },
                            onPlayPause = { playPauseClicks++ },
                        ),
                    initialMode = CarMediaAppMode.BROWSE,
                )
            }
        }
        rule.onNodeWithText("Explore").performClick()
        rule.onNodeWithText("Favorites").performClick()
        rule.onNodeWithText("Night Drive").performClick()
        assertEquals(listOf("t2"), selectedTabs)
        assertEquals(listOf("f1"), browsed)
        assertEquals(listOf("s1"), played)

        // Playing an item switches to Now Playing view where Pause button is live.
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_media_pause)).performClick()
        assertEquals(1, playPauseClicks)
        rule.onNodeWithText(ctx.getString(AutoR.string.car_media_browse)).performClick()
        rule.onNodeWithText("Favorites").assertExists()
    }

    @Test
    fun `CarPhoneScreen switches Recents, Contacts, and Dialpad tabs and dials numbers`() {
        val dialed = mutableListOf<String>()
        val directory =
            PhoneDirectorySnapshot(
                recents = listOf(RecentCallItem("r1", "Alex", "5550101", 1_768_651_200_000L, CallDirection.INCOMING)),
                contacts = listOf(PhoneContactItem("c1", "Jordan", "5550102", starred = true)),
                hasCallLogPermission = true,
                hasContactsPermission = true,
                hasCallPermission = true,
            )
        rule.setContent {
            CarTheme(darkTheme = true) {
                CarPhoneScreen(
                    directory = directory,
                    onPlaceCall = { dialed += it },
                    initialTab = CarPhoneTab.RECENTS,
                )
            }
        }
        rule.onNodeWithText("Alex").performClick()
        rule.onNodeWithText(ctx.getString(AutoR.string.car_phone_tab_contacts)).performClick()
        rule.onNodeWithText("Jordan").performClick()
        rule.onNodeWithText(ctx.getString(AutoR.string.car_phone_tab_dialpad)).performClick()
        rule.onNodeWithText("9").performClick()
        rule.onNodeWithText("1").performClick()
        rule.onNodeWithText("1").performClick()
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_phone_backspace)).performClick()
        rule.onNodeWithText("2").performClick()
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_phone_place_call)).performClick()
        assertEquals(listOf("5550101", "5550102", "912"), dialed)
    }

    @Test
    fun `CarNotificationsScreen displays app label and triggers Read Aloud and Mark Read`() {
        val spoken = mutableListOf<String>()
        val marked = mutableListOf<String>()
        val msg =
            CarMirroredMessage(
                id = "m-1",
                threadId = "t-1",
                sender = "Sam",
                body = "Arriving now",
                timestampMs = 1_768_651_200_000L,
                canReply = true,
                canMarkRead = true,
                packageName = "com.whatsapp",
                appLabel = "WhatsApp",
            )
        rule.setContent {
            CarTheme(darkTheme = true) {
                CarNotificationsScreen(
                    messages = listOf(msg),
                    canOpenMessaging = false,
                    callbacks =
                        CarNotificationsCallbacks(
                            onClearAll = {},
                            onClose = {},
                            onReply = {},
                            onDismiss = {},
                            onReadAloud = { spoken += it.body },
                            onMarkRead = { marked += it.threadId },
                        ),
                )
            }
        }
        rule.onNodeWithText("WhatsApp").assertExists()
        rule.onNodeWithText(ctx.getString(AutoR.string.car_notifications_read_aloud)).performClick()
        rule.onNodeWithText(ctx.getString(AutoR.string.car_notifications_mark_read)).performClick()
        assertEquals(listOf("Arriving now"), spoken)
        assertEquals(listOf("t-1"), marked)
    }

    @Test
    fun `LauncherRoot routes MediaBrowser apps to MediaApp and auto-transitions Phone to InCall on active call`() {
        val openedMedia = mutableListOf<String>()
        val spotify =
            DiscoveredApp(
                component = ComponentName("com.spotify.music", "com.spotify.music.Browser"),
                label = "Spotify",
                icon = null,
                categories = setOf("androidx.car.app.category.MEDIA"),
                kind = CarAppKind.MEDIA_BROWSER,
            )
        val phone = CarAppDiscovery.builtInPhone(ctx)
        CarLauncherState.setDiscovered(listOf(spotify, phone))
        CarLauncherState.updateActions { it.copy(onMediaAppOpen = { app -> openedMedia += app.id }) }
        CarLauncherState.selectApp(spotify.id)

        rule.setContent { CarTheme(darkTheme = true) { LauncherRoot() } }
        assertEquals(listOf(spotify.id), openedMedia)
        rule.onNodeWithText(ctx.getString(AutoR.string.car_media_now_playing)).assertExists()

        // Switch to built-in Phone.
        CarLauncherState.selectApp(phone.id)
        rule.waitForIdle()
        rule.onNodeWithText(ctx.getString(AutoR.string.car_phone_tab_dialpad)).assertExists()

        // Active call arriving while on Phone automatically transitions to Route.InCall.
        CarLauncherState.setActiveCall(
            ActiveCallInfo(telecomState = 4, number = "555-0188", acceptedMs = 1_768_651_100_000L),
        )
        rule.waitForIdle()
        rule.onNodeWithContentDescription(ctx.getString(AutoR.string.car_in_call_back)).assertExists()
    }
}
