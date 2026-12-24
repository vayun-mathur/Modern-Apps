package com.vayunmathur.auto.platform

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Parcelable
import com.vayunmathur.library.log.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One live binding established through MAOS's UID-1000 `MaosCarHostBridge`.
 *
 * [binder] is the proxy binder for the target service, [hostPackageName] is the
 * trusted host package reported by the bridge (typically `"android"`), and
 * [release] unbinds the target through the bridge (idempotent).
 */
data class BridgedBinding(
    val binder: IBinder,
    val hostPackageName: String,
    val release: () -> Unit,
)

/**
 * Abstraction for binding third-party car services through MAOS's UID-1000
 * `MaosCarHostBridge`. Defaults to [MaosCarHostBridgeClient].
 */
interface CarHostBridge {
    /** Returns true when a trusted system-installed `MaosCarHostBridge` resolves. */
    fun isAvailable(context: Context): Boolean

    /** Binds a `CarAppService` via the bridge, or null when unavailable or rejected. */
    fun bindCarApp(
        context: Context,
        target: ComponentName,
        bindIntent: Intent,
    ): BridgedBinding?

    /** Binds a `MediaBrowserService` via the bridge, or null when unavailable or rejected. */
    fun bindMediaBrowser(
        context: Context,
        target: ComponentName,
    ): BridgedBinding?
}

/**
 * Client for MAOS's privileged UID-1000 `MaosCarHostBridge` service.
 *
 * Speaks the exact `com.vayunmathur.maos.carhostbridge.ICarHostBridge` AIDL
 * wire format directly over [IBinder.transact] (`FIRST_CALL_TRANSACTION + 0..4`).
 * Fail-closed security: only binds a service resolving
 * [ACTION_CAR_HOST_BRIDGE] whose [ApplicationInfo.flags] includes
 * [ApplicationInfo.FLAG_SYSTEM]. On stock Android (bridge absent),
 * [isAvailable] returns false and bind calls return null immediately.
 */
object MaosCarHostBridgeClient : CarHostBridge {
    private const val TAG = "MaAuto.HostBridge"
    internal const val ACTION_CAR_HOST_BRIDGE = "com.vayunmathur.maos.CAR_HOST_BRIDGE"
    internal const val INTERFACE_DESCRIPTOR = "com.vayunmathur.maos.carhostbridge.ICarHostBridge"
    internal const val DEFAULT_HOST_PACKAGE = "android"
    private const val CONNECT_TIMEOUT_MS = 3_000L

    private val lock = Any()
    private val deathToken = Binder()

    @Volatile private var bridgeBinder: IBinder? = null

    @Volatile private var bridgeConnection: ServiceConnection? = null

    @Volatile private var pendingLatch: CountDownLatch? = null

    override fun isAvailable(context: Context): Boolean = resolveTrustedBridge(context) != null

    override fun bindCarApp(
        context: Context,
        target: ComponentName,
        bindIntent: Intent,
    ): BridgedBinding? {
        val proxy = ensureConnected(context) ?: return null
        val targetBinder =
            runCatching { proxy.bindCarApp(target, bindIntent, deathToken) }
                .onFailure { invalidateOnFailure("bindCarApp($target)", it) }
                .getOrNull() ?: return null
        val hostPackage = resolveHostPackage(proxy)
        val released = AtomicBoolean(false)
        return BridgedBinding(
            binder = targetBinder,
            hostPackageName = hostPackage,
            release = {
                if (released.compareAndSet(false, true)) {
                    runCatching { proxy.unbindCarApp(targetBinder) }
                        .onFailure { Log.status(TAG, "unbindCarApp failed for $target", it) }
                }
            },
        )
    }

    override fun bindMediaBrowser(
        context: Context,
        target: ComponentName,
    ): BridgedBinding? {
        val proxy = ensureConnected(context) ?: return null
        val targetBinder =
            runCatching { proxy.bindMediaBrowser(target, deathToken) }
                .onFailure { invalidateOnFailure("bindMediaBrowser($target)", it) }
                .getOrNull() ?: return null
        val hostPackage = resolveHostPackage(proxy)
        val released = AtomicBoolean(false)
        return BridgedBinding(
            binder = targetBinder,
            hostPackageName = hostPackage,
            release = {
                if (released.compareAndSet(false, true)) {
                    runCatching { proxy.unbindMediaBrowser(targetBinder) }
                        .onFailure { Log.status(TAG, "unbindMediaBrowser failed for $target", it) }
                }
            },
        )
    }

    /**
     * Resolves the MAOS bridge service, rejecting any candidate that does not
     * carry [ApplicationInfo.FLAG_SYSTEM].
     */
    internal fun resolveTrustedBridge(context: Context): ComponentName? {
        val candidates =
            runCatching {
                context.packageManager.queryIntentServices(Intent(ACTION_CAR_HOST_BRIDGE), 0)
            }.getOrDefault(emptyList())
        val serviceInfo =
            candidates
                .mapNotNull { it.serviceInfo }
                .firstOrNull { info ->
                    val flags = info.applicationInfo?.flags ?: 0
                    (flags and ApplicationInfo.FLAG_SYSTEM) != 0
                } ?: return null
        return ComponentName(serviceInfo.packageName, serviceInfo.name)
    }

    /** Drops any cached bridge connection; intended for unit-test isolation. */
    internal fun resetForTest(context: Context? = null) {
        val conn: ServiceConnection?
        synchronized(lock) {
            bridgeBinder = null
            conn = bridgeConnection
            bridgeConnection = null
            pendingLatch?.countDown()
            pendingLatch = null
        }
        if (conn != null && context != null) {
            runCatching { context.applicationContext.unbindService(conn) }
        }
    }

    private fun resolveHostPackage(proxy: CarHostBridgeProxy): String =
        runCatching { proxy.getHostPackageName() }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_HOST_PACKAGE

    private fun invalidateOnFailure(
        op: String,
        err: Throwable,
    ) {
        Log.status(TAG, "$op failed", err)
        synchronized(lock) {
            if (bridgeBinder?.isBinderAlive != true) {
                bridgeBinder = null
            }
        }
    }

    private fun ensureConnected(context: Context): CarHostBridgeProxy? {
        bridgeBinder?.takeIf { it.isBinderAlive }?.let { return CarHostBridgeProxy(it) }
        val trustedComponent = resolveTrustedBridge(context) ?: return null
        val appContext = context.applicationContext
        val latch = startOrJoinConnect(appContext, trustedComponent) ?: return null
        runCatching { latch.await(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        return bridgeBinder?.takeIf { it.isBinderAlive }?.let { CarHostBridgeProxy(it) }
    }

    private fun startOrJoinConnect(
        appContext: Context,
        component: ComponentName,
    ): CountDownLatch? {
        synchronized(lock) {
            if (bridgeBinder?.isBinderAlive == true) {
                return CountDownLatch(0)
            }
            pendingLatch?.let { return it }
            val latch = CountDownLatch(1)
            val conn = createConnection(appContext, latch)
            pendingLatch = latch
            bridgeConnection = conn
            val intent = Intent(ACTION_CAR_HOST_BRIDGE).setComponent(component)
            val ok =
                runCatching { appContext.bindService(intent, conn, Context.BIND_AUTO_CREATE) }
                    .getOrDefault(false)
            if (!ok) {
                if (bridgeConnection === conn) bridgeConnection = null
                if (pendingLatch === latch) pendingLatch = null
                latch.countDown()
                return null
            }
            return latch
        }
    }

    private fun createConnection(
        appContext: Context,
        initialLatch: CountDownLatch,
    ): ServiceConnection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName?,
                service: IBinder?,
            ) {
                synchronized(lock) {
                    if (bridgeConnection !== this) return
                    bridgeBinder = service
                    if (pendingLatch === initialLatch) pendingLatch = null
                    initialLatch.countDown()
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                synchronized(lock) {
                    if (bridgeConnection !== this) return
                    bridgeBinder = null
                    if (pendingLatch === initialLatch) pendingLatch = null
                    initialLatch.countDown()
                }
            }

            override fun onBindingDied(name: ComponentName?) {
                clearDeadConnection(appContext, this, initialLatch)
            }

            override fun onNullBinding(name: ComponentName?) {
                clearDeadConnection(appContext, this, initialLatch)
            }
        }

    private fun clearDeadConnection(
        appContext: Context,
        conn: ServiceConnection,
        latch: CountDownLatch,
    ) {
        var shouldUnbind = false
        synchronized(lock) {
            if (bridgeConnection === conn) {
                bridgeBinder = null
                bridgeConnection = null
                shouldUnbind = true
            }
            if (pendingLatch === latch) pendingLatch = null
            latch.countDown()
        }
        if (shouldUnbind) {
            runCatching { appContext.unbindService(conn) }
        }
    }
}

/**
 * Pure-Kotlin AIDL proxy matching `com.vayunmathur.maos.carhostbridge.ICarHostBridge`
 * transaction codes (`FIRST_CALL_TRANSACTION + 0..4`) and parcel layout.
 */
internal class CarHostBridgeProxy(
    private val remote: IBinder,
) {
    fun bindCarApp(
        target: ComponentName,
        bindIntent: Intent,
        deathToken: IBinder,
    ): IBinder? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(MaosCarHostBridgeClient.INTERFACE_DESCRIPTOR)
            writeTypedObject(data, target)
            writeTypedObject(data, bindIntent)
            data.writeStrongBinder(deathToken)
            if (!remote.transact(TRANSACTION_BIND_CAR_APP, data, reply, 0)) return null
            reply.readException()
            reply.readStrongBinder()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    fun unbindCarApp(proxy: IBinder) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(MaosCarHostBridgeClient.INTERFACE_DESCRIPTOR)
            data.writeStrongBinder(proxy)
            if (!remote.transact(TRANSACTION_UNBIND_CAR_APP, data, reply, 0)) return
            reply.readException()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    fun bindMediaBrowser(
        target: ComponentName,
        deathToken: IBinder,
    ): IBinder? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(MaosCarHostBridgeClient.INTERFACE_DESCRIPTOR)
            writeTypedObject(data, target)
            data.writeStrongBinder(deathToken)
            if (!remote.transact(TRANSACTION_BIND_MEDIA_BROWSER, data, reply, 0)) return null
            reply.readException()
            reply.readStrongBinder()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    fun unbindMediaBrowser(proxy: IBinder) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(MaosCarHostBridgeClient.INTERFACE_DESCRIPTOR)
            data.writeStrongBinder(proxy)
            if (!remote.transact(TRANSACTION_UNBIND_MEDIA_BROWSER, data, reply, 0)) return
            reply.readException()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    fun getHostPackageName(): String? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(MaosCarHostBridgeClient.INTERFACE_DESCRIPTOR)
            if (!remote.transact(TRANSACTION_GET_HOST_PACKAGE_NAME, data, reply, 0)) return null
            reply.readException()
            reply.readString()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun writeTypedObject(
        parcel: Parcel,
        value: Parcelable?,
    ) {
        if (value != null) {
            parcel.writeInt(1)
            value.writeToParcel(parcel, 0)
        } else {
            parcel.writeInt(0)
        }
    }

    internal companion object {
        internal const val TRANSACTION_BIND_CAR_APP = IBinder.FIRST_CALL_TRANSACTION + 0
        internal const val TRANSACTION_UNBIND_CAR_APP = IBinder.FIRST_CALL_TRANSACTION + 1
        internal const val TRANSACTION_BIND_MEDIA_BROWSER = IBinder.FIRST_CALL_TRANSACTION + 2
        internal const val TRANSACTION_UNBIND_MEDIA_BROWSER = IBinder.FIRST_CALL_TRANSACTION + 3
        internal const val TRANSACTION_GET_HOST_PACKAGE_NAME = IBinder.FIRST_CALL_TRANSACTION + 4
    }
}
