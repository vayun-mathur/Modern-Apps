package com.vayunmathur.watch.wear.service

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.watchfaces.WatchFaceItem
import com.vayunmathur.library.wearlink.watchfaces.WatchFaceOp
import com.vayunmathur.library.wearlink.watchfaces.WatchFaceOpKind
import com.vayunmathur.library.wearlink.watchfaces.WatchFacesState
import com.vayunmathur.library.wearlink.watchfaces.WearWatchFacesProtocol
import com.vayunmathur.library.wearlink.watchfaces.capWatchFaceText
import com.vayunmathur.library.wearlink.watchfaces.isKnownFaceOp
import com.vayunmathur.library.wearlink.watchfaces.selectWatchFaceComponent
import com.vayunmathur.watch.wear.platform.FacePickerOpener
import com.vayunmathur.watch.wear.ui.FacePickerActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.util.concurrent.atomic.AtomicLong

/**
 * Watch half of face selection: enumerates installed watch faces from
 * public PackageManager metadata, publishes the catalogue to the phone
 * (appId `watchfaces`), and opens the system picker on the watch when
 * the phone asks for a face.
 *
 * Enumeration excludes disabled packages (PackageManager's default
 * matching), so a disabled provider such as the stock Create Watch
 * Face app contributes no faces and is never waited on here. The
 * selected face is matched only from an opportunistic secure/global
 * hint (the launcher face-home seam); with no hint it stays unknown
 * rather than guessed. Select requests are validated against the
 * published catalogue before any intent is built, and the actual
 * switch is always confirmed by the user in the system picker surface
 * the request opens — this bridge cannot and does not set the face.
 */
object WatchFacesBridge {
    private const val TAG = "WatchFacesBridge"
    private val stateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val publishChannel = Channel<WatchFacesState>(Channel.CONFLATED)
    private val stateLock = Any()
    private val generation = AtomicLong(0L)
    private val _state = MutableStateFlow(WatchFacesState())
    val state: StateFlow<WatchFacesState> = _state.asStateFlow()

    private val _hasLoaded = MutableStateFlow(false)

    /** Flips true after the first watch-face PackageManager enumeration completes, even when empty. */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    @Volatile private var node: WearLinkClientNode? = null
    @Volatile private var observingLink = false
    @Volatile private var publisherStarted = false
    @Volatile private var appContext: Context? = null

    /** Undocumented keys some builds mirror the selected face into. Hints only, never written. */
    private val hintKeys = listOf(
        "selected_watch_face",
        "watch_face_id",
        "current_watch_face",
        "watchface_id",
        "selected_watchface",
    )

    private val listener = object : WearLinkListener {
        override fun onMessage(path: String, body: ByteArray) {
            if (path != WearWatchFacesProtocol.OP_PATH) return
            runCatching {
                val op = WearWatchFacesProtocol.json.decodeFromString<WatchFaceOp>(body.decodeToString())
                handleOp(op)
            }
        }
    }

    fun start(context: Context) {
        appContext = context.applicationContext
        val client = synchronized(this) {
            node ?: WearLinkClientNode(context.applicationContext, WearWatchFacesProtocol.APP_ID, listener)
                .also { node = it }
        }
        client.start()
        ensurePublisherStarted()
        observeLink(client)
        refresh()
    }

    private fun ensurePublisherStarted() {
        synchronized(this) {
            if (publisherStarted) return
            publisherStarted = true
        }
        ioScope.launch {
            for (snapshot in publishChannel) {
                try {
                    node?.putData(
                        WearWatchFacesProtocol.STATE_PATH,
                        WearWatchFacesProtocol.json.encodeToString(snapshot).encodeToByteArray(),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.status(TAG, "watch faces state publish failed: ${e.message}")
                }
            }
        }
    }

    private fun observeLink(client: WearLinkClientNode) {
        synchronized(this) {
            if (observingLink) return
            observingLink = true
        }
        ioScope.launch {
            var wasConnected = false
            client.state.collect { linkState ->
                val connected = linkState is WearLinkState.Connected
                if (connected && !wasConnected) refresh()
                wasConnected = connected
            }
        }
    }

    /** Re-enumerate faces off the main thread (package changes, link connect) and republish the catalogue. */
    fun refresh() {
        stateScope.launch {
            synchronized(stateLock) {
                refreshLocked()
            }
        }
    }

    private fun refreshLocked() {
        val context = appContext ?: return
        val faces = enumerateFaces(context)
        val hint = hintKeys.firstNotNullOfOrNull { key ->
            runCatching { Settings.Secure.getString(context.contentResolver, key) }.getOrNull()
                ?: runCatching { Settings.Global.getString(context.contentResolver, key) }.getOrNull()
        }
        val next = WatchFacesState(
            faces = faces,
            selectedComponent = selectWatchFaceComponent(faces, hint)?.component ?: "",
            generation = generation.incrementAndGet(),
        )
        _state.value = next
        _hasLoaded.value = true
        publishChannel.trySend(next)
    }

    /** Validate and act on one phone select request. Unknown faces are ignored, never opened. */
    fun handleOp(op: WatchFaceOp) {
        stateScope.launch {
            val context = appContext ?: return@launch
            if (op.kind == WatchFaceOpKind.PUSH_FACE) {
                // Add-only from the phone app: push the named face into
                // the system carousel; never sets the active face.
                if (isKnownFaceOp(_state.value, op)) {
                    ioScope.launch {
                        try {
                            WatchFacePushInstaller.pushFace(context, op.pushSlug)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.error(TAG, "PUSH_FACE failed for ${op.pushSlug}", e)
                        }
                    }
                }
                return@launch
            }
            val currentState = synchronized(stateLock) {
                if (op.kind == WatchFaceOpKind.SELECT_FACE && _state.value.faces.isEmpty()) {
                    refreshLocked()
                }
                _state.value
            }
            if (!isKnownFaceOp(currentState, op)) return@launch
            val component = if (op.kind == WatchFaceOpKind.OPEN_PICKER) "" else op.component
            // Via the trampoline activity, delivered by a background-launch-
            // safe pending intent: a direct activity start from this conduit
            // callback is refused by the platform background-activity rules
            // (no visible window), so the requester falls back to a tappable
            // notification when the send is refused.
            val label = currentState.faces.firstOrNull { it.component == component }?.label ?: ""
            FacePickerActivity.start(context, component, label)
        }
    }

    /** Open the picker for [component] from watch-local UI (the in-app face list). */
    fun openPicker(component: String): Boolean {
        val context = appContext ?: return false
        return FacePickerOpener.open(context, component)
    }

    private fun enumerateFaces(context: Context): List<WatchFaceItem> {
        val pm = context.packageManager
        val intent = Intent("android.service.wallpaper.WallpaperService")
            .addCategory("com.google.android.wearable.watchface.category.WATCH_FACE")
        val services = runCatching {
            pm.queryIntentServices(intent, PackageManager.GET_META_DATA)
        }.getOrDefault(emptyList())
        return services.mapNotNull { resolve ->
            val info = resolve.serviceInfo ?: return@mapNotNull null
            WatchFaceItem(
                component = "${info.packageName}/${info.name}",
                packageName = info.packageName,
                className = info.name,
                label = capWatchFaceText(
                    runCatching { info.loadLabel(pm).toString() }.getOrDefault(info.packageName),
                    WearWatchFacesProtocol.MAX_LABEL_CHARS,
                ),
                isOwn = info.packageName == WearWatchFacesProtocol.WATCH_PACKAGE,
            )
        }.distinctBy { it.component }
            .sortedWith(compareByDescending<WatchFaceItem> { it.isOwn }.thenBy { it.label.lowercase() })
            .take(WearWatchFacesProtocol.MAX_FACES)
    }
}
