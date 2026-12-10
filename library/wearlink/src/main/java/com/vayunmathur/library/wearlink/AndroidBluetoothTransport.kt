package com.vayunmathur.library.wearlink

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket as BtServerSocket
import android.bluetooth.BluetoothSocket as BtSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/*
 * RFCOMM transport over the platform Bluetooth stack, verified against the
 * local SDK (android-37): `BluetoothManager.adapter`,
 * `adapter.bondedDevices`, `device.createRfcommSocketToServiceRecord(uuid)`,
 * `adapter.listenUsingRfcommWithServiceRecord(name, uuid)`. Secure (bonded,
 * encrypted) sockets only — no insecure RFCOMM.
 *
 * The Wear OS watch is already bonded to the phone by the system companion;
 * third-party apps cannot ride that system link, so this is our own RFCOMM
 * service on top of the same bond. The watch listens on the service record;
 * the phone dials only a bonded device whose SDP record proves it offers
 * the service (see serviceProof). No discovery scan is ever started, which
 * is also why no BLUETOOTH_SCAN/location is ever needed.
 */
/** Runtime-permission entry for hosting activities (API 31+ runtime model). */
object WearLinkPermissions {
    /** True when WearLink may connect/accept; request [WearLinkNode.REQUIRED_PERMISSIONS] otherwise. */
    fun isGranted(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.BLUETOOTH_CONNECT,
        ) == PackageManager.PERMISSION_GRANTED

    /** Call from an Activity's onCreate; no-ops once granted. */
    fun requestIfNeeded(activity: android.app.Activity) {
        if (!isGranted(activity)) {
            activity.requestPermissions(WearLinkNode.REQUIRED_PERMISSIONS, 0x574C)
        }
    }
}

class AndroidBluetoothTransport(context: Context) : WearLinkTransport {
    private val appContext: Context = context.applicationContext ?: context

    private val adapter get() = runCatching {
        (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    }.getOrNull()

    fun hasConnectPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext, Manifest.permission.BLUETOOTH_CONNECT,
        ) == PackageManager.PERMISSION_GRANTED

    override fun isAvailable(): Boolean = adapter?.isEnabled == true

    @SuppressLint("MissingPermission") // guarded by hasConnectPermission() below
    override fun bondedPeers(): List<BondedPeer> {
        if (!hasConnectPermission()) return emptyList()
        val bonded = runCatching { adapter?.bondedDevices }.getOrNull() ?: return emptyList()
        return bonded.mapNotNull { device ->
            runCatching {
                val address = device.address ?: return@runCatching null
                val label = runCatching { device.name }.getOrNull() ?: address
                BondedPeer(address, label)
            }.getOrNull()
        }
    }

    @Suppress("MissingPermission") // checked by caller via hasConnectPermission / node state
    override fun connect(peer: BondedPeer, serviceUuid: UUID): WearLinkSocket {
        val device = adapter?.getRemoteDevice(peer.address)
            ?: throw IllegalStateException("no bluetooth adapter")
        val socket = device.createRfcommSocketToServiceRecord(serviceUuid)
        // Discovery would fight the connect; we never start it, but cancel a
        // system-started one defensively (cheap, documented in the SDK).
        runCatching { adapter?.cancelDiscovery() }
        try {
            socket.connect()
        } catch (t: Throwable) {
            runCatching { socket.close() }
            throw t
        }
        return BtSocketWrapper(socket, peer.label)
    }

    @Suppress("MissingPermission")
    override fun listen(serviceUuid: UUID, serviceName: String): WearLinkServerSocket {
        val server = adapter?.listenUsingRfcommWithServiceRecord(serviceName, serviceUuid)
            ?: throw IllegalStateException("no bluetooth adapter")
        return BtServerWrapper(server)
    }

    /**
     * SDP proof that [peer] offers [serviceUuid]: the cached SDP record
     * first, then a live `fetchUuidsWithSdp` round waited out on the
     * calling (IO) thread. False when permission is missing, the device is
     * unknown, or SDP answers without the service.
     */
    @SuppressLint("MissingPermission") // guarded by hasConnectPermission() below
    override fun serviceProof(peer: BondedPeer, serviceUuid: UUID): ServiceProof {
        if (!hasConnectPermission()) return ServiceProof.UNKNOWN
        val device = runCatching { adapter?.getRemoteDevice(peer.address) }.getOrNull()
            ?: return ServiceProof.UNKNOWN
        if (cachedUuids(device)?.contains(serviceUuid) == true) return ServiceProof.PROVEN
        return fetchUuids(device, serviceUuid)
    }

    @SuppressLint("MissingPermission") // callers guard via serviceProof; runCatching handles refusal
    private fun cachedUuids(device: BluetoothDevice): List<UUID>? =
        runCatching { device.uuids?.map { it.uuid } }.getOrNull()

    @SuppressLint("MissingPermission")
    private fun fetchUuids(device: BluetoothDevice, serviceUuid: UUID): ServiceProof {
        val latch = CountDownLatch(1)
        // UNKNOWN until SDP answers with a non-null UUID list for this device;
        // a timeout or null EXTRA_UUID is UNKNOWN, never ABSENT — a sleeping
        // watch must not read as "not a watch".
        val answered = java.util.concurrent.atomic.AtomicReference(ServiceProof.UNKNOWN)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val safeIntent = intent ?: return
                @Suppress("DEPRECATION")
                val foundDevice = safeIntent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                if (!foundDevice?.address.equals(device.address, ignoreCase = true)) return
                @Suppress("DEPRECATION")
                val rawUuids = safeIntent.getParcelableArrayExtra(BluetoothDevice.EXTRA_UUID)
                val uuids = rawUuids?.mapNotNull { (it as? ParcelUuid)?.uuid }
                answered.set(classifySdpUuids(uuids, serviceUuid))
                latch.countDown()
            }
        }
        return try {
            ContextCompat.registerReceiver(
                appContext, receiver, IntentFilter(BluetoothDevice.ACTION_UUID),
                ContextCompat.RECEIVER_EXPORTED,
            )
            if (!device.fetchUuidsWithSdp()) {
                if (cachedUuids(device)?.contains(serviceUuid) == true) {
                    ServiceProof.PROVEN
                } else {
                    ServiceProof.UNKNOWN
                }
            } else if (latch.await(SDP_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                val verdict = answered.get()
                when {
                    verdict == ServiceProof.PROVEN -> ServiceProof.PROVEN
                    cachedUuids(device)?.contains(serviceUuid) == true -> ServiceProof.PROVEN
                    else -> verdict
                }
            } else if (cachedUuids(device)?.contains(serviceUuid) == true) {
                ServiceProof.PROVEN
            } else {
                ServiceProof.UNKNOWN
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            if (cachedUuids(device)?.contains(serviceUuid) == true) {
                ServiceProof.PROVEN
            } else {
                ServiceProof.UNKNOWN
            }
        } catch (expected: Exception) {
            if (cachedUuids(device)?.contains(serviceUuid) == true) {
                ServiceProof.PROVEN
            } else {
                ServiceProof.UNKNOWN
            }
        } finally {
            runCatching { appContext.unregisterReceiver(receiver) }
        }
    }

    private class BtSocketWrapper(
        private val socket: BtSocket,
        override val peerLabel: String,
    ) : WearLinkSocket {
        override val input: InputStream get() = socket.inputStream
        override val output: OutputStream get() = socket.outputStream
        override fun close() = runCatching { socket.close() }.let { Unit }
    }

    private class BtServerWrapper(private val server: BtServerSocket) : WearLinkServerSocket {
        @Suppress("MissingPermission")
        override fun accept(): WearLinkSocket {
            val socket = server.accept()
            return try {
                @Suppress("MissingPermission")
                val label = runCatching { socket.remoteDevice?.name }.getOrNull()
                    ?: runCatching { socket.remoteDevice?.address }.getOrNull()
                    ?: "peer"
                BtSocketWrapper(socket, label)
            } catch (t: Throwable) {
                runCatching { socket.close() }
                throw t
            }
        }

        override fun close() = runCatching { server.close() }.let { Unit }
    }

    companion object {
        // A dozing Wear OS watch can take well over 5 s to answer SDP;
        // timing out is reported as UNKNOWN and retried, never as absence.
        private const val SDP_TIMEOUT_MS = 15_000L

        /**
         * Classify an `ACTION_UUID` broadcast's decoded UUID list. A null list
         * means Android's SDP query returned no answer (e.g. unreachable or
         * sleeping watch), which is [ServiceProof.UNKNOWN] rather than
         * [ServiceProof.ABSENT].
         */
        internal fun classifySdpUuids(uuids: Collection<UUID>?, serviceUuid: UUID): ServiceProof =
            when {
                uuids == null -> ServiceProof.UNKNOWN
                serviceUuid in uuids -> ServiceProof.PROVEN
                else -> ServiceProof.ABSENT
            }
    }
}

/** SharedPreferences-backed [PeerAddressCache] for the phone conduit host. */
class SharedPrefsPeerAddressCache(context: Context) : PeerAddressCache {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun get(): String? = prefs.getString(KEY_ADDRESS, null)

    override fun put(address: String) {
        prefs.edit().putString(KEY_ADDRESS, address).apply()
    }

    override fun clear() {
        prefs.edit().remove(KEY_ADDRESS).apply()
    }

    companion object {
        private const val PREFS_NAME = "wearlink_peer"
        private const val KEY_ADDRESS = "paired_watch_address"
    }
}
