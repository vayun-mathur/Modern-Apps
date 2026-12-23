package com.vayunmathur.auto.platform
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import android.view.MotionEvent
import android.view.Surface
import androidx.car.app.AppInfo
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.FailureResponse
import androidx.car.app.HandshakeInfo
import androidx.car.app.IAppHost
import androidx.car.app.ICarApp
import androidx.car.app.ICarHost
import androidx.car.app.IOnDoneCallback
import androidx.car.app.ISurfaceCallback
import androidx.car.app.SessionInfo
import androidx.car.app.SessionInfoIntentEncoder
import androidx.car.app.SurfaceContainer
import androidx.car.app.constraints.IConstraintHost
import androidx.car.app.navigation.INavigationHost
import androidx.car.app.serialization.Bundleable
import androidx.car.app.versioning.CarAppApiLevels
import com.vayunmathur.library.carhost.HostTemplate
import com.vayunmathur.library.carhost.HostTemplateParsers
import com.vayunmathur.library.log.Log
import java.security.InvalidParameterException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * One hosted car-app session: binds a single `CarAppService` component and
 * implements the host binders so the launcher renders whatever it publishes.
 *
 * Extracted from the old Maps-only `CarAppHost` with no behavior change: the
 * handshake (`HOST_API_LEVEL` 1, onHandshakeCompleted -> onAppCreate/Start/
 * Resume, 5s latch), the `SurfaceContainer` push/clear, night via
 * `onConfigurationChanged`, and map touches via `onScroll`/`onClick` are all
 * identical. What changed is the shape: the component + category are
 * parameters (not Maps constants), and templates parse through
 * [HostTemplateParsers] into [HostTemplate] instead of the
 * NavigationTemplate-only `HostNavState`.
 *
 * Threading: `bind()` may be called from any thread; every blocking binder
 * round-trip runs on a background thread, never main. `setSurface` hops off
 * the caller (the `TextureView` callback is main, and the app's answer may
 * block); `clearSurface` stays synchronous so the service can release the
 * surface on return. Template callbacks post to main.
 *
 * This class IS the car host: it implements and calls the androidx.car.app
 * AIDL surface (ICarApp/ISurfaceCallback/IOnDoneCallback) that the library
 * restricts to itself, because hosting car apps is this module's purpose and
 * there is no public host-side API. RestrictedApi is a false positive here.
 */
@SuppressLint("RestrictedApi")
class HostSession(
    context: Context,
    private val component: ComponentName,
    private val category: String,
    /** App name for car-facing error messages. */
    private val label: CharSequence,
    /** The app's host validator rejected us; called on the handshake thread. */
    private val onRefused: () -> Unit = {},
    private val onTemplate: (HostTemplate) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var carApp: ICarApp? = null

    @Volatile private var surfaceCallback: ISurfaceCallback? = null

    @Volatile private var bound = false

    @Volatile private var handshakeDone = false

    /** Whether the app declared API 9 voice-assistant capabilities. */
    private val voiceCapabilities = AtomicReference(false)

    /** Whether the app registered an API 8 media playback token. */
    private val mediaToken = AtomicReference(false)

    private val surfaceLock = Any()
    private var localSurface: Surface? = null
    private var localWidth = 0
    private var localHeight = 0
    private var localDpi = DEFAULT_DPI

    @Volatile private var connection: ServiceConnection? = null

    /** Host-side mirror of the app's 5-template task stack (SPEC §2.2). */
    internal val taskStack = HostTaskStack()

    /** The component this session hosts. */
    fun componentName(): ComponentName = component

    /**
     * Whether the car-app service resolves. Uses the runtime enabled state: apps such as
     * Google Messages ship the service `enabled=false` and turn it on via
     * `setComponentEnabledSetting`, which `ServiceInfo.enabled` never reflects.
     */
    fun hasService(): Boolean =
        runCatching {
            appContext.packageManager.resolveService(Intent().setComponent(component), 0) != null
        }.getOrDefault(false)

    /** Binds the service; no-op when already bound or when the service is missing. */
    fun bind() {
        if (bound) return
        if (!hasService()) {
            Log.status(TAG, "$component missing; stays unhosted")
            postError("$label has turned off its car support.")
            return
        }
        val intent =
            Intent(CarAppService.SERVICE_INTERFACE).apply {
                this.component = this@HostSession.component
                addCategory(category)
                SessionInfoIntentEncoder.encode(SessionInfo(SessionInfo.DISPLAY_TYPE_MAIN, SESSION_ID), this)
            }
        val conn =
            object : ServiceConnection {
                override fun onServiceConnected(
                    name: ComponentName?,
                    binder: IBinder?,
                ) {
                    Log.status(TAG, "$component connected; starting handshake")
                    if (binder == null) {
                        Log.status(TAG, "$component connected with null binder")
                        postError("$label didn't respond.")
                        return
                    }
                    thread(name = "ma-auto-carhost", isDaemon = true) {
                        runHandshake(ICarApp.Stub.asInterface(binder))
                    }
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    Log.status(TAG, "$component disconnected")
                    carApp = null
                    bound = false
                    handshakeDone = false
                    mainHandler.post { onTemplate(HostTemplate.Pane(title = null)) }
                }

                override fun onBindingDied(name: ComponentName?) {
                    Log.status(TAG, "$component binding died")
                    carApp = null
                    bound = false
                    handshakeDone = false
                    postError("$label stopped unexpectedly.")
                }

                override fun onNullBinding(name: ComponentName?) {
                    Log.status(TAG, "$component returned null binding")
                    bound = false
                    mainHandler.post { onTemplate(HostTemplate.Pane(title = null)) }
                }
            }
        connection = conn
        Log.status(TAG, "binding car service $component")
        val ok =
            runCatching {
                appContext.bindService(intent, conn, Context.BIND_AUTO_CREATE)
            }.getOrDefault(false)
        bound = ok
        Log.status(TAG, "bindService returned $ok")
        if (!ok) {
            connection = null
            postError("Couldn't connect to $label.")
        }
    }

    /** Replaces the loading spinner with a terminal message; every dead-end bind path ends here. */
    private fun postError(message: String) {
        mainHandler.post { onTemplate(HostTemplate.Message(title = "Can't open $label", message = message)) }
    }

    /**
     * Hands a surface to the app.
     * Safe from any thread; the binder answer hops off the caller.
     */
    fun setSurface(
        surface: Surface,
        widthPx: Int,
        heightPx: Int,
    ) {
        synchronized(surfaceLock) {
            localSurface = surface
            localWidth = widthPx
            localHeight = heightPx
            localDpi = appContext.resources.displayMetrics.densityDpi
        }
        thread(name = "ma-auto-carhost-surface", isDaemon = true) { pushSurface() }
    }

    /**
     * The surface went away; tells the app synchronously so the service
     * can release the surface on return (same contract as `CarMapRenderer`:
     * the host releases the `Surface` as soon as this returns).
     */
    fun clearSurface() {
        val cb = surfaceCallback
        val last: Surface?
        val w: Int
        val h: Int
        val dpi: Int
        synchronized(surfaceLock) {
            last = localSurface
            w = localWidth
            h = localHeight
            dpi = localDpi
            localSurface = null
        }
        if (cb != null && last != null) {
            runCatching {
                val container = SurfaceContainer(last, w, h, dpi)
                bundleOf(container)?.let { cb.onSurfaceDestroyed(it, doneCallback()) }
            }.onFailure { Log.status(TAG, "onSurfaceDestroyed failed", it) }
        }
    }

    /** Pushes night as a configuration change; the app restyles its own map. */
    fun setNight(dark: Boolean) {
        val app = carApp ?: return
        if (!handshakeDone) return
        thread(name = "ma-auto-carhost-night", isDaemon = true) {
            runCatching {
                val config =
                    Configuration(appContext.resources.configuration).apply {
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                            if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                    }
                app.onConfigurationChanged(config, doneCallback())
            }.onFailure { Log.status(TAG, "onConfigurationChanged failed", it) }
        }
    }

    /**
     * Forwards one touch frame on the map surface to the app.
     * Main thread only (called from the nav renderer's touch listener).
     */
    fun injectMapTouch(
        action: Int,
        xPx: Float,
        yPx: Float,
    ): Boolean {
        val cb = surfaceCallback ?: return false
        return runCatching {
            when (action) {
                MotionEvent.ACTION_DOWN -> {
                    lastTouchX = xPx
                    lastTouchY = yPx
                    touchMoved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = xPx - lastTouchX
                    val dy = yPx - lastTouchY
                    if (!touchMoved && (dx * dx + dy * dy) < TOUCH_SLOP_PX_SQ) {
                        return true
                    }
                    touchMoved = true
                    lastTouchX = xPx
                    lastTouchY = yPx
                    cb.onScroll(dx, dy)
                }
                MotionEvent.ACTION_UP -> {
                    lastTouchX = xPx
                    lastTouchY = yPx
                    if (!touchMoved) cb.onClick(xPx, yPx)
                    touchMoved = false
                }
                MotionEvent.ACTION_CANCEL -> {
                    touchMoved = false
                }
                else -> return false
            }
            true
        }.getOrDefault(false)
    }

    @Volatile private var lastTouchX = 0f

    @Volatile private var lastTouchY = 0f

    @Volatile private var touchMoved = false

    /** Tears the session down; the service still owns the `Surface`. */
    fun unbind() {
        clearSurface()
        val app = carApp
        carApp = null
        handshakeDone = false
        // The app's own stack dies with the binding, so the host's quota
        // mirror must too: a rebind (resetApp) starts from the app's root,
        // not from wherever the dead stack left the count.
        taskStack.reset()
        if (app != null) {
            runCatching { app.onAppPause(doneCallback()) }
            runCatching { app.onAppStop(doneCallback()) }
        }
        connection?.let { runCatching { appContext.unbindService(it) } }
        connection = null
        bound = false
        surfaceCallback = null
    }

    // ----------------------------------------------------------------
    // Handshake (background thread only)
    // ----------------------------------------------------------------

    private fun runHandshake(app: ICarApp) {
        carApp = app
        Log.status(TAG, "starting car-app handshake for $component")
        val apiLevel = resolveNegotiatedApiLevel(app) ?: return
        if (!completeHandshake(app, apiLevel)) return
        if (!startCarAppLifecycle(app)) return
        handshakeDone = true
        mainHandler.post { onTemplate(HostTemplate.Pane(loading = true)) }
        fetchTemplate()
        pushSurface()
    }

    private fun completeHandshake(
        app: ICarApp,
        apiLevel: Int,
    ): Boolean {
        val handshake = bundleOf(HandshakeInfo(appContext.packageName, apiLevel))
        if (handshake == null) {
            postError("$label couldn't start.")
            return false
        }
        val result = roundTrip("onHandshakeCompleted") { cb -> app.onHandshakeCompleted(handshake, cb) }
        return when (result) {
            CallResult.OK -> true
            CallResult.REFUSED -> {
                Log.status(TAG, "$component refused this host")
                onRefused()
                postError("$label only works with car systems its developer has approved, like Android Auto.")
                false
            }
            CallResult.REJECTED -> {
                Log.status(TAG, "$component handshake rejected without host refusal (api=$apiLevel)")
                postError("$label couldn't start.")
                false
            }
            CallResult.FAILED -> {
                postError("$label didn't respond.")
                false
            }
        }
    }

    private fun startCarAppLifecycle(app: ICarApp): Boolean {
        val config = Configuration(appContext.resources.configuration)
        val intent = Intent(Intent.ACTION_MAIN)
        if (carApp !== app) return false
        val started =
            roundTrip("onAppCreate") { cb -> app.onAppCreate(carHostBinder, intent, config, cb) } == CallResult.OK &&
                carApp === app &&
                roundTrip("onAppStart") { cb -> app.onAppStart(cb) } == CallResult.OK &&
                carApp === app &&
                roundTrip("onAppResume") { cb -> app.onAppResume(cb) } == CallResult.OK
        if (carApp !== app) return false
        if (!started) {
            postError("$label couldn't start.")
            return false
        }
        return true
    }

    /**
     * Queries the app's [AppInfo] and negotiates the highest mutually supported
     * Car App API level. Returns null (after posting a clear error) only when
     * the app's `minCarAppApiLevel` exceeds our host maximum.
     */
    private fun resolveNegotiatedApiLevel(app: ICarApp): Int? {
        val hostMax = CarAppApiLevels.getLatest()
        val infoRef = AtomicReference<AppInfo?>(null)
        val latch = CountDownLatch(1)
        val cb =
            object : IOnDoneCallback.Stub() {
                override fun onSuccess(response: Bundleable?) {
                    infoRef.set(runCatching { response?.get() as? AppInfo }.getOrNull())
                    latch.countDown()
                }

                override fun onFailure(response: Bundleable?) {
                    Log.status(TAG, "getAppInfo failed for $component: $response")
                    latch.countDown()
                }

                override fun getInterfaceVersion(): Int = IOnDoneCallback.VERSION
            }
        runCatching { app.getAppInfo(cb) }.onFailure {
            Log.status(TAG, "getAppInfo threw for $component; falling back to API $hostMax", it)
            return hostMax
        }
        runCatching { latch.await(APP_INFO_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        val appInfo = infoRef.get() ?: return hostMax
        val negotiated =
            negotiateApiLevel(
                appMinApiLevel = appInfo.minCarAppApiLevel,
                appMaxApiLevel = appInfo.latestCarAppApiLevel,
                hostMaxApiLevel = hostMax,
            )
        if (negotiated == null) {
            Log.status(
                TAG,
                "$component requires minCarApiLevel=${appInfo.minCarAppApiLevel} > hostMax=$hostMax",
            )
            postError("$label requires a newer car host version.")
            return null
        }
        Log.status(
            TAG,
            "negotiated API level $negotiated for $component " +
                "(app=[${appInfo.minCarAppApiLevel}..${appInfo.latestCarAppApiLevel}], hostMax=$hostMax)",
        )
        return negotiated
    }

    /** Serializes one host object; null when the Bundler refuses it. */
    private fun bundleOf(value: Any): Bundleable? =
        runCatching {
            Bundleable.create(value)
        }.getOrNull()

    private enum class CallResult { OK, REFUSED, REJECTED, FAILED }

    /**
     * One blocking binder call with a 5s cap: REFUSED is an explicit host-validator
     * SecurityException, REJECTED is another app-reported failure, FAILED is timeout/binder throw.
     */
    private fun roundTrip(
        name: String,
        call: (IOnDoneCallback) -> Unit,
    ): CallResult {
        Log.status(TAG, "$name: calling for $component")
        val latch = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        val refused = AtomicReference(false)
        val cb =
            object : IOnDoneCallback.Stub() {
                override fun onSuccess(response: Bundleable?) {
                    Log.status(TAG, "$name: success")
                    latch.countDown()
                }

                override fun onFailure(response: Bundleable?) {
                    Log.status(TAG, "$name: failure $response")
                    refused.set(isHostValidatorRefusal(response))
                    failure.set(RuntimeException("$name failed: $response"))
                    latch.countDown()
                }

                override fun getInterfaceVersion(): Int = IOnDoneCallback.VERSION
            }
        runCatching { call(cb) }.onFailure {
            Log.status(TAG, "$name binder call threw", it)
            return CallResult.FAILED
        }
        val done = runCatching { latch.await(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (!done) Log.status(TAG, "$name timed out")
        failure.get()?.let { Log.status(TAG, "$name rejected", it) }
        return when {
            refused.get() -> CallResult.REFUSED
            failure.get() != null -> CallResult.REJECTED
            done -> CallResult.OK
            else -> CallResult.FAILED
        }
    }

    /** Pulls the current template and forwards it. Background thread. */
    fun fetchTemplate() {
        val app = carApp ?: return
        val managerRef = AtomicReference<androidx.car.app.IAppManager?>(null)
        val latch = CountDownLatch(1)
        val managerCb =
            object : IOnDoneCallback.Stub() {
                override fun onSuccess(response: Bundleable?) {
                    managerRef.set(runCatching { response?.get() as? androidx.car.app.IAppManager }.getOrNull())
                    latch.countDown()
                }

                override fun onFailure(response: Bundleable?) {
                    Log.status(TAG, "fetchTemplate: getManager failure $response")
                    latch.countDown()
                }

                override fun getInterfaceVersion(): Int = IOnDoneCallback.VERSION
            }
        runCatching { app.getManager(CarContext.APP_SERVICE, managerCb) }
            .onFailure {
                Log.status(TAG, "getManager threw", it)
                postError("$label didn't respond.")
                return
            }
        runCatching { latch.await(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        val manager =
            managerRef.get() ?: run {
                Log.status(TAG, "getManager returned no manager")
                postError("$label didn't respond.")
                return
            }
        val templateRef = AtomicReference<Any?>(null)
        val templateLatch = CountDownLatch(1)
        val templateCb =
            object : IOnDoneCallback.Stub() {
                override fun onSuccess(response: Bundleable?) {
                    templateRef.set(runCatching { response?.get() }.getOrNull())
                    templateLatch.countDown()
                }

                override fun onFailure(response: Bundleable?) {
                    Log.status(TAG, "fetchTemplate: getTemplate failure $response")
                    templateLatch.countDown()
                }

                override fun getInterfaceVersion(): Int = IOnDoneCallback.VERSION
            }
        runCatching { manager.getTemplate(templateCb) }
            .onFailure {
                Log.status(TAG, "getTemplate threw", it)
                postError("$label didn't respond.")
                return
            }
        runCatching { templateLatch.await(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        val wrapper =
            templateRef.get() as? androidx.car.app.model.TemplateWrapper ?: run {
                Log.status(TAG, "getTemplate returned no template for $component")
                postError("$label didn't respond.")
                return
            }
        val parsed =
            HostTemplateParsers.parse(
                wrapper = wrapper,
                onBackPressed = {
                    thread(name = "ma-auto-carhost-back", isDaemon = true) {
                        runCatching { manager.onBackPressed(doneCallback()) }
                            .onFailure { Log.status(TAG, "onBackPressed failed for $component", it) }
                    }
                },
            )
        taskStack.record(parsed)
        if (!taskStack.isAllowed(parsed)) {
            Log.status(TAG, "task quota exceeded for $component; showing error pane")
            mainHandler.post { onTemplate(HostTemplate.Pane(title = "Too many screens")) }
            return
        }
        mainHandler.post { onTemplate(parsed) }
    }

    private fun pushSurface() {
        val cb = surfaceCallback ?: return
        val surface: Surface
        val w: Int
        val h: Int
        val dpi: Int
        synchronized(surfaceLock) {
            surface = localSurface ?: return
            w = localWidth
            h = localHeight
            dpi = localDpi
        }
        if (w <= 0 || h <= 0) return
        runCatching {
            bundleOf(SurfaceContainer(surface, w, h, dpi))
                ?.let { cb.onSurfaceAvailable(it, doneCallback()) }
        }.onFailure { Log.status(TAG, "onSurfaceAvailable failed", it) }
    }

    private fun doneCallback(): IOnDoneCallback =
        object : IOnDoneCallback.Stub() {
            override fun onSuccess(response: Bundleable?) = Unit

            override fun onFailure(response: Bundleable?) {
                Log.status(TAG, "host call rejected: $response")
            }

            override fun getInterfaceVersion(): Int = IOnDoneCallback.VERSION
        }

    // ----------------------------------------------------------------
    // Host binders (these ARE the host the app talks to)
    // ----------------------------------------------------------------

    private val carHostBinder =
        object : ICarHost.Stub() {
            override fun startCarApp(intent: Intent?) {
                val validated =
                    com.vayunmathur.auto.intents.AutoEntryIntents.sanitizeCarHostLaunch(
                        intent = intent,
                        hostPackageName = appContext.packageName,
                    ) ?: run {
                        if (intent != null) {
                            Log.status(TAG, "rejected unsafe startCarApp intent from $component")
                        }
                        return
                    }
                try {
                    appContext.startActivity(validated)
                } catch (e: android.content.ActivityNotFoundException) {
                    Log.status(TAG, "startCarApp target not found for $component", e)
                } catch (e: SecurityException) {
                    Log.status(TAG, "startCarApp denied for $component", e)
                }
            }

            override fun getHost(hostType: String?): IBinder =
                when (hostType) {
                    CarContext.APP_SERVICE -> appHostBinder.asBinder()
                    CarContext.NAVIGATION_SERVICE -> navHostBinder.asBinder()
                    CarContext.CONSTRAINT_SERVICE -> constraintHostBinder.asBinder()
                    CarContext.MEDIA_PLAYBACK_SERVICE -> mediaHostBinder.asBinder()
                    CarContext.SUGGESTION_SERVICE -> suggestionHostBinder.asBinder()
                    else -> throw InvalidParameterException("Invalid host type: $hostType")
                }

            override fun finish() = Unit

            override fun getInterfaceVersion(): Int = ICarHost.VERSION
        }

    private val appHostBinder =
        object : IAppHost.Stub() {
            override fun invalidate() {
                thread(name = "ma-auto-carhost-invalidate", isDaemon = true) { fetchTemplate() }
            }

            override fun showToast(
                text: CharSequence?,
                duration: Int,
            ) {
                Log.status(TAG, "car toast: $text")
            }

            override fun setSurfaceCallback(callback: ISurfaceCallback?) {
                surfaceCallback = callback
                thread(name = "ma-auto-carhost-surface", isDaemon = true) { pushSurface() }
            }

            override fun sendLocation(location: android.location.Location?) = Unit

            override fun showAlert(alert: Bundleable?) {
                Log.status(TAG, "car alert shown (not rendered)")
            }

            override fun dismissAlert(alertId: Int) = Unit

            override fun openMicrophone(request: Bundleable?): Bundleable =
                throw RemoteException("openMicrophone not supported")

            override fun getInterfaceVersion(): Int = IAppHost.VERSION
        }

    private val navHostBinder =
        object : INavigationHost.Stub() {
            override fun navigationStarted() {
                Log.status(TAG, "$component navigation started")
                taskStack.reset() // NavigationTemplate resets the task quota
            }

            override fun navigationEnded() {
                Log.status(TAG, "$component navigation ended")
                mainHandler.post { onTemplate(HostTemplate.Pane(title = null)) }
            }

            override fun updateTrip(trip: Bundleable?) = Unit

            override fun setVoiceAssistantCapabilities(capabilities: Bundleable?) {
                // API 9: nav apps declare voice actions/disruptions/consent.
                // This host has no voice pipeline of its own — GAL carries mic
                // audio on ch6 (MicSourceChannel) and the phone resolves intents.
                // Record receipt so a future voice route can consume it.
                Log.status(TAG, "$component voice-assistant capabilities received")
                voiceCapabilities.set(capabilities != null)
            }

            override fun getInterfaceVersion(): Int = androidx.car.app.navigation.INavigationHost.VERSION
        }

    private val constraintHostBinder =
        object : IConstraintHost.Stub() {
            override fun getContentLimit(contentLimitType: Int): Int = CONTENT_LIMIT_DEFAULT

            override fun isAppDrivenRefreshEnabled(): Boolean = false

            override fun getInterfaceVersion(): Int = IConstraintHost.VERSION
        }

    // API 3: vehicle hardware is NOT dispatched through car-app IPC on this
    // host — and deliberately so (GAL-vs-car-app decision, recorded):
    // `SensorChannel` already streams GPS/sensors over the GAL sensor proto,
    // and car climate has no GAL counterpart at all. Apps calling
    // `CarHardwareManager` against this host get `UNIMPLEMENTED`/`UNAVAILABLE`
    // `CarValue`s (the library default when no hardware host answers), and
    // should read location through the platform `LocationManager` path they
    // already use. A `CarHardwareManager`→GAL bridge is a follow-up, not part
    // of this template rollout.

    /**
     * API 8: receives the app's `MediaSessionCompat.Token` bundle.
     *
     * GAL-vs-car-app decision (recorded): the token is bridged, not forked.
     * `MusicCaptureService` keeps owning phone-side capture; this stub logs
     * receipt so a future host media UI can read playback state from the
     * token. No new GAL proto — media browse/playback stays on the car-app
     * channel, GAL ch5/ch6 carry the audio bytes as before.
     */
    private val mediaHostBinder =
        object : androidx.car.app.media.IMediaPlaybackHost.Stub() {
            override fun registerMediaSessionToken(token: Bundleable?) {
                Log.status(TAG, "$component media playback token registered")
                mediaToken.set(token != null)
            }

            override fun getInterfaceVersion(): Int = androidx.car.app.media.IMediaPlaybackHost.VERSION
        }

    /**
     * API 5: receives nav suggestion bundles. Same bridge policy as media:
     * logged, not re-transported — GAL `navigation.proto` stays a stub and
     * `NavStatusChannel` keeps carrying guidance bytes.
     */
    private val suggestionHostBinder =
        object : androidx.car.app.suggestion.ISuggestionHost.Stub() {
            override fun updateSuggestions(suggestions: Bundleable?) {
                Log.status(TAG, "$component suggestions updated")
            }

            override fun getInterfaceVersion(): Int = androidx.car.app.suggestion.ISuggestionHost.VERSION
        }

    internal companion object {
        private const val TAG = "MaAuto.HostSession"
        private const val SESSION_ID = "main"
        private const val DEFAULT_DPI = 160
        private const val APP_INFO_TIMEOUT_MS = 2_000L
        private const val CALL_TIMEOUT_MS = 5_000L
        private const val CONTENT_LIMIT_DEFAULT = 6
        private const val TOUCH_SLOP_PX_SQ = 64f

        /**
         * Negotiates the Car App API level for one app: returns
         * `min(hostMaxApiLevel, appMaxApiLevel)` clamped to `[appMinApiLevel, hostMaxApiLevel]`,
         * or null when the app requires a higher API level than our host supports.
         */
        internal fun negotiateApiLevel(
            appMinApiLevel: Int,
            appMaxApiLevel: Int,
            hostMaxApiLevel: Int = CarAppApiLevels.getLatest(),
        ): Int? {
            val effectiveHostMax = hostMaxApiLevel.coerceAtLeast(CarAppApiLevels.LEVEL_1)
            val safeMin = appMinApiLevel.coerceAtLeast(CarAppApiLevels.LEVEL_1)
            if (safeMin > effectiveHostMax) return null
            val safeMax = maxOf(safeMin, appMaxApiLevel)
            return minOf(effectiveHostMax, safeMax).coerceIn(safeMin, effectiveHostMax)
        }

        /**
         * Returns true only when [response] carries an explicit `SecurityException` /
         * `HostValidator` rejection from the app (never on timeouts, null bundles, or
         * transient binder/state failures).
         */
        internal fun isHostValidatorRefusal(response: Bundleable?): Boolean {
            val failure = runCatching { response?.get() as? FailureResponse }.getOrNull() ?: return false
            if (failure.errorType == FailureResponse.SECURITY_EXCEPTION) return true
            val trace = runCatching { failure.stackTrace }.getOrNull().orEmpty()
            return trace.contains("SecurityException") || trace.contains("HostValidator")
        }
    }
}
