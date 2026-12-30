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
import com.vayunmathur.communicate.service.SignalCryptoProtocol.CRYPTO_DESCRIPTOR
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STATUS_ILLEGAL_ARGUMENT
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STATUS_INVALID_KEY_ID
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STATUS_NO_SESSION
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STATUS_OK
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STATUS_REUSED_BASE_KEY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STATUS_UNTRUSTED_IDENTITY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_COMPUTE_SAFETY_NUMBER
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_EC_RAW_PUBLIC_KEY_BYTES
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_EC_SIGN
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_EC_VERIFY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_GENERATE_EC_KEY_PAIR
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_GENERATE_IDENTITY_KEY_PAIR
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_GENERATE_KYBER1024_KEY_PAIR
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_VERIFY_ALTERNATE_IDENTITY
import com.vayunmathur.library.log.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.signal.libsignal.protocol.InvalidKeyIdException
import org.signal.libsignal.protocol.NoSessionException
import org.signal.libsignal.protocol.ReusedBaseKeyException
import org.signal.libsignal.protocol.UntrustedIdentityException

/**
 * Main-process IPC client for [SignalCryptoIsolatedService].
 *
 * All Binder transactions are serialized under [callLock] so at most one transaction executes in
 * the isolated worker at a time (preventing `libbinder` from needing `clone()` to spawn extra
 * worker threads under `IsolatedWorker` seccomp). On real Android ART this client fails closed and
 * never loads `libsignal_jni.so` in the main process.
 */
@SuppressLint("StaticFieldLeak")
object SignalCryptoClient {
    private const val TAG = "SignalCryptoClient"
    private const val BIND_TIMEOUT_MS = 10_000L

    private val callLock = Any()
    private val bindLock = Any()
    private val bindAttempts = AtomicInteger(0)

    @Volatile private var appContext: Context? = null
    @Volatile private var remoteBinder: IBinder? = null
    private var activeConnection: ServiceConnection? = null

    /**
     * Test seam: when set on host JVM / Robolectric, routes every call through full Binder
     * `Parcel` + `transact()` + [StoreCallbackBinder] round-trip.
     */
    @Volatile
    internal var binderOverrideForTest: IBinder? = null

    /** True while an active Binder connection to [SignalCryptoIsolatedService] is alive. */
    val isBound: Boolean
        get() = remoteBinder?.isBinderAlive == true

    /** Number of `bindService` attempts initiated for [SignalCryptoIsolatedService]. */
    fun bindAttemptCount(): Int = bindAttempts.get()

    /** Stores application context only; binding is strictly lazy on the first crypto transaction. */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    internal fun shouldUseBinder(): Boolean =
        SignalCryptoProtocol.isAndroidArtRuntime || binderOverrideForTest != null

    internal fun <T> invokeBinder(code: Int, write: (Parcel) -> Unit, read: (Parcel) -> T): T =
        synchronized(callLock) {
            val override = binderOverrideForTest
            if (override != null && !SignalCryptoProtocol.isAndroidArtRuntime) {
                return@synchronized transactOnce(override, code, write, read)
            }
            val first = ensureBound()
            try {
                transactOnce(first, code, write, read)
            } catch (dead: DeadObjectException) {
                Log.status(TAG, "isolated crypto worker died; rebinding once", dead)
                resetConnection()
                transactOnce(ensureBound(), code, write, read)
            } catch (remote: RemoteException) {
                Log.status(TAG, "isolated crypto IPC failed; rebinding once", remote)
                resetConnection()
                transactOnce(ensureBound(), code, write, read)
            }
        }

    private fun <T> transactOnce(binder: IBinder, code: Int, write: (Parcel) -> Unit, read: (Parcel) -> T): T {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(CRYPTO_DESCRIPTOR)
            write(data)
            if (!binder.transact(code, data, reply, 0)) {
                throw RemoteException("isolated crypto transact $code returned false")
            }
            val status = reply.readInt()
            if (status == STATUS_OK) return read(reply)
            throwStatusError(status, reply.readString().orEmpty())
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun throwStatusError(status: Int, detail: String): Nothing {
        val exception: Throwable = when (status) {
            STATUS_UNTRUSTED_IDENTITY -> UntrustedIdentityException(detail)
            STATUS_INVALID_KEY_ID -> InvalidKeyIdException(detail)
            STATUS_NO_SESSION -> NoSessionException(detail)
            STATUS_REUSED_BASE_KEY -> ReusedBaseKeyException(detail)
            STATUS_ILLEGAL_ARGUMENT -> IllegalArgumentException(detail)
            else -> IllegalStateException(detail.ifEmpty { "isolated crypto error $status" })
        }
        throw exception
    }

    private fun ensureBound(): IBinder {
        remoteBinder?.takeIf { it.isBinderAlive }?.let { return it }
        val ctx = checkNotNull(appContext) { "SignalCryptoClient.init(context) must be called before crypto ops" }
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
            Intent(ctx, SignalCryptoIsolatedService::class.java),
            conn,
            Context.BIND_AUTO_CREATE,
        )
        check(bound) { "Failed to bind SignalCryptoIsolatedService (fail-closed; no in-process fallback)" }
        synchronized(bindLock) { activeConnection = conn }
        val ok = latch.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        val result = connected ?: remoteBinder
        if (!ok || result == null) {
            resetConnection()
            error("Timed out binding SignalCryptoIsolatedService (fail-closed; no in-process fallback)")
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

    // -- Key / signature / safety-number operations --

    fun generateIdentityKeyPair(): KeyPairBytes =
        if (!shouldUseBinder()) SignalCryptoEngine.generateIdentityKeyPair()
        else invokeBinder(TX_GENERATE_IDENTITY_KEY_PAIR, {}) {
            KeyPairBytes(it.createByteArray() ?: ByteArray(0), it.createByteArray() ?: ByteArray(0))
        }

    fun generateEcKeyPair(): KeyPairBytes =
        if (!shouldUseBinder()) SignalCryptoEngine.generateEcKeyPair()
        else invokeBinder(TX_GENERATE_EC_KEY_PAIR, {}) {
            KeyPairBytes(it.createByteArray() ?: ByteArray(0), it.createByteArray() ?: ByteArray(0))
        }

    fun ecSign(priv32: ByteArray, message: ByteArray): ByteArray =
        if (!shouldUseBinder()) SignalCryptoEngine.ecSign(priv32, message)
        else invokeBinder(TX_EC_SIGN, { it.writeByteArray(priv32); it.writeByteArray(message) }) {
            it.createByteArray() ?: ByteArray(0)
        }

    fun ecVerify(pubBytes: ByteArray, isRaw32: Boolean, message: ByteArray, sig64: ByteArray): Boolean =
        if (!shouldUseBinder()) SignalCryptoEngine.ecVerify(pubBytes, isRaw32, message, sig64)
        else invokeBinder(
            TX_EC_VERIFY,
            {
                it.writeByteArray(pubBytes)
                it.writeInt(if (isRaw32) 1 else 0)
                it.writeByteArray(message)
                it.writeByteArray(sig64)
            },
        ) { it.readInt() != 0 }

    fun ecRawPublicKeyBytes(serialized: ByteArray): ByteArray =
        if (!shouldUseBinder()) SignalCryptoEngine.ecRawPublicKeyBytes(serialized)
        else invokeBinder(TX_EC_RAW_PUBLIC_KEY_BYTES, { it.writeByteArray(serialized) }) {
            it.createByteArray() ?: ByteArray(0)
        }

    fun verifyAlternateIdentity(pniIdBytes: ByteArray, aciIdBytes: ByteArray, sig: ByteArray): Boolean =
        if (!shouldUseBinder()) SignalCryptoEngine.verifyAlternateIdentity(pniIdBytes, aciIdBytes, sig)
        else invokeBinder(
            TX_VERIFY_ALTERNATE_IDENTITY,
            { it.writeByteArray(pniIdBytes); it.writeByteArray(aciIdBytes); it.writeByteArray(sig) },
        ) { it.readInt() != 0 }

    fun generateKyber1024KeyPair(): KeyPairBytes =
        if (!shouldUseBinder()) SignalCryptoEngine.generateKyber1024KeyPair()
        else invokeBinder(TX_GENERATE_KYBER1024_KEY_PAIR, {}) {
            KeyPairBytes(it.createByteArray() ?: ByteArray(0), it.createByteArray() ?: ByteArray(0))
        }

    fun computeSafetyNumber(
        localAci: String,
        localIdKey: ByteArray,
        remoteAci: String,
        remoteIdKey: ByteArray,
    ): String? =
        if (!shouldUseBinder()) SignalCryptoEngine.computeSafetyNumber(localAci, localIdKey, remoteAci, remoteIdKey)
        else invokeBinder(
            TX_COMPUTE_SAFETY_NUMBER,
            {
                it.writeString(localAci)
                it.writeByteArray(localIdKey)
                it.writeString(remoteAci)
                it.writeByteArray(remoteIdKey)
            },
        ) { it.readString() }
}
