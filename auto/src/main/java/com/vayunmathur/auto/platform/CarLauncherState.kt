package com.vayunmathur.auto.platform

import android.view.Surface
import com.vayunmathur.library.carhost.HostNavState
import com.vayunmathur.library.carhost.HostTemplate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The car display's UI state, shared between the projection session and the
 * Compose launcher.
 *
 * Mirrors [AutoSessionState] (the phone side): the session runs on its own
 * worker thread and the car UI collects on the presentation's lifecycle, so
 * they share nothing but these flows. Setting a [MutableStateFlow] value is
 * thread-safe, which is what makes worker-thread emission safe here.
 *
 * Session feeds ([nowPlaying], [activeCall], [navSnapshot], [messages] ...)
 * are written by [CarDisplay]'s setters and [ProjectionService] and collected
 * by the launcher composables. The hosted surface hooks ([mapSurfaceListener],
 * [mapTouchForwarder]) stay imperative volatile vars like [CallCardPush]:
 * they are called from `TextureView` callbacks, not from composition.
 */
object CarLauncherState {
    /** Upper bound on mirrored message notifications retained in the car launcher. */
    const val MAX_MIRRORED_MESSAGES = 32

    private val _nowPlaying = MutableStateFlow<NowPlayingInfo?>(null)

    /** Latest now-playing snapshot; null until the media session reports. */
    val nowPlaying: StateFlow<NowPlayingInfo?> = _nowPlaying.asStateFlow()

    private val _drivingRestricted = MutableStateFlow(false)

    /** Driving-restriction gate: hides media actions, locks browsing. */
    val drivingRestricted: StateFlow<Boolean> = _drivingRestricted.asStateFlow()

    private val _nightDark = MutableStateFlow(false)

    /** Night palette for the car UI; the hosted map learns it separately. */
    val nightDark: StateFlow<Boolean> = _nightDark.asStateFlow()

    private val _activeCall = MutableStateFlow<ActiveCallInfo?>(null)

    /** Active-call snapshot; null with no live call. */
    val activeCall: StateFlow<ActiveCallInfo?> = _activeCall.asStateFlow()

    private val _phoneStatus = MutableStateFlow<PhoneStatus?>(null)

    /** Latest phone status for the status cluster; null until first pull. */
    val phoneStatus: StateFlow<PhoneStatus?> = _phoneStatus.asStateFlow()

    private val _navSnapshot = MutableStateFlow<com.vayunmathur.auto.protocol.NavSnapshot?>(null)

    /** Latest guidance snapshot for the pre-host nav fallback. */
    val navSnapshot: StateFlow<com.vayunmathur.auto.protocol.NavSnapshot?> = _navSnapshot.asStateFlow()

    private val _messages = MutableStateFlow<List<CarMirroredMessage>>(emptyList())

    /** Bounded newest-first list of mirrored phone message notifications. */
    val messages: StateFlow<List<CarMirroredMessage>> = _messages.asStateFlow()

    private val _speakingMessageId = MutableStateFlow<String?>(null)

    /** Message id currently being read aloud by car TTS, or null when silent. */
    val speakingMessageId: StateFlow<String?> = _speakingMessageId.asStateFlow()

    private val _actions = MutableStateFlow(CarLauncherActions())

    /** Card taps and call actions, late-wired by the service like before. */
    val actions: StateFlow<CarLauncherActions> = _actions.asStateFlow()

    private val _selectedApp = MutableStateFlow<String?>(null)

    /**
     * Selected app id (`DiscoveredApp.id`); null means a non-app car
     * destination (Dashboard, App Launcher, Notifications, or In-Call).
     * Written by launcher taps, read by the session focus, and projected
     * onto the car-side `Route` stack by `syncCarRoute`.
     */
    val selectedApp: StateFlow<String?> = _selectedApp.asStateFlow()

    private val _discovered = MutableStateFlow<List<DiscoveredApp>>(emptyList())

    /** Latest discovery snapshot for the home grid and dashboard roles. */
    val discovered: StateFlow<List<DiscoveredApp>> = _discovered.asStateFlow()

    private val _hasLoadedDiscovered = MutableStateFlow(false)

    /** True once [setDiscovered] has published at least one discovery snapshot (even if empty). */
    val hasLoadedDiscovered: StateFlow<Boolean> = _hasLoadedDiscovered.asStateFlow()

    private val _templates = MutableStateFlow<Map<String, HostTemplate>>(emptyMap())

    /** Latest parsed template per component id; absent until first invalidate. */
    val templates: StateFlow<Map<String, HostTemplate>> = _templates.asStateFlow()

    private val _pinnedOrder = MutableStateFlow<List<String>>(emptyList())

    /** Ordered pinned ids for the dock; stale ids filtered by the UI. */
    val pinnedOrder: StateFlow<List<String>> = _pinnedOrder.asStateFlow()

    private val _hostNav = MutableStateFlow<HostNavState?>(null)

    /** Legacy Maps-only template state retained for pre-host callers. */
    val hostNav: StateFlow<HostNavState?> = _hostNav.asStateFlow()

    private val _mediaBrowser = MutableStateFlow(CarMediaBrowserState())

    /** Current state of the generic Coolwalk media browser (`Route.MediaApp`). */
    val mediaBrowser: StateFlow<CarMediaBrowserState> = _mediaBrowser.asStateFlow()

    /**
     * Receives the nav renderer's map surface: (surface, w, h), or (null, 0, 0)
     * on destroy. Written by [CarDisplay.setMapSurfaceListener], read by the
     * navigation renderer's `TextureView` island.
     */
    @Volatile
    var mapSurfaceListener: ((Surface?, Int, Int) -> Unit)? = null

    /**
     * Forwards touches on the map surface to the hosted app. Written by
     * [CarDisplay], read by the navigation renderer.
     */
    @Volatile
    var mapTouchForwarder: ((action: Int, x: Float, y: Float) -> Boolean)? = null

    /** Records a media snapshot. Thread-safe like every other flow write here. */
    fun setNowPlaying(info: NowPlayingInfo) {
        _nowPlaying.value = info
    }

    /** Hides the now-playing card without touching the cached snapshot. */
    fun hideNowPlaying() {
        _nowPlaying.value = _nowPlaying.value?.takeUnless { it.shouldShowCard() }
    }

    /** Gates driving-restricted pixels. Thread-safe. */
    fun setDrivingRestricted(restricted: Boolean) {
        _drivingRestricted.value = restricted
    }

    /** Switches the car UI day/night palette. Thread-safe. */
    fun setNight(dark: Boolean) {
        _nightDark.value = dark
    }

    /** Pushes one active-call snapshot; null hides the card. Thread-safe. */
    fun setActiveCall(info: ActiveCallInfo?) {
        _activeCall.value = info
    }

    /** Pushes one phone-status snapshot into the status cluster. Thread-safe. */
    fun setPhoneStatus(status: PhoneStatus) {
        _phoneStatus.value = status
    }

    /** Pushes one guidance snapshot to the nav fallback. Thread-safe. */
    fun setNavSnapshot(snapshot: com.vayunmathur.auto.protocol.NavSnapshot) {
        _navSnapshot.value = snapshot
    }

    /** Prepends one mirrored message (deduped by id), bounded to [MAX_MIRRORED_MESSAGES]. */
    fun addMirroredMessage(message: CarMirroredMessage) {
        _messages.update { current ->
            (listOf(message) + current.filterNot { it.id == message.id })
                .take(MAX_MIRRORED_MESSAGES)
        }
    }

    /** Removes one mirrored message by [id]. Thread-safe. */
    fun dismissMirroredMessage(id: String) {
        _messages.update { current -> current.filterNot { it.id == id } }
    }

    /** Clears all mirrored messages from the car launcher. Thread-safe. */
    fun clearMirroredMessages() {
        _messages.value = emptyList()
        _speakingMessageId.value = null
    }

    /** Records the message currently being read aloud by TTS (null clears). Thread-safe. */
    fun setSpeakingMessageId(id: String?) {
        _speakingMessageId.value = id
    }

    /** Replaces the card/call actions wholesale. Thread-safe. */
    fun updateActions(transform: (CarLauncherActions) -> CarLauncherActions) {
        _actions.update(transform)
    }

    /** Selects an app (or null for home). Thread-safe. */
    fun selectApp(id: String?) {
        _selectedApp.value = id
    }

    /** Publishes one discovery snapshot for the home grid. Thread-safe. */
    fun setDiscovered(apps: List<DiscoveredApp>) {
        _discovered.value = apps
        _hasLoadedDiscovered.value = true
    }

    /** Drops one app from the grid and dock for the rest of the session. Thread-safe. */
    fun hideApp(id: String) {
        _discovered.update { apps -> apps.filterNot { it.id == id } }
    }

    /** Publishes one parsed template for [id]. Thread-safe. */
    fun setTemplate(
        id: String,
        template: HostTemplate,
    ) {
        _templates.update { it + (id to template) }
    }

    /** Publishes the pinned order for the dock. Thread-safe. */
    fun setPinnedOrder(ids: List<String>) {
        _pinnedOrder.value = ids
    }

    /** Pushes one Maps-only template state. */
    fun setHostNav(state: HostNavState) {
        _hostNav.value = state
    }

    /** Publishes the latest generic media-browser snapshot. Thread-safe. */
    fun setMediaBrowserState(state: CarMediaBrowserState) {
        _mediaBrowser.value = state
    }
}

/**
 * What the car launcher's cards invoke.
 *
 * Late-wired by the service through [CarDisplay]'s setters exactly like the
 * old view callbacks: every field defaults to a no-op so the launcher
 * composes before the session finishes wiring.
 */
data class CarLauncherActions(
    val onMediaTap: () -> Unit = {},
    val onPreviousTap: () -> Unit = {},
    val onNextTap: () -> Unit = {},
    val onMediaSeekTo: (Long) -> Unit = {},
    val onMediaCustomAction: (String) -> Unit = {},
    val onMediaPlayQueueIndex: (Int) -> Unit = {},
    val onAnswerCall: () -> Unit = {},
    val onEndCall: () -> Unit = {},
    val onHoldToggle: () -> Unit = {},
    val onMuteToggle: () -> Unit = {},
    /** Sends one DTMF keypad tone (`0-9`, `*`, `#`) on the active call. */
    val onSendDtmf: (Char) -> Unit = {},
    /** Places an outgoing call from the built-in Coolwalk Phone app. */
    val onPlaceCall: (String) -> Unit = {},
    /**
     * Quick reply to a mirrored message thread via its cached `RemoteInput`
     * route. Late-wired by `ProjectionService`; no-op until a session starts.
     */
    val onQuickReply: (threadId: String, text: String) -> Unit = { _, _ -> },
    /** Reads a mirrored message aloud via the session's `CarTts`. */
    val onReadAloud: (CarMirroredMessage) -> Unit = {},
    /** Fires a mirrored thread's mark-as-read intent (if any) and dismisses the message. */
    val onMarkRead: (threadId: String, messageId: String) -> Unit = { _, _ -> },
    /** Opens a `MEDIA_BROWSER` app in `CarMediaBrowserHost` and focuses playback monitoring on it. */
    val onMediaAppOpen: (DiscoveredApp) -> Unit = {},
    /** Switches to a root tab inside the open generic media browser. */
    val onMediaTabSelect: (String) -> Unit = {},
    /** Drills into a browsable folder inside the open generic media browser. */
    val onMediaBrowseInto: (CarMediaItem) -> Unit = {},
    /** Navigates up one folder inside the open generic media browser. */
    val onMediaNavigateUp: () -> Unit = {},
    /** Starts playback of a playable item inside the open generic media browser. */
    val onMediaPlayItem: (CarMediaItem) -> Unit = {},
    /**
     * Re-tap on the open app's dock icon: resets that app to its home
     * screen. Late-wired by `CarAppHostSession`; no-op until the session
     * starts.
     */
    val onAppHomeTap: (android.content.ComponentName) -> Unit = {},
    /**
     * Selecting an app in the launcher: moves the host's surface/touch
     * focus to that app's session. Late-wired by `CarAppHostSession`
     * like [onAppHomeTap]; no-op until the session starts.
     */
    val onAppSelected: (android.content.ComponentName) -> Unit = {},
)
