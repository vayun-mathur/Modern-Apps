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
import android.view.MotionEvent
import android.view.Surface
import androidx.car.app.AppInfo
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.FailureResponse
import androidx.car.app.HandshakeInfo
import androidx.car.app.ICarApp
import androidx.car.app.IOnDoneCallback
import androidx.car.app.ISurfaceCallback
import androidx.car.app.SessionInfo
import androidx.car.app.SessionInfoIntentEncoder
import androidx.car.app.SurfaceContainer
import androidx.car.app.serialization.Bundleable
import androidx.car.app.versioning.CarAppApiLevels
import com.vayunmathur.library.carhost.HostTemplate
import com.vayunmathur.library.carhost.HostTemplateParsers
import com.vayunmathur.library.log.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * One hosted car-app session: binds a single `CarAppService` component and
 * implements the host binders so the launcher renders whatever it publishes.
 *
 * Binds directly first; when a third-party app's `HostValidator` refuses our
 * package (or direct bind fails) on MAOS, transparently rebinds through
 * [MaosCarHostBridgeClient] using the bridge's trusted host package (`"android"`).
 *
 * Threading: `bind()` may be called from any thread; blocking binder calls run
 * off main. `clearSurface` stays synchronous so the service can release the
 * `Surface` on return. Template callbacks post to main.
 *
 * Implements and calls the restricted androidx.car.app AIDL host surface
 * (there is no public host-side API); RestrictedApi is a false positive here.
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

    /** Bridge used for MAOS UID-1000 fallback when direct host validation refuses us. */
    @Volatile internal var bridge: CarHostBridge = MaosCarHostBridgeClient

    @Volatile private var carApp: ICarApp? = null

    @Volatile private var surfaceCallback: ISurfaceCallback? = null

    @Volatile private var bound = false

    @Volatile private var handshakeDone = false

    @Volatile private var sessionGeneration = 0

    @Volatile private var bridgedBinding: BridgedBinding? = null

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
        val gen = ++sessionGeneration
        val intent = buildBindIntent()
        val conn = createDirectConnection(gen)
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
            if (bridge.isAvailable(appContext)) {
                bound = true
                thread(name = "ma-auto-carhost-bridge", isDaemon = true) {
                    if (!bindViaBridge(gen)) {
                        if (sessionGeneration == gen) {
                            bound = false
                            postError("Couldn't connect to $label.")
                        }
                    }
                }
            } else {
                postError("Couldn't connect to $label.")
            }
        }
    }

    private fun buildBindIntent(): Intent =
        Intent(CarAppService.SERVICE_INTERFACE).apply {
            this.component = this@HostSession.component
            addCategory(category)
            SessionInfoIntentEncoder.encode(SessionInfo(SessionInfo.DISPLAY_TYPE_MAIN, SESSION_ID), this)
        }

    private fun createDirectConnection(gen: Int): ServiceConnection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName?,
                binder: IBinder?,
            ) {
                if (connection !== this || sessionGeneration != gen) return
                Log.status(TAG, "$component connected; starting handshake")
                if (binder == null) {
                    Log.status(TAG, "$component connected with null binder")
                    postError("$label didn't respond.")
                    return
                }
                thread(name = "ma-auto-carhost", isDaemon = true) {
                    runHandshake(
                        app = ICarApp.Stub.asInterface(binder),
                        hostPackageName = appContext.packageName,
                        allowBridgeFallback = true,
                        gen = gen,
                    )
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (connection !== this) return
                Log.status(TAG, "$component disconnected")
                carApp = null
                bound = false
                handshakeDone = false
                mainHandler.post { onTemplate(HostTemplate.Pane(title = null)) }
            }

            override fun onBindingDied(name: ComponentName?) {
                if (connection !== this) return
                Log.status(TAG, "$component binding died")
                carApp = null
                bound = false
                handshakeDone = false
                postError("$label stopped unexpectedly.")
            }

            override fun onNullBinding(name: ComponentName?) {
                if (connection !== this) return
                Log.status(TAG, "$component returned null binding")
                bound = false
                mainHandler.post { onTemplate(HostTemplate.Pane(title = null)) }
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
        sessionGeneration++
        clearSurface()
        val app = carApp
        carApp = null
        handshakeDone = false
        taskStack.reset()
        if (app != null) {
            runCatching { app.onAppPause(doneCallback()) }
            runCatching { app.onAppStop(doneCallback()) }
        }
        connection?.let { runCatching { appContext.unbindService(it) } }
        connection = null
        releaseBridgedBinding()
        bound = false
        surfaceCallback = null
    }

    private fun releaseBridgedBinding(clearSession: Boolean = false) {
        if (clearSession) {
            carApp = null
            bound = false
        }
        val active = bridgedBinding ?: return
        bridgedBinding = null
        runCatching { active.release() }
    }

    // ----------------------------------------------------------------
    // Handshake (background thread only)
    // ----------------------------------------------------------------

    private fun runHandshake(app: ICarApp) {
        runHandshake(
            app = app,
            hostPackageName = appContext.packageName,
            allowBridgeFallback = true,
            gen = sessionGeneration,
        )
    }

    private fun runHandshake(
        app: ICarApp,
        hostPackageName: String,
        allowBridgeFallback: Boolean,
        gen: Int,
    ) {
        carApp = app
        Log.status(TAG, "starting car-app handshake for $component (host=$hostPackageName)")
        val apiLevel = resolveNegotiatedApiLevel(app)
        if (apiLevel == null) {
            if (!allowBridgeFallback) releaseBridgedBinding(clearSession = true)
            return
        }
        if (!completeHandshake(app, apiLevel, hostPackageName, allowBridgeFallback, gen)) return
        if (!startCarAppLifecycle(app)) {
            if (!allowBridgeFallback) releaseBridgedBinding(clearSession = true)
            return
        }
        handshakeDone = true
        mainHandler.post { onTemplate(HostTemplate.Pane(loading = true)) }
        fetchTemplate()
        pushSurface()
    }

    private fun completeHandshake(
        app: ICarApp,
        apiLevel: Int,
        hostPackageName: String,
        allowBridgeFallback: Boolean,
        gen: Int,
    ): Boolean {
        val handshake = bundleOf(HandshakeInfo(hostPackageName, apiLevel))
        if (handshake == null) {
            if (!allowBridgeFallback) releaseBridgedBinding(clearSession = true)
            postError("$label couldn't start.")
            return false
        }
        val result = roundTrip("onHandshakeCompleted") { cb -> app.onHandshakeCompleted(handshake, cb) }
        return when (result) {
            CallResult.OK -> true
            CallResult.REFUSED -> handleHandshakeRefused(allowBridgeFallback, gen)
            CallResult.REJECTED -> {
                Log.status(TAG, "$component handshake rejected without host refusal (api=$apiLevel)")
                if (!allowBridgeFallback) releaseBridgedBinding(clearSession = true)
                postError("$label couldn't start.")
                false
            }
            CallResult.FAILED -> {
                if (!allowBridgeFallback) releaseBridgedBinding(clearSession = true)
                postError("$label didn't respond.")
                false
            }
        }
    }

    private fun handleHandshakeRefused(
        allowBridgeFallback: Boolean,
        gen: Int,
    ): Boolean {
        if (allowBridgeFallback && bridge.isAvailable(appContext)) {
            Log.status(TAG, "$component refused direct host; retrying via MAOS bridge")
            carApp = null
            connection?.let { runCatching { appContext.unbindService(it) } }
            connection = null
            if (bindViaBridge(gen)) return false
        }
        Log.status(TAG, "$component refused this host")
        if (!allowBridgeFallback) releaseBridgedBinding(clearSession = true)
        onRefused()
        postError("$label only works with car systems its developer has approved, like Android Auto.")
        return false
    }

    private fun bindViaBridge(gen: Int): Boolean {
        if (sessionGeneration != gen) return true
        val binding = bridge.bindCarApp(appContext, component, buildBindIntent()) ?: return false
        if (sessionGeneration != gen) {
            runCatching { binding.release() }
            return true
        }
        bridgedBinding = binding
        bound = true
        val bridgedApp = ICarApp.Stub.asInterface(binding.binder)
        if (bridgedApp == null) {
            releaseBridgedBinding(clearSession = true)
            return false
        }
        runHandshake(
            app = bridgedApp,
            hostPackageName = binding.hostPackageName,
            allowBridgeFallback = false,
            gen = gen,
        )
        return true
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

    private val appHostBinder =
        HostSessionBinders.createAppHost(
            onInvalidate = {
                thread(name = "ma-auto-carhost-invalidate", isDaemon = true) { fetchTemplate() }
            },
            onSurfaceCallback = { callback ->
                surfaceCallback = callback
                thread(name = "ma-auto-carhost-surface", isDaemon = true) { pushSurface() }
            },
        )

    private val navHostBinder =
        HostSessionBinders.createNavHost(
            component = component,
            voiceCapabilities = voiceCapabilities,
            onStarted = { taskStack.reset() },
            onEnded = { mainHandler.post { onTemplate(HostTemplate.Pane(title = null)) } },
        )

    private val constraintHostBinder = HostSessionBinders.createConstraintHost()

    private val mediaHostBinder = HostSessionBinders.createMediaHost(component, mediaToken)

    private val suggestionHostBinder = HostSessionBinders.createSuggestionHost(component)

    private val carHostBinder =
        HostSessionBinders.createCarHost(
            appContext = appContext,
            component = component,
            hostLookup = { hostType ->
                HostSessionBinders.resolveHostBinder(
                    hostType = hostType,
                    binders =
                        HostSessionBinders.hostServiceMap(
                            appHost = appHostBinder,
                            navHost = navHostBinder,
                            constraintHost = constraintHostBinder,
                            mediaHost = mediaHostBinder,
                            suggestionHost = suggestionHostBinder,
                        ),
                )
            },
        )

    internal companion object {
        private const val TAG = "MaAuto.HostSession"
        private const val SESSION_ID = "main"
        private const val DEFAULT_DPI = 160
        private const val APP_INFO_TIMEOUT_MS = 2_000L
        private const val CALL_TIMEOUT_MS = 5_000L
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
