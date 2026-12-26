package com.vayunmathur.watch.ui

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.SpecialAccess
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.util.LocalSnackbarHostState
import com.vayunmathur.library.wearlink.conduit.ConduitCounters
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitSnapshot
import com.vayunmathur.library.wearlink.mediacontrols.MediaControlsState
import com.vayunmathur.library.wearlink.mediacontrols.MediaSessionSnapshot
import com.vayunmathur.library.wearlink.watchfaces.PushFace
import com.vayunmathur.library.wearlink.watchfaces.PushFaces
import com.vayunmathur.library.wearlink.watchfaces.WatchFaceItem
import com.vayunmathur.library.wearlink.watchfaces.WatchFacesState
import com.vayunmathur.watch.MainActivity
import com.vayunmathur.watch.platform.bootstrap.DiscoveredAdbService
import com.vayunmathur.watch.service.MediaNotificationListenerService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import java.io.IOException

/**
 * Shared headless-emulator E2E harness and deterministic fixtures for `:watch`.
 *
 * All UI interactions use [UiDevice] polling rather than Compose's Espresso
 * `createComposeRule` (whose idle-sync reflects on hidden `InputManager` APIs
 * removed on current Android releases).
 */
internal object WatchE2eHarness {
    const val TIMEOUT_MS = 20_000L
    const val SHORT_MS = 5_000L
    const val GATE_ABSENT_MS = 2_500L
    const val POLL_MS = 200L
    const val CLICK_SETTLE_MS = 500L
    const val SCROLL_SETTLE_MS = 350L
    const val SCROLL_STEPS = 14
    const val MAX_SCROLLS = 10
    private const val NANOS_PER_MS = 1_000_000L

    private const val KEY_SETUP_COMPLETE = "watch_setup_complete"
    const val EDIT_TEXT_CLASS = "android.widget.EditText"

    // Permission gate strings (from :library:ui)
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
    const val PERMISSION_GRANT_BUTTON = "Grant"
    const val PERMISSION_OVERLAY_NAME = "Display over other apps"
    const val PERMISSION_OVERLAY_PURPOSE = "Open apps from the background"
    const val PERMISSION_LISTENER_NAME = "Notification access"
    const val PERMISSION_LISTENER_PURPOSE = "Notifications from other apps"

    // Watch navigation & screen strings (from watch/src/main/res/values/strings.xml)
    const val APP_NAME = "Watch"
    const val BACK_DESC = "Back"
    const val LINK_PREFIX = "Link:"
    const val PEER_PREFIX = "Watch:"
    const val GRANT_BLUETOOTH = "Allow Bluetooth"
    const val REGISTERED_APPS = "Registered apps"
    const val NO_APPS = "No registered apps"
    const val CACHED_ITEMS_PREFIX = "Cached items:"
    const val WATCH_FACES = "Watch faces"
    const val MEDIA_CONTROLS = "Media controls"

    // Faces strings
    const val FACES_NONE = "Open Watch on your watch to sync faces."
    const val FACE_CURRENT = "Current"
    const val FACE_OPEN_PICKER = "Open face picker"
    const val ADD_FACE_HEADER = "Add watch face"
    const val SELECT_PREFIX = "Select on watch:"
    const val ADD_PREFIX = "Add to watch:"
    const val PUSH_SENT = "Adding face to watch"
    const val CONFIRM_ON_WATCH = "Confirm on your watch"
    const val SEND_FAILED = "Could not send request to watch"
    const val NOT_CONNECTED = "Watch not connected"

    // Media strings
    const val LISTENER_NEEDED = "Allow notification access to control media on your watch."
    const val GRANT_LISTENER = "Allow notification access"
    const val SETTINGS_UNAVAILABLE = "Notification settings unavailable"
    const val NOTHING_PLAYING = "Nothing playing"
    const val PLAYING = "Playing"
    const val PAUSED = "Paused"
    const val VOLUME_PREFIX = "Volume "

    // Bootstrap strings
    const val BOOTSTRAP_TITLE = "Set up a watch"
    const val BOOTSTRAP_HEADING = "Install Modern Apps on a new watch"
    const val BOOTSTRAP_SCAN_BUTTON = "Scan for watch"
    const val BOOTSTRAP_WATCH_LABEL = "Watch"
    const val BOOTSTRAP_PAIRING_EMPTY = "Tap Scan for watch to find your watch."
    const val BOOTSTRAP_CODE_LABEL = "Pairing code"
    const val BOOTSTRAP_PAIR_BUTTON = "Pair and install"

    // Rageshake dialog strings (from :library:rageshake)
    const val RAGESHAKE_TITLE = "Report a problem"
    const val RAGESHAKE_DESCRIPTION_LABEL = "What went wrong?"
    const val RAGESHAKE_ATTACHMENTS = "Attachments"
    const val RAGESHAKE_ADD_MEDIA = "Add image, video, or audio"
    const val RAGESHAKE_CANCEL = "Cancel"
    const val RAGESHAKE_SAVE = "Save"
    const val RAGESHAKE_SHARE = "Share"

    val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    val targetContext: Context get() = instrumentation.targetContext
    val packageName: String get() = targetContext.packageName
    val device: UiDevice get() = UiDevice.getInstance(instrumentation)

    val SAMPLE_PAIRED_SNAPSHOT =
        ConduitSnapshot(
            linkState = ConduitProtocol.STATUS_CONNECTED,
            peerLabel = "Pixel Watch",
            registeredApps = setOf("clock", "notes"),
            registeredPackages =
                mapOf(
                    "clock" to "com.vayunmathur.clock",
                    "notes" to "com.vayunmathur.notes",
                ),
            counters =
                mapOf(
                    "clock" to
                        ConduitCounters(
                            messagesOut = 12,
                            messagesIn = 8,
                            dataOut = 4,
                            dataIn = 6,
                            streamsOut = 1,
                            streamsIn = 2,
                        ),
                    "notes" to
                        ConduitCounters(
                            messagesOut = 3,
                            messagesIn = 5,
                            dataOut = 2,
                            dataIn = 1,
                            streamsOut = 0,
                            streamsIn = 0,
                        ),
                ),
            cachedDataItems = 3,
        )

    val SAMPLE_FACES_STATE =
        WatchFacesState(
            faces =
                listOf(
                    WatchFaceItem(
                        component = "com.vayunmathur.watch/.AnalogWatchFaceService",
                        packageName = "com.vayunmathur.watch",
                        className = "com.vayunmathur.watch.wear.service.AnalogWatchFaceService",
                        label = "Watch Analog",
                        isOwn = true,
                    ),
                    WatchFaceItem(
                        component = "com.vayunmathur.watch/.ModularWatchFaceService",
                        packageName = "com.vayunmathur.watch",
                        className = "com.vayunmathur.watch.wear.service.ModularWatchFaceService",
                        label = "Watch Modular",
                        isOwn = true,
                    ),
                    WatchFaceItem(
                        component = "com.example.faces/.MinimalFaceService",
                        packageName = "com.example.faces",
                        className = "com.example.faces.MinimalFaceService",
                        label = "Third Party Minimal",
                        isOwn = false,
                    ),
                ),
            selectedComponent = "com.vayunmathur.watch/.AnalogWatchFaceService",
            generation = 1L,
        )

    val SAMPLE_PUSH_FACES: List<PushFace> = PushFaces.faces.take(2)

    val SAMPLE_MEDIA_PLAYING_STATE =
        MediaControlsState(
            sessions =
                listOf(
                    MediaSessionSnapshot(
                        id = "session-music",
                        appLabel = "Music",
                        packageName = "com.vayunmathur.music",
                        title = "Starlight",
                        artist = "Synthwave Trio",
                        album = "Night Drive",
                        isPlaying = true,
                        canPlay = true,
                        canPause = true,
                    ),
                    MediaSessionSnapshot(
                        id = "session-podcasts",
                        appLabel = "Podcasts",
                        packageName = "com.example.podcasts",
                        title = "Daily Brief",
                        artist = "News Desk",
                        isPlaying = false,
                        canPlay = true,
                        canPause = true,
                    ),
                    MediaSessionSnapshot(
                        id = "session-radio",
                        appLabel = "Radio",
                        packageName = "com.example.radio",
                        title = "",
                        artist = "",
                        isPlaying = true,
                        canPlay = true,
                        canPause = true,
                    ),
                ),
            activeSessionId = "session-music",
            listenerGranted = true,
            volume = 7,
            maxVolume = 15,
            generation = 1L,
        )

    val SAMPLE_DISCOVERED_WATCHES =
        listOf(
            DiscoveredAdbService(
                name = "adb-pixel-watch",
                host = "192.168.1.42",
                port = 37123,
                pairing = true,
            ),
            DiscoveredAdbService(
                name = "adb-spare-watch",
                host = "192.168.1.43",
                port = 38456,
                pairing = true,
            ),
        )

    fun execShell(
        uiAutomation: UiAutomation,
        command: String,
    ): String =
        try {
            val pfd = uiAutomation.executeShellCommand(command)
            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                input.readBytes().decodeToString()
            }
        } catch (_: SecurityException) {
            ""
        } catch (_: IOException) {
            ""
        }

    fun listenerComponentFlat(): String =
        ComponentName(targetContext, MediaNotificationListenerService::class.java).flattenToString()

    fun clearA11yCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { instrumentation.uiAutomation.clearCache() }
        }
    }

    fun isControlEnabled(
        ui: UiDevice,
        selector: BySelector,
    ): Boolean? {
        clearA11yCache()
        return try {
            val node = ui.findObject(selector) ?: return null
            var cur: UiObject2? = node
            while (cur != null && !cur.isClickable) {
                cur = cur.parent
            }
            (cur ?: node).isEnabled
        } catch (_: StaleObjectException) {
            null
        }
    }

    fun setOverlayGranted(granted: Boolean) {
        val mode = if (granted) "allow" else "deny"
        execShell(instrumentation.uiAutomation, "appops set $packageName SYSTEM_ALERT_WINDOW $mode")
        pollUntil(SHORT_MS) { SpecialAccess.hasOverlay(targetContext) == granted }
    }

    fun setNotificationListenerGranted(granted: Boolean) {
        val verb = if (granted) "allow_listener" else "disallow_listener"
        execShell(instrumentation.uiAutomation, "cmd notification $verb ${listenerComponentFlat()}")
        pollUntil(SHORT_MS) { SpecialAccess.hasNotificationListener(targetContext) == granted }
    }

    fun grantAllPermissions() {
        val ua = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info =
            try {
                pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            execShell(ua, "pm grant $packageName $permission")
        }
        setOverlayGranted(true)
        setNotificationListenerGranted(true)
    }

    fun setSetupComplete(complete: Boolean) {
        runBlocking {
            DataStoreUtils.getInstance(targetContext).setBoolean(KEY_SETUP_COMPLETE, complete)
        }
    }

    /**
     * Launches [MainActivity] with deterministic permissions and setup state.
     * Asserts the permissions gate does not block entry and waits for the
     * expected landing screen (`Route.Status` when [setupComplete] is true,
     * `Route.Bootstrap` when false).
     */
    fun launchMainActivity(
        setupComplete: Boolean = true,
        expectedLanding: String = if (setupComplete) WATCH_FACES else BOOTSTRAP_TITLE,
        configureIntent: (Intent) -> Unit = {},
    ): UiDevice {
        grantAllPermissions()
        setSetupComplete(setupComplete)
        val intent =
            Intent(targetContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
                configureIntent(this)
            }
        targetContext.startActivity(intent)
        val ui = device
        assertNotNull(
            "expected landing screen ($expectedLanding) never appeared",
            pollObject(ui, By.text(expectedLanding), TIMEOUT_MS),
        )
        clearA11yCache()
        assertNull(
            "permission gate blocked entry despite all grants",
            ui.findObject(By.text(PERMISSION_GATE_TITLE)),
        )
        return ui
    }

    /**
     * Launches a clean [MainActivity] without modifying permissions (used for
     * permission-gate tests that intentionally revoke one requirement).
     */
    fun launchMainActivityRaw(): UiDevice {
        val intent =
            Intent(targetContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        targetContext.startActivity(intent)
        return device
    }

    /**
     * Hosts a deterministic Compose screen inside [ComponentActivity] and
     * drives it with [UiDevice] (no Espresso / no ComposeTestRule).
     */
    fun withComposeHost(
        content: @Composable () -> Unit,
        block: (UiDevice) -> Unit,
    ) {
        val intent =
            Intent(targetContext, ComponentActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        val activity = instrumentation.startActivitySync(intent) as ComponentActivity
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    DynamicTheme {
                        val snackbarHostState = remember { SnackbarHostState() }
                        CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                content()
                                SnackbarHost(
                                    hostState = snackbarHostState,
                                    modifier = Modifier.align(Alignment.BottomCenter),
                                )
                            }
                        }
                    }
                }
            }
            block(device)
        } finally {
            instrumentation.runOnMainSync {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    activity.finish()
                }
            }
        }
    }

    fun pollObject(
        ui: UiDevice,
        selector: BySelector,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2? {
        val deadline = System.nanoTime() + timeoutMs * NANOS_PER_MS
        while (System.nanoTime() < deadline) {
            clearA11yCache()
            ui.findObject(selector)?.let { return it }
            Thread.sleep(POLL_MS)
        }
        clearA11yCache()
        return ui.findObject(selector)
    }

    fun pollUntil(
        timeoutMs: Long = TIMEOUT_MS,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.nanoTime() + timeoutMs * NANOS_PER_MS
        while (System.nanoTime() < deadline) {
            clearA11yCache()
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        clearA11yCache()
        return condition()
    }

    fun waitText(
        ui: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val found = pollObject(ui, By.text(text), timeoutMs)
        assertNotNull("never appeared: $text", found)
        return requireNotNull(found)
    }

    fun waitTextContains(
        ui: UiDevice,
        substring: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val found = pollObject(ui, By.textContains(substring), timeoutMs)
        assertNotNull("never appeared (contains): $substring", found)
        return requireNotNull(found)
    }

    fun waitDesc(
        ui: UiDevice,
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val found = pollObject(ui, By.pkg(packageName).desc(desc), timeoutMs)
        assertNotNull("never appeared desc: $desc", found)
        return requireNotNull(found)
    }

    fun waitAnySelector(
        ui: UiDevice,
        timeoutMs: Long = TIMEOUT_MS,
        vararg labeledSelectors: Pair<String, BySelector>,
    ): String {
        val deadline = System.nanoTime() + timeoutMs * NANOS_PER_MS
        while (System.nanoTime() < deadline) {
            clearA11yCache()
            for ((label, selector) in labeledSelectors) {
                if (ui.findObject(selector) != null) return label
            }
            Thread.sleep(POLL_MS)
        }
        clearA11yCache()
        for ((label, selector) in labeledSelectors) {
            if (ui.findObject(selector) != null) return label
        }
        throw AssertionError("none appeared: ${labeledSelectors.joinToString { it.first }}")
    }

    fun clickText(
        ui: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val target = waitText(ui, text, timeoutMs)
        val clickable = ui.findObject(By.pkg(packageName).clickable(true).hasDescendant(By.text(text)))
        if (clickable != null) {
            clickable.click()
        } else {
            val bounds = target.visibleBounds
            ui.click(bounds.centerX(), bounds.centerY())
        }
        Thread.sleep(CLICK_SETTLE_MS)
    }

    fun clickDesc(
        ui: UiDevice,
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val target = waitDesc(ui, desc, timeoutMs)
        var clickable: UiObject2? = target
        while (clickable != null && !clickable.isClickable) {
            clickable = clickable.parent
        }
        val toClick = clickable ?: target
        val bounds = toClick.visibleBounds
        ui.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
    }

    fun scrollToObject(
        ui: UiDevice,
        selector: BySelector,
        maxScrolls: Int = MAX_SCROLLS,
    ): UiObject2? {
        clearA11yCache()
        ui.findObject(selector)?.let { return it }
        repeat(maxScrolls) {
            ui.swipe(
                ui.displayWidth / 2,
                (ui.displayHeight * 0.50f).toInt(),
                ui.displayWidth / 2,
                (ui.displayHeight * 0.18f).toInt(),
                SCROLL_STEPS,
            )
            Thread.sleep(SCROLL_SETTLE_MS)
            clearA11yCache()
            ui.findObject(selector)?.let { return it }
        }
        clearA11yCache()
        return ui.findObject(selector)
    }

    fun scrollUpToObject(
        ui: UiDevice,
        selector: BySelector,
        maxScrolls: Int = MAX_SCROLLS,
    ): UiObject2? {
        clearA11yCache()
        ui.findObject(selector)?.let { return it }
        repeat(maxScrolls) {
            ui.swipe(
                ui.displayWidth / 2,
                (ui.displayHeight * 0.25f).toInt(),
                ui.displayWidth / 2,
                (ui.displayHeight * 0.65f).toInt(),
                SCROLL_STEPS,
            )
            Thread.sleep(SCROLL_SETTLE_MS)
            clearA11yCache()
            ui.findObject(selector)?.let { return it }
        }
        clearA11yCache()
        return ui.findObject(selector)
    }

    /**
     * Locates an `OutlinedTextField` (`android.widget.EditText`) by its label
     * descendant or falls back to the editable field at [fallbackIndex].
     */
    fun findEditField(
        ui: UiDevice,
        label: String,
        fallbackIndex: Int = 0,
    ): UiObject2 {
        val byLabel =
            ui.wait(
                Until.findObject(By.clazz(EDIT_TEXT_CLASS).hasDescendant(By.text(label))),
                SHORT_MS,
            )
        if (byLabel != null) return byLabel
        val fields = ui.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS).orEmpty()
        assertNotNull("no EditText rendered for label $label", fields.getOrNull(fallbackIndex))
        return fields[fallbackIndex]
    }
}
