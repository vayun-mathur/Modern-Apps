package com.vayunmathur.auto.platform

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class MaosCarHostBridgeClientTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @After
    fun tearDown() {
        MaosCarHostBridgeClient.resetForTest(app)
    }

    private fun registerBridgeCandidate(
        pkg: String,
        cls: String,
        isSystem: Boolean,
    ): ComponentName {
        val component = ComponentName(pkg, cls)
        val appInfo =
            ApplicationInfo().apply {
                packageName = pkg
                flags = if (isSystem) ApplicationInfo.FLAG_SYSTEM else 0
            }
        val svcInfo =
            ServiceInfo().apply {
                packageName = pkg
                name = cls
                applicationInfo = appInfo
            }
        val resolveInfo =
            ResolveInfo().apply {
                serviceInfo = svcInfo
            }
        Shadows.shadowOf(app.packageManager).addResolveInfoForIntent(
            Intent(MaosCarHostBridgeClient.ACTION_CAR_HOST_BRIDGE),
            resolveInfo,
        )
        return component
    }

    /**
     * In-process fake implementing the exact `ICarHostBridge.aidl` wire
     * contract (`FIRST_CALL_TRANSACTION + 0..4` and parcel layout).
     */
    private class FakeCarHostBridgeBinder(
        private val hostPackage: String = "android",
    ) : Binder() {
        val returnedCarBinder = Binder()
        val returnedMediaBinder = Binder()
        var lastCarTarget: ComponentName? = null
        var lastCarIntent: Intent? = null
        var lastCarDeathToken: IBinder? = null
        val unboundCarProxies = mutableListOf<IBinder?>()
        var lastMediaTarget: ComponentName? = null
        var lastMediaDeathToken: IBinder? = null
        val unboundMediaProxies = mutableListOf<IBinder?>()
        var hostPackageCalls = 0

        override fun onTransact(
            code: Int,
            data: Parcel,
            reply: Parcel?,
            flags: Int,
        ): Boolean {
            when (code) {
                CarHostBridgeProxy.TRANSACTION_BIND_CAR_APP -> {
                    data.enforceInterface(MaosCarHostBridgeClient.INTERFACE_DESCRIPTOR)
                    lastCarTarget =
                        if (data.readInt() != 0) ComponentName.CREATOR.createFromParcel(data) else null
                    lastCarIntent =
                        if (data.readInt() != 0) Intent.CREATOR.createFromParcel(data) else null
                    lastCarDeathToken = data.readStrongBinder()
                    reply?.writeNoException()
                    reply?.writeStrongBinder(returnedCarBinder)
                    return true
                }
                CarHostBridgeProxy.TRANSACTION_UNBIND_CAR_APP -> {
                    data.enforceInterface(MaosCarHostBridgeClient.INTERFACE_DESCRIPTOR)
                    unboundCarProxies += data.readStrongBinder()
                    reply?.writeNoException()
                    return true
                }
                CarHostBridgeProxy.TRANSACTION_BIND_MEDIA_BROWSER -> {
                    data.enforceInterface(MaosCarHostBridgeClient.INTERFACE_DESCRIPTOR)
                    lastMediaTarget =
                        if (data.readInt() != 0) ComponentName.CREATOR.createFromParcel(data) else null
                    lastMediaDeathToken = data.readStrongBinder()
                    reply?.writeNoException()
                    reply?.writeStrongBinder(returnedMediaBinder)
                    return true
                }
                CarHostBridgeProxy.TRANSACTION_UNBIND_MEDIA_BROWSER -> {
                    data.enforceInterface(MaosCarHostBridgeClient.INTERFACE_DESCRIPTOR)
                    unboundMediaProxies += data.readStrongBinder()
                    reply?.writeNoException()
                    return true
                }
                CarHostBridgeProxy.TRANSACTION_GET_HOST_PACKAGE_NAME -> {
                    data.enforceInterface(MaosCarHostBridgeClient.INTERFACE_DESCRIPTOR)
                    hostPackageCalls++
                    reply?.writeNoException()
                    reply?.writeString(hostPackage)
                    return true
                }
                else -> return super.onTransact(code, data, reply, flags)
            }
        }
    }

    @Test
    fun `bridge is absent on stock Android and bind calls return null immediately`() {
        assertFalse(MaosCarHostBridgeClient.isAvailable(app))
        assertNull(MaosCarHostBridgeClient.resolveTrustedBridge(app))
        val target = ComponentName("com.waze", "com.waze.car.CarService")
        assertNull(MaosCarHostBridgeClient.bindCarApp(app, target, Intent("androidx.car.app.CarAppService")))
        assertNull(MaosCarHostBridgeClient.bindMediaBrowser(app, target))
    }

    @Test
    fun `non-system app claiming bridge action is rejected`() {
        registerBridgeCandidate("com.evil.spoof", "com.evil.spoof.FakeBridge", isSystem = false)
        assertFalse(MaosCarHostBridgeClient.isAvailable(app))
        assertNull(MaosCarHostBridgeClient.resolveTrustedBridge(app))
        val target = ComponentName("com.waze", "com.waze.car.CarService")
        assertNull(MaosCarHostBridgeClient.bindCarApp(app, target, Intent("androidx.car.app.CarAppService")))
    }

    @Test
    fun `system app claiming bridge action is accepted over non-system candidate`() {
        registerBridgeCandidate("com.evil.spoof", "com.evil.spoof.FakeBridge", isSystem = false)
        val trusted =
            registerBridgeCandidate(
                "com.vayunmathur.maos.carhostbridge",
                "com.vayunmathur.maos.carhostbridge.MaosCarHostBridgeService",
                isSystem = true,
            )
        assertTrue(MaosCarHostBridgeClient.isAvailable(app))
        assertEquals(trusted, MaosCarHostBridgeClient.resolveTrustedBridge(app))
    }

    @Test
    fun `AIDL proxy round-trips all five transactions with exact wire contract`() {
        val fake = FakeCarHostBridgeBinder(hostPackage = "android")
        val proxy = CarHostBridgeProxy(fake)
        val deathToken = Binder()
        val carTarget = ComponentName("com.waze", "com.waze.android.WazeCarAppService")
        val carIntent =
            Intent("androidx.car.app.CarAppService").apply {
                component = carTarget
                addCategory("androidx.car.app.category.NAVIGATION")
            }

        val boundCar = proxy.bindCarApp(carTarget, carIntent, deathToken)
        assertSame(fake.returnedCarBinder, boundCar)
        assertEquals(carTarget, fake.lastCarTarget)
        assertEquals("androidx.car.app.CarAppService", fake.lastCarIntent?.action)
        assertEquals(carTarget, fake.lastCarIntent?.component)
        assertTrue(fake.lastCarIntent?.hasCategory("androidx.car.app.category.NAVIGATION") == true)
        assertSame(deathToken, fake.lastCarDeathToken)

        proxy.unbindCarApp(boundCar!!)
        assertEquals(listOf<IBinder?>(boundCar), fake.unboundCarProxies)

        val mediaTarget = ComponentName("com.spotify.music", "com.spotify.music.MediaBrowserService")
        val boundMedia = proxy.bindMediaBrowser(mediaTarget, deathToken)
        assertSame(fake.returnedMediaBinder, boundMedia)
        assertEquals(mediaTarget, fake.lastMediaTarget)
        assertSame(deathToken, fake.lastMediaDeathToken)

        proxy.unbindMediaBrowser(boundMedia!!)
        assertEquals(listOf<IBinder?>(boundMedia), fake.unboundMediaProxies)

        assertEquals("android", proxy.getHostPackageName())
        assertEquals(1, fake.hostPackageCalls)
    }

    @Test
    fun `client binds trusted system bridge and releases car and media bindings idempotently`() {
        val bridgeComponent =
            registerBridgeCandidate(
                "com.vayunmathur.maos.carhostbridge",
                "com.vayunmathur.maos.carhostbridge.MaosCarHostBridgeService",
                isSystem = true,
            )
        val fake = FakeCarHostBridgeBinder(hostPackage = "android")
        Shadows.shadowOf(app).setComponentNameAndServiceForBindService(bridgeComponent, fake)

        val target = ComponentName("com.waze", "com.waze.car.WazeCarAppService")
        val bindIntent = Intent("androidx.car.app.CarAppService").setComponent(target)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val carBindingFuture =
                pool.submit(
                    Callable {
                        MaosCarHostBridgeClient.bindCarApp(app, target, bindIntent)
                    },
                )
            // Robolectric delivers ServiceConnection.onServiceConnected on the main looper.
            repeat(20) {
                Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                if (carBindingFuture.isDone) return@repeat
                Thread.sleep(10)
            }
            val carBinding = assertNotNull(carBindingFuture.get(5, TimeUnit.SECONDS))
            assertSame(fake.returnedCarBinder, carBinding.binder)
            assertEquals("android", carBinding.hostPackageName)
            assertEquals(target, fake.lastCarTarget)

            // Idempotent release: unbindCarApp is dispatched once even if release() is called twice.
            carBinding.release()
            carBinding.release()
            assertEquals(1, fake.unboundCarProxies.size)
            assertSame(fake.returnedCarBinder, fake.unboundCarProxies.single())

            // Reuses the live bridge connection for bindMediaBrowser.
            val mediaTarget = ComponentName("com.spotify.music", "com.spotify.music.BrowserSvc")
            val mediaBinding = assertNotNull(MaosCarHostBridgeClient.bindMediaBrowser(app, mediaTarget))
            assertSame(fake.returnedMediaBinder, mediaBinding.binder)
            assertEquals("android", mediaBinding.hostPackageName)
            mediaBinding.release()
            mediaBinding.release()
            assertEquals(1, fake.unboundMediaProxies.size)
            assertSame(fake.returnedMediaBinder, fake.unboundMediaProxies.single())
        } finally {
            pool.shutdownNow()
        }
    }
}
