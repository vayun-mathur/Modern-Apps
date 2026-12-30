package com.vayunmathur.communicate.service

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import com.vayunmathur.communicate.data.signal.transport.SignalCdsi
import com.vayunmathur.communicate.data.signal.transport.SignalPayload
import com.vayunmathur.communicate.service.SignalCryptoProtocol.NET_DESCRIPTOR
import com.vayunmathur.communicate.service.SignalCryptoProtocol.NET_STATUS_ERROR
import com.vayunmathur.communicate.service.SignalCryptoProtocol.NET_STATUS_INVALID_TOKEN
import com.vayunmathur.communicate.service.SignalCryptoProtocol.NET_STATUS_OK
import com.vayunmathur.communicate.service.SignalCryptoProtocol.NET_TX_CDSI_LOOKUP
import com.vayunmathur.communicate.service.SignalCryptoProtocol.NET_TX_PING
import com.vayunmathur.communicate.service.SignalCryptoProtocol.readOptionalBytes
import com.vayunmathur.communicate.service.SignalCryptoProtocol.readStringList
import com.vayunmathur.communicate.service.SignalCryptoProtocol.writeOptionalBytes
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.seccomp.SeccompSandbox
import java.util.Optional
import java.util.concurrent.ExecutionException
import org.signal.libsignal.net.CdsiInvalidTokenException
import org.signal.libsignal.net.CdsiLookupRequest
import org.signal.libsignal.net.Network
import org.signal.libsignal.protocol.ServiceId
import org.signal.libsignal.zkgroup.profiles.ProfileKey

/**
 * Dedicated network worker process (`android:process=":signal_net"`) hosting `libsignal`'s native
 * [Network.cdsiLookup] (which opens network sockets and therefore cannot run in
 * `isolatedProcess="true"`).
 */
class SignalNetProcessService : Service() {

    private val binder = SignalNetBinder()

    override fun onCreate() {
        super.onCreate()
        val status = SeccompSandbox.installForApp(applicationContext)
        Log.status(TAG, "signal_net worker ready: seccomp=$status")
    }

    override fun onBind(intent: Intent?): IBinder = binder

    /** Test factory and direct CDSI execution helper for host JVM / Robolectric tests. */
    companion object {
        private const val TAG = "SignalNetProcessService"

        @Volatile private var network: Network? = null

        private fun network(): Network = network ?: synchronized(this) {
            network ?: Network(Network.Environment.PRODUCTION, SignalPayload.userAgent()).also { network = it }
        }

        internal fun executeCdsiLookup(
            username: String,
            password: String,
            previousE164s: Set<String>,
            newE164s: Set<String>,
            token: ByteArray?,
        ): SignalCdsi.LookupResult {
            var issuedToken: ByteArray? = null
            val request = CdsiLookupRequest(
                previousE164s,
                newE164s,
                emptyMap<ServiceId, ProfileKey>(),
                Optional.ofNullable(token),
            )
            val response = network()
                .cdsiLookup(username, password, request) { issued -> issuedToken = issued }
                .get()
            val discovered = response.entries().map { (e164, entry) ->
                SignalCdsi.Discovered(
                    e164 = e164,
                    aci = entry.aci?.toServiceIdString(),
                    pni = entry.pni?.toServiceIdString(),
                )
            }
            Log.status(TAG, "CDSI returned ${discovered.size} entries (permits used ${response.debugPermitsUsed})")
            return SignalCdsi.LookupResult(discovered, issuedToken ?: token)
        }

        internal fun createBinderForTest(): IBinder = SignalNetBinder()
    }
}

private class SignalNetBinder : Binder() {
    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code != NET_TX_PING && code != NET_TX_CDSI_LOOKUP) {
            return super.onTransact(code, data, reply, flags)
        }
        val out = reply ?: return true
        data.enforceInterface(NET_DESCRIPTOR)
        try {
            when (code) {
                NET_TX_PING -> {
                    out.writeInt(NET_STATUS_OK)
                    out.writeString("signal_net_ok")
                }
                NET_TX_CDSI_LOOKUP -> handleCdsiLookup(data, out)
            }
        } catch (expected: Throwable) {
            val cause = if (expected is ExecutionException) expected.cause ?: expected else expected
            if (cause is CdsiInvalidTokenException) {
                out.writeInt(NET_STATUS_INVALID_TOKEN)
                out.writeString(cause.message.orEmpty())
            } else {
                out.writeInt(NET_STATUS_ERROR)
                out.writeString(cause.message ?: cause::class.java.simpleName)
            }
        }
        return true
    }

    private fun handleCdsiLookup(data: Parcel, out: Parcel) {
        val username = data.readString().orEmpty()
        val password = data.readString().orEmpty()
        val previous = data.readStringList().toSet()
        val fresh = data.readStringList().toSet()
        val token = data.readOptionalBytes()
        val result = SignalNetProcessService.executeCdsiLookup(username, password, previous, fresh, token)
        out.writeInt(NET_STATUS_OK)
        out.writeInt(result.discovered.size)
        result.discovered.forEach { entry ->
            out.writeString(entry.e164)
            out.writeString(entry.aci)
            out.writeString(entry.pni)
        }
        out.writeOptionalBytes(result.token)
    }
}
