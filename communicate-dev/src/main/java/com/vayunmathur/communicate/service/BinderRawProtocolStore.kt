package com.vayunmathur.communicate.service

import android.os.IBinder
import android.os.Parcel
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STATUS_OK
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STATUS_REUSED_BASE_KEY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_DESCRIPTOR
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_CONTAINS_KYBER_PRE_KEY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_CONTAINS_PRE_KEY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_CONTAINS_SESSION
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_CONTAINS_SIGNED_PRE_KEY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_DELETE_ALL_SESSIONS
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_DELETE_SESSION
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_GET_IDENTITY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_IS_TRUSTED_IDENTITY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_LIST_SESSION_DEVICE_IDS
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_LOAD_KYBER_PRE_KEY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_LOAD_KYBER_PRE_KEYS
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_LOAD_PRE_KEY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_LOAD_SENDER_KEY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_LOAD_SESSION
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_LOAD_SIGNED_PRE_KEY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_LOAD_SIGNED_PRE_KEYS
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_MARK_KYBER_PRE_KEY_USED
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_REMOVE_PRE_KEY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_REMOVE_SIGNED_PRE_KEY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_SAVE_IDENTITY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_STORE_KYBER_PRE_KEY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_STORE_PRE_KEY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_STORE_SENDER_KEY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_STORE_SESSION
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STORE_TX_STORE_SIGNED_PRE_KEY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.readBytesList
import com.vayunmathur.communicate.service.SignalCryptoProtocol.readOptionalBytes

/**
 * Isolated-worker-side [RawProtocolStore] proxy calling back to the main process's
 * [StoreCallbackBinder] over Binder IPC.
 */
internal class BinderRawProtocolStore(private val remote: IBinder) : RawProtocolStore {

    private fun <T> call(code: Int, write: (Parcel) -> Unit, read: (Parcel) -> T): T {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(STORE_DESCRIPTOR)
            write(data)
            check(remote.transact(code, data, reply, 0)) { "store callback transact $code failed" }
            return when (val status = reply.readInt()) {
                STATUS_OK -> read(reply)
                STATUS_REUSED_BASE_KEY -> throw ReusedKyberBaseKeyException(reply.readString().orEmpty())
                else -> error("store callback error ($status): ${reply.readString().orEmpty()}")
            }
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    override fun saveIdentity(name: String, keyBytes: ByteArray): Boolean =
        call(STORE_TX_SAVE_IDENTITY, { it.writeString(name); it.writeByteArray(keyBytes) }) { it.readInt() != 0 }

    override fun isTrustedIdentity(name: String, keyBytes: ByteArray, isSending: Boolean): Boolean =
        call(
            STORE_TX_IS_TRUSTED_IDENTITY,
            {
                it.writeString(name)
                it.writeByteArray(keyBytes)
                it.writeInt(if (isSending) 1 else 0)
            },
        ) { it.readInt() != 0 }

    override fun getIdentity(name: String): ByteArray? =
        call(STORE_TX_GET_IDENTITY, { it.writeString(name) }) { it.readOptionalBytes() }

    override fun loadSession(name: String, deviceId: Int): ByteArray? =
        call(STORE_TX_LOAD_SESSION, { it.writeString(name); it.writeInt(deviceId) }) { it.readOptionalBytes() }

    override fun listSessionDeviceIds(name: String): List<Int> =
        call(STORE_TX_LIST_SESSION_DEVICE_IDS, { it.writeString(name) }) {
            it.createIntArray()?.toList() ?: emptyList()
        }

    override fun getSubDeviceSessions(name: String): List<Int> =
        listSessionDeviceIds(name).filter { it != 1 && containsSession(name, it) }

    override fun storeSession(name: String, deviceId: Int, recordBytes: ByteArray) {
        call(
            STORE_TX_STORE_SESSION,
            {
                it.writeString(name)
                it.writeInt(deviceId)
                it.writeByteArray(recordBytes)
            },
        ) {}
    }

    override fun containsSession(name: String, deviceId: Int): Boolean =
        call(STORE_TX_CONTAINS_SESSION, { it.writeString(name); it.writeInt(deviceId) }) { it.readInt() != 0 }

    override fun deleteSession(name: String, deviceId: Int) {
        call(STORE_TX_DELETE_SESSION, { it.writeString(name); it.writeInt(deviceId) }) {}
    }

    override fun deleteAllSessions(name: String) {
        call(STORE_TX_DELETE_ALL_SESSIONS, { it.writeString(name) }) {}
    }

    override fun loadPreKey(preKeyId: Int): ByteArray? =
        call(STORE_TX_LOAD_PRE_KEY, { it.writeInt(preKeyId) }) { it.readOptionalBytes() }

    override fun storePreKey(preKeyId: Int, recordBytes: ByteArray) {
        call(STORE_TX_STORE_PRE_KEY, { it.writeInt(preKeyId); it.writeByteArray(recordBytes) }) {}
    }

    override fun containsPreKey(preKeyId: Int): Boolean =
        call(STORE_TX_CONTAINS_PRE_KEY, { it.writeInt(preKeyId) }) { it.readInt() != 0 }

    override fun removePreKey(preKeyId: Int) {
        call(STORE_TX_REMOVE_PRE_KEY, { it.writeInt(preKeyId) }) {}
    }

    override fun loadSignedPreKey(signedPreKeyId: Int): ByteArray? =
        call(STORE_TX_LOAD_SIGNED_PRE_KEY, { it.writeInt(signedPreKeyId) }) { it.readOptionalBytes() }

    override fun loadSignedPreKeys(): List<ByteArray> =
        call(STORE_TX_LOAD_SIGNED_PRE_KEYS, {}) { it.readBytesList() }

    override fun storeSignedPreKey(signedPreKeyId: Int, recordBytes: ByteArray) {
        call(STORE_TX_STORE_SIGNED_PRE_KEY, { it.writeInt(signedPreKeyId); it.writeByteArray(recordBytes) }) {}
    }

    override fun containsSignedPreKey(signedPreKeyId: Int): Boolean =
        call(STORE_TX_CONTAINS_SIGNED_PRE_KEY, { it.writeInt(signedPreKeyId) }) { it.readInt() != 0 }

    override fun removeSignedPreKey(signedPreKeyId: Int) {
        call(STORE_TX_REMOVE_SIGNED_PRE_KEY, { it.writeInt(signedPreKeyId) }) {}
    }

    override fun loadKyberPreKey(kyberPreKeyId: Int): ByteArray? =
        call(STORE_TX_LOAD_KYBER_PRE_KEY, { it.writeInt(kyberPreKeyId) }) { it.readOptionalBytes() }

    override fun loadKyberPreKeys(): List<ByteArray> =
        call(STORE_TX_LOAD_KYBER_PRE_KEYS, {}) { it.readBytesList() }

    override fun storeKyberPreKey(kyberPreKeyId: Int, recordBytes: ByteArray, lastResort: Boolean) {
        call(
            STORE_TX_STORE_KYBER_PRE_KEY,
            {
                it.writeInt(kyberPreKeyId)
                it.writeByteArray(recordBytes)
                it.writeInt(if (lastResort) 1 else 0)
            },
        ) {}
    }

    override fun containsKyberPreKey(kyberPreKeyId: Int): Boolean =
        call(STORE_TX_CONTAINS_KYBER_PRE_KEY, { it.writeInt(kyberPreKeyId) }) { it.readInt() != 0 }

    override fun markKyberPreKeyUsed(kyberPreKeyId: Int, signedPreKeyId: Int, baseKeySerialized: ByteArray) {
        call(
            STORE_TX_MARK_KYBER_PRE_KEY_USED,
            {
                it.writeInt(kyberPreKeyId)
                it.writeInt(signedPreKeyId)
                it.writeByteArray(baseKeySerialized)
            },
        ) {}
    }

    override fun storeSenderKey(name: String, deviceId: Int, distributionId: String, recordBytes: ByteArray) {
        call(
            STORE_TX_STORE_SENDER_KEY,
            {
                it.writeString(name)
                it.writeInt(deviceId)
                it.writeString(distributionId)
                it.writeByteArray(recordBytes)
            },
        ) {}
    }

    override fun loadSenderKey(name: String, deviceId: Int, distributionId: String): ByteArray? =
        call(
            STORE_TX_LOAD_SENDER_KEY,
            {
                it.writeString(name)
                it.writeInt(deviceId)
                it.writeString(distributionId)
            },
        ) { it.readOptionalBytes() }
}
