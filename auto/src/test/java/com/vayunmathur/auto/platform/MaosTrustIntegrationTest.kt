package com.vayunmathur.auto.platform

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Looper
import androidx.car.app.AppInfo
import androidx.car.app.CarAppService
import androidx.car.app.FailureResponse
import androidx.car.app.HandshakeInfo
import androidx.car.app.IAppManager
import androidx.car.app.ICarApp
import androidx.car.app.ICarHost
import androidx.car.app.IOnDoneCallback
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.TemplateWrapper
import androidx.car.app.serialization.Bundleable
import androidx.media3.common.MediaItem
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.test.core.app.ApplicationProvider
import com.google.common.util.concurrent.Futures
import com.vayunmathur.auto.notifications.MessageMirrorService
import com.vayunmathur.library.carhost.HostTemplate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class MaosTrustIntegrationTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val targetComponent = ComponentName("com.thirdparty.nav", "com.thirdparty.nav.CarService")

    private fun idleMain() = Shadows.shadowOf(Looper.getMainLooper()).idle()

    private fun HostSession.invokeHandshake(carApp: ICarApp) {
        val m =
            HostSession::class.java
                .getDeclaredMethod("runHandshake", ICarApp::class.java)
                .apply { isAccessible = true }
        m.invoke(this, carApp)
    }

    private class FakeManager(
        private val wrapper: TemplateWrapper,
    ) : IAppManager.Stub() {
        override fun getTemplate(cb: IOnDoneCallback?) {
            cb?.onSuccess(Bundleable.create(wrapper))
        }

        override fun onBackPressed(cb: IOnDoneCallback?) = Unit

        override fun startLocationUpdates(cb: IOnDoneCallback?) = Unit

        override fun stopLocationUpdates(cb: IOnDoneCallback?) = Unit

        override fun getInterfaceVersion(): Int = IAppManager.VERSION
    }

    private class HostValidatingCarApp(
        private val allowedHostPackage: String?,
        private val templateTitle: String = "ThirdPartyNav",
        private val appInfo: AppInfo = AppInfo(1, 7, "1.7.0"),
    ) : ICarApp.Stub() {
        val seenHostPackage = AtomicReference<String?>(null)
        val seenApiLevel = AtomicReference<Int?>(null)
        val pauseCount = AtomicInteger(0)
        val stopCount = AtomicInteger(0)
        val resumedLatch = CountDownLatch(1)

        override fun onHandshakeCompleted(
            info: Bundleable?,
            cb: IOnDoneCallback?,
        ) {
            val handshake = runCatching { info?.get() as? HandshakeInfo }.getOrNull()
            seenHostPackage.set(handshake?.hostPackageName)
            seenApiLevel.set(handshake?.hostCarAppApiLevel)
            if (allowedHostPackage != null && handshake?.hostPackageName == allowedHostPackage) {
                cb?.onSuccess(null)
            } else {
                cb?.onFailure(
                    Bundleable.create(
                        FailureResponse(SecurityException("Host not allowed by HostValidator")),
                    ),
                )
            }
        }

        override fun onAppCreate(
            host: ICarHost?,
            intent: Intent?,
            config: Configuration?,
            cb: IOnDoneCallback?,
        ) {
            cb?.onSuccess(null)
        }

        override fun onAppStart(cb: IOnDoneCallback?) {
            cb?.onSuccess(null)
        }

        override fun onAppResume(cb: IOnDoneCallback?) {
            resumedLatch.countDown()
            cb?.onSuccess(null)
        }

        override fun onAppPause(cb: IOnDoneCallback?) {
            pauseCount.incrementAndGet()
            cb?.onSuccess(null)
        }

        override fun onAppStop(cb: IOnDoneCallback?) {
            stopCount.incrementAndGet()
            cb?.onSuccess(null)
        }

        override fun onNewIntent(
            intent: Intent?,
            cb: IOnDoneCallback?,
        ) = Unit

        override fun onConfigurationChanged(
            config: Configuration?,
            cb: IOnDoneCallback?,
        ) {
            cb?.onSuccess(null)
        }

        override fun getManager(
            type: String?,
            cb: IOnDoneCallback?,
        ) {
            val wrapper =
                TemplateWrapper.wrap(
                    PaneTemplate.Builder(Pane.Builder().setLoading(true).build()).setTitle(templateTitle).build(),
                )
            cb?.onSuccess(Bundleable.create(FakeManager(wrapper)))
        }

        override fun getAppInfo(cb: IOnDoneCallback?) {
            cb?.onSuccess(Bundleable.create(appInfo))
        }

        override fun getAppTheme(cb: IOnDoneCallback?) = Unit

        override fun getInterfaceVersion(): Int = ICarApp.VERSION
    }

    private class FakeCarHostBridge(
        private val available: Boolean = true,
        private val bridgedApp: ICarApp.Stub? = null,
        private val hostPackageName: String = "android",
    ) : CarHostBridge {
        val bindCalls = AtomicInteger(0)
        val releaseCalls = AtomicInteger(0)
        var lastTarget: ComponentName? = null
        var lastIntent: Intent? = null

        override fun isAvailable(context: Context): Boolean = available

        override fun bindCarApp(
            context: Context,
            target: ComponentName,
            bindIntent: Intent,
        ): BridgedBinding? {
            bindCalls.incrementAndGet()
            lastTarget = target
            lastIntent = bindIntent
            val stub = bridgedApp ?: return null
            return BridgedBinding(
                binder = stub.asBinder(),
                hostPackageName = hostPackageName,
                release = { releaseCalls.incrementAndGet() },
            )
        }

        override fun bindMediaBrowser(
            context: Context,
            target: ComponentName,
        ): BridgedBinding? = null
    }

    // ----------------------------------------------------------------
    // HostSession MAOS bridge fallback
    // ----------------------------------------------------------------

    @Test
    fun `HostSession retries via MAOS bridge on SecurityException, sends android host, and releases on unbind`() {
        val templates = mutableListOf<HostTemplate>()
        val refusedCalls = AtomicInteger(0)
        val directApp = HostValidatingCarApp(allowedHostPackage = "android", templateTitle = "Waze")
        val bridgedApp = HostValidatingCarApp(allowedHostPackage = "android", templateTitle = "Waze")
        val fakeBridge = FakeCarHostBridge(available = true, bridgedApp = bridgedApp, hostPackageName = "android")

        val session =
            HostSession(
                context = app,
                component = targetComponent,
                category = CarAppService.CATEGORY_NAVIGATION_APP,
                label = "Waze",
                onRefused = { refusedCalls.incrementAndGet() },
            ) { templates += it }.apply {
                bridge = fakeBridge
            }

        session.invokeHandshake(directApp)
        idleMain()

        assertEquals(0, refusedCalls.get())
        assertEquals(app.packageName, directApp.seenHostPackage.get())
        assertEquals(1, fakeBridge.bindCalls.get())
        assertEquals(targetComponent, fakeBridge.lastTarget)
        assertEquals(CarAppService.SERVICE_INTERFACE, fakeBridge.lastIntent?.action)
        assertEquals("android", bridgedApp.seenHostPackage.get())
        assertEquals(7, bridgedApp.seenApiLevel.get())
        assertTrue(templates.filterIsInstance<HostTemplate.Pane>().any { it.title == "Waze" })
        assertTrue(templates.filterIsInstance<HostTemplate.Message>().isEmpty())
        assertEquals(0, fakeBridge.releaseCalls.get())

        session.unbind()
        assertEquals(1, bridgedApp.pauseCount.get())
        assertEquals(1, bridgedApp.stopCount.get())
        assertEquals(1, fakeBridge.releaseCalls.get())
    }

    @Test
    fun `HostSession marks app refused once and releases bridge when bridged handshake also refuses`() {
        val templates = mutableListOf<HostTemplate>()
        val refusedCalls = AtomicInteger(0)
        val directApp = HostValidatingCarApp(allowedHostPackage = null)
        val bridgedApp = HostValidatingCarApp(allowedHostPackage = null)
        val fakeBridge = FakeCarHostBridge(available = true, bridgedApp = bridgedApp)

        val session =
            HostSession(
                context = app,
                component = targetComponent,
                category = CarAppService.CATEGORY_NAVIGATION_APP,
                label = "StrictApp",
                onRefused = { refusedCalls.incrementAndGet() },
            ) { templates += it }.apply {
                bridge = fakeBridge
            }

        session.invokeHandshake(directApp)
        idleMain()

        assertEquals(1, fakeBridge.bindCalls.get())
        assertEquals(1, fakeBridge.releaseCalls.get())
        assertEquals(1, refusedCalls.get())
        val msg = templates.filterIsInstance<HostTemplate.Message>().single()
        assertTrue(msg.message!!.contains("only works with car systems"))
    }

    @Test
    fun `HostSession does not retry when bridge is unavailable on stock Android`() {
        val templates = mutableListOf<HostTemplate>()
        val refusedCalls = AtomicInteger(0)
        val directApp = HostValidatingCarApp(allowedHostPackage = null)
        val fakeBridge = FakeCarHostBridge(available = false)

        val session =
            HostSession(
                context = app,
                component = targetComponent,
                category = CarAppService.CATEGORY_NAVIGATION_APP,
                label = "StrictApp",
                onRefused = { refusedCalls.incrementAndGet() },
            ) { templates += it }.apply {
                bridge = fakeBridge
            }

        session.invokeHandshake(directApp)
        idleMain()

        assertEquals(0, fakeBridge.bindCalls.get())
        assertEquals(1, refusedCalls.get())
        assertEquals(1, templates.filterIsInstance<HostTemplate.Message>().size)
    }

    @Test
    fun `HostSession falls back to MAOS bridge when direct bindService returns false`() {
        val svcInfo =
            ServiceInfo().apply {
                packageName = targetComponent.packageName
                name = targetComponent.className
            }
        Shadows.shadowOf(app.packageManager).addResolveInfoForIntent(
            Intent().setComponent(targetComponent),
            ResolveInfo().apply { serviceInfo = svcInfo },
        )
        Shadows.shadowOf(app).declareActionUnbindable(CarAppService.SERVICE_INTERFACE)

        val templates = mutableListOf<HostTemplate>()
        val bridgedApp = HostValidatingCarApp(allowedHostPackage = "android", templateTitle = "BridgedDirectFail")
        val fakeBridge = FakeCarHostBridge(available = true, bridgedApp = bridgedApp)
        val session =
            HostSession(
                context = app,
                component = targetComponent,
                category = CarAppService.CATEGORY_NAVIGATION_APP,
                label = "BridgedApp",
            ) { templates += it }.apply {
                bridge = fakeBridge
            }

        session.bind()
        assertTrue(bridgedApp.resumedLatch.await(5, TimeUnit.SECONDS))
        repeat(20) {
            idleMain()
            if (templates.filterIsInstance<HostTemplate.Pane>().any { it.title == "BridgedDirectFail" }) {
                return@repeat
            }
            Thread.sleep(10)
        }
        assertTrue(templates.filterIsInstance<HostTemplate.Pane>().any { it.title == "BridgedDirectFail" })
        session.unbind()
        assertEquals(1, fakeBridge.releaseCalls.get())
    }

    // ----------------------------------------------------------------
    // MediaPlaybackMonitor MEDIA_CONTENT_CONTROL
    // ----------------------------------------------------------------

    @Test
    fun `MediaPlaybackMonitor uses null component with MEDIA_CONTENT_CONTROL and MessageMirrorService without`() {
        val monitor = MediaPlaybackMonitor(app) {}
        val expectedFallback = ComponentName(app, MessageMirrorService::class.java)

        // Stock Android (permission absent): uses MessageMirrorService component.
        assertEquals(expectedFallback, monitor.activeSessionListenerComponent())
        assertEquals(
            expectedFallback,
            MediaPlaybackMonitor.resolveActiveSessionListenerComponent(app, expectedFallback),
        )

        // MAOS (MEDIA_CONTENT_CONTROL granted): passes null component directly.
        Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.MEDIA_CONTENT_CONTROL)
        assertNull(monitor.activeSessionListenerComponent())
        assertNull(MediaPlaybackMonitor.resolveActiveSessionListenerComponent(app, expectedFallback))

        monitor.start()
        idleMain()
        monitor.stop()
        idleMain()
    }

    // ----------------------------------------------------------------
    // CarMediaBrowserHost Android Auto root hints + null fallback
    // ----------------------------------------------------------------

    @Test
    fun `CarMediaBrowserHost builds exact Android Auto LibraryParams root hints`() {
        val params = CarMediaBrowserHost.buildAndroidAutoRootHints()
        val extras = params.extras
        assertTrue(extras.getBoolean(CarMediaBrowserHost.EXTRA_CONTENT_STYLE_SUPPORTED))
        assertEquals(2, extras.getInt(CarMediaBrowserHost.EXTRA_CONTENT_STYLE_BROWSABLE_HINT))
        assertEquals(1, extras.getInt(CarMediaBrowserHost.EXTRA_CONTENT_STYLE_PLAYABLE_HINT))
        assertTrue(extras.getBoolean(CarMediaBrowserHost.EXTRA_SEARCH_SUPPORTED))
        assertEquals(512, extras.getInt(CarMediaBrowserHost.EXTRA_MEDIA_ART_SIZE_HINT_PIXELS))
    }

    private fun browsableRootItem(id: String): MediaItem =
        MediaItem
            .Builder()
            .setMediaId(id)
            .setMediaMetadata(
                androidx.media3.common.MediaMetadata
                    .Builder()
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .build(),
            ).build()

    @Test
    fun `CarMediaBrowserHost uses Android Auto hints on first call without fallback when root succeeds`() {
        val receivedParams = mutableListOf<MediaLibraryService.LibraryParams?>()
        val host = CarMediaBrowserHost(app)
        val rootItem = browsableRootItem("auto-root")
        host.libraryRootFetcher = { params ->
            receivedParams += params
            Futures.immediateFuture(LibraryResult.ofItem(rootItem, null))
        }

        host.loadLibraryRoot()
        idleMain()

        assertEquals(1, receivedParams.size)
        assertNotNull(receivedParams.single())
        assertEquals(
            512,
            receivedParams.single()!!.extras.getInt(CarMediaBrowserHost.EXTRA_MEDIA_ART_SIZE_HINT_PIXELS),
        )
        assertEquals("auto-root", host.state.value.rootId)
        assertNull(host.state.value.errorMessage)
    }

    @Test
    fun `CarMediaBrowserHost falls back to null LibraryParams when hinted root returns error or throws`() {
        val receivedParams = mutableListOf<MediaLibraryService.LibraryParams?>()
        val host = CarMediaBrowserHost(app)
        val fallbackItem = browsableRootItem("fallback-root")
        host.libraryRootFetcher = { params ->
            receivedParams += params
            if (params != null) {
                Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE))
            } else {
                Futures.immediateFuture(LibraryResult.ofItem(fallbackItem, null))
            }
        }

        host.loadLibraryRoot()
        idleMain()

        assertEquals(2, receivedParams.size)
        assertNotNull(receivedParams[0])
        assertNull(receivedParams[1])
        assertEquals("fallback-root", host.state.value.rootId)

        // Exception on hinted call also falls back cleanly to null params.
        val throwParams = mutableListOf<MediaLibraryService.LibraryParams?>()
        val throwHost = CarMediaBrowserHost(app)
        val recoveredItem = browsableRootItem("recovered-root")
        throwHost.libraryRootFetcher = { params ->
            throwParams += params
            if (params != null) {
                throw IllegalArgumentException("unsupported hints")
            }
            Futures.immediateFuture(LibraryResult.ofItem(recoveredItem, null))
        }

        throwHost.loadLibraryRoot()
        idleMain()

        assertEquals(2, throwParams.size)
        assertNotNull(throwParams[0])
        assertNull(throwParams[1])
        assertEquals("recovered-root", throwHost.state.value.rootId)

        // Both hinted and null fail -> surfaces terminal error.
        val failHost = CarMediaBrowserHost(app)
        failHost.libraryRootFetcher = {
            Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_UNKNOWN))
        }
        failHost.loadLibraryRoot()
        idleMain()
        assertFalse(failHost.state.value.loading)
        assertEquals("Library unavailable", failHost.state.value.errorMessage)
    }
}
