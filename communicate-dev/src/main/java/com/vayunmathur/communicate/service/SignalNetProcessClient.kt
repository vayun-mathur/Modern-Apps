package com.vayunmathur.communicate.service

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.DeadObjectException
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import com.vayunmathur.communicate.data.signal.transport.SignalCdsi
import com.vayunmathur.communicate.service.SignalCryptoProtocol.NET_DESCRIPTOR
import com.vayunmathur.communicate.service.SignalCryptoProtocol.NET_STATUS_INVALID_TOKEN
import com.vayunmathur.communicate.service.SignalCryptoProtocol.NET_STATUS_OK
import com.vayunmathur.communicate.service.SignalCryptoProtocol.NET_TX_CDSI_LOOKUP
import com.vayunmathur.communicate.service.SignalCryptoProtocol.NET_TX_PING
import com.vayunmathur.communicate.service.SignalCryptoProtocol.readOptionalBytes
import com.vayunmathur.communicate.service.SignalCryptoProtocol.writeOptionalBytes
import com.vayunmathur.communicate.service.SignalCryptoProtocol.writeStringList
import com.vayunmathur.library.log.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.signal.libsignal.net.CdsiInvalidTokenException

/**
 * Main-process IPC client for [SignalNetProcessService] (`:signal_net`).
 *
 * Binds to `:signal_net` on real Android ART and fails closed (never loads `libsignal`'s native
 * `Network` in the main app process). On host JVM / Robolectric runs directly unless
 * [binderOverrideForTest] is set.
 */
@SuppressLint("StaticFieldLeak")
object SignalNetProcessClient {
    private const val TAG = "SignalNetProcessClient"
    private const val BIND_TIMEOUT_MS = 10_000L

    private val callLock = Any()
    private val bindLock = Any()
    private val bindAttempts = AtomicInteger(0)

    @Volatile private var appContext: Context? = null
    @Volatile private var remoteBinder: IBinder? = null
    private var activeConnection: ServiceConnection? = null

    /** Test seam for exercising the full Binder Parcel round-trip in Robolectric tests. */
    @Volatile
    internal var binderOverrideForTest: IBinder? = null

    /** True while an active Binder connection to [SignalNetProcessService] is alive. */
    val isBound: Boolean
        get() = remoteBinder?.isBinderAlive == true

    /** Number of `bindService` attempts initiated for [SignalNetProcessService]. */
    fun bindAttemptCount(): Int = bindAttempts.get()

    /** Stores application context only; binding is strictly lazy on the first CDSI transaction. */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun shouldUseBinder(): Boolean =
        SignalCryptoProtocol.isAndroidArtRuntime || binderOverrideForTest != null

    internal fun ping(): String =
        if (!shouldUseBinder()) {
            "signal_net_ok"
        } else {
            invokeBinder(NET_TX_PING, {}) { it.readString().orEmpty() }
        }

    fun cdsiLookup(
        username: String,
        password: String,
        previousE164s: Set<String>,
        newE164s: Set<String>,
        token: ByteArray?,
    ): SignalCdsi.LookupResult {
        if (!shouldUseBinder()) {
            return SignalNetProcessService.executeCdsiLookup(username, password, previousE164s, newE164s, token)
        }
        return invokeBinder(
            NET_TX_CDSI_LOOKUP,
            {
                it.writeString(username)
                it.writeString(password)
                it.writeStringList(previousE164s)
                it.writeStringList(newE164s)
                it.writeOptionalBytes(token)
            },
        ) { reply ->
            val count = reply.readInt()
            val discovered = List(count) {
                SignalCdsi.Discovered(
                    e164 = reply.readString().orEmpty(),
                    aci = reply.readString(),
                    pni = reply.readString(),
                )
            }
            val outToken = reply.readOptionalBytes()
            SignalCdsi.LookupResult(discovered, outToken)
        }
    }

    private fun <T> invokeBinder(code: Int, write: (Parcel) -> Unit, read: (Parcel) -> T): T =
        synchronized(callLock) {
            val override = binderOverrideForTest
            if (override != null && !SignalCryptoProtocol.isAndroidArtRuntime) {
                return@synchronized transactOnce(override, code, write, read)
            }
            val first = ensureBound()
            try {
                transactOnce(first, code, write, read)
            } catch (dead: DeadObjectException) {
                Log.status(TAG, "signal_net worker died; rebinding once", dead)
                resetConnection()
                transactOnce(ensureBound(), code, write, read)
            } catch (remote: RemoteException) {
                Log.status(TAG, "signal_net IPC failed; rebinding once", remote)
                resetConnection()
                transactOnce(ensureBound(), code, write, read)
            }
        }

    private fun <T> transactOnce(binder: IBinder, code: Int, write: (Parcel) -> Unit, read: (Parcel) -> T): T {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(NET_DESCRIPTOR)
            write(data)
            if (!binder.transact(code, data, reply, 0)) {
                throw RemoteException("signal_net transact $code returned false")
            }
            val status = reply.readInt()
            if (status == NET_STATUS_OK) return read(reply)
            throwStatusError(status, reply.readString().orEmpty())
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun throwStatusError(status: Int, detail: String): Nothing {
        val exception: Throwable = when (status) {
            NET_STATUS_INVALID_TOKEN -> CdsiInvalidTokenException(detail)
            else -> IllegalStateException(detail.ifEmpty { "signal_net error $status" })
        }
        throw exception
    }

    private fun ensureBound(): IBinder {
        remoteBinder?.takeIf { it.isBinderAlive }?.let { return it }
        val ctx = checkNotNull(appContext) { "SignalNetProcessClient.init(context) must be called before CDSI ops" }
        val latch = CountDownLatch(1)
        var connected: IBinder? = null
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                connected = service
                synchronized(bindLock) { remoteBinder = service }
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                synchronized(bindLock) { remoteBinder = null }
            }

            override fun onBindingDied(name: ComponentName?) {
                resetConnection()
            }
        }
        bindAttempts.incrementAndGet()
        val bound = ctx.bindService(
            Intent(ctx, SignalNetProcessService::class.java),
            conn,
            Context.BIND_AUTO_CREATE,
        )
        check(bound) { "Failed to bind SignalNetProcessService (fail-closed; no in-process fallback)" }
        synchronized(bindLock) { activeConnection = conn }
        val ok = latch.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        val result = connected ?: remoteBinder
        if (!ok || result == null) {
            resetConnection()
            error("Timed out binding SignalNetProcessService (fail-closed; no in-process fallback)")
        }
        return result
    }

    private fun resetConnection() {
        val ctx = appContext
        val conn = synchronized(bindLock) {
            remoteBinder = null
            activeConnection.also { activeConnection = null }
        }
        if (ctx != null && conn != null) {
            runCatching { ctx.unbindService(conn) }
        }
    }
}
