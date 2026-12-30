package com.vayunmathur.communicate.service

import android.os.Binder
import android.os.Parcel
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STATUS_ERROR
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
import com.vayunmathur.communicate.service.SignalCryptoProtocol.writeBytesList
import com.vayunmathur.communicate.service.SignalCryptoProtocol.writeOptionalBytes

/**
 * Main-process Binder callback passed in stateful protocol requests so the isolated worker can read
 * and write protocol records without ever touching SQLCipher, Room, or the filesystem.
 */
internal class StoreCallbackBinder(private val store: RawProtocolStore) : Binder() {

    private fun Parcel.readBytes(): ByteArray = createByteArray() ?: ByteArray(0)

    private fun Parcel.readStr(): String = readString().orEmpty()

    private fun Parcel.writeBoolOk(value: Boolean) {
        writeInt(STATUS_OK)
        writeInt(if (value) 1 else 0)
    }

    private fun Parcel.writeOptionalBytesOk(bytes: ByteArray?) {
        writeInt(STATUS_OK)
        writeOptionalBytes(bytes)
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code < STORE_TX_SAVE_IDENTITY || code > STORE_TX_LOAD_SENDER_KEY) {
            return super.onTransact(code, data, reply, flags)
        }
        val out = reply ?: return true
        data.enforceInterface(STORE_DESCRIPTOR)
        try {
            val handled = handleIdentity(code, data, out) ||
                handleSession(code, data, out) ||
                handlePreKeys(code, data, out) ||
                handleKyberAndSenderKeys(code, data, out)
            if (!handled) {
                out.writeInt(STATUS_ERROR)
                out.writeString("unknown store tx $code")
            }
        } catch (reused: ReusedKyberBaseKeyException) {
            out.writeInt(STATUS_REUSED_BASE_KEY)
            out.writeString(reused.message.orEmpty())
        } catch (expected: Throwable) {
            out.writeInt(STATUS_ERROR)
            out.writeString(expected.message ?: expected::class.java.simpleName)
        }
        return true
    }

    private fun handleIdentity(code: Int, data: Parcel, out: Parcel): Boolean {
        when (code) {
            STORE_TX_SAVE_IDENTITY -> out.writeBoolOk(store.saveIdentity(data.readStr(), data.readBytes()))
            STORE_TX_IS_TRUSTED_IDENTITY -> {
                val trusted = store.isTrustedIdentity(data.readStr(), data.readBytes(), data.readInt() != 0)
                out.writeBoolOk(trusted)
            }
            STORE_TX_GET_IDENTITY -> out.writeOptionalBytesOk(store.getIdentity(data.readStr()))
            else -> return false
        }
        return true
    }

    private fun handleSession(code: Int, data: Parcel, out: Parcel): Boolean {
        when (code) {
            STORE_TX_LOAD_SESSION -> out.writeOptionalBytesOk(store.loadSession(data.readStr(), data.readInt()))
            STORE_TX_LIST_SESSION_DEVICE_IDS -> {
                val ids = store.listSessionDeviceIds(data.readStr())
                out.writeInt(STATUS_OK)
                out.writeIntArray(ids.toIntArray())
            }
            STORE_TX_STORE_SESSION -> {
                store.storeSession(data.readStr(), data.readInt(), data.readBytes())
                out.writeInt(STATUS_OK)
            }
            STORE_TX_CONTAINS_SESSION -> out.writeBoolOk(store.containsSession(data.readStr(), data.readInt()))
            STORE_TX_DELETE_SESSION -> {
                store.deleteSession(data.readStr(), data.readInt())
                out.writeInt(STATUS_OK)
            }
            STORE_TX_DELETE_ALL_SESSIONS -> {
                store.deleteAllSessions(data.readStr())
                out.writeInt(STATUS_OK)
            }
            else -> return false
        }
        return true
    }

    private fun handlePreKeys(code: Int, data: Parcel, out: Parcel): Boolean {
        when (code) {
            STORE_TX_LOAD_PRE_KEY -> out.writeOptionalBytesOk(store.loadPreKey(data.readInt()))
            STORE_TX_STORE_PRE_KEY -> {
                store.storePreKey(data.readInt(), data.readBytes())
                out.writeInt(STATUS_OK)
            }
            STORE_TX_CONTAINS_PRE_KEY -> out.writeBoolOk(store.containsPreKey(data.readInt()))
            STORE_TX_REMOVE_PRE_KEY -> {
                store.removePreKey(data.readInt())
                out.writeInt(STATUS_OK)
            }
            STORE_TX_LOAD_SIGNED_PRE_KEY -> out.writeOptionalBytesOk(store.loadSignedPreKey(data.readInt()))
            STORE_TX_LOAD_SIGNED_PRE_KEYS -> {
                out.writeInt(STATUS_OK)
                out.writeBytesList(store.loadSignedPreKeys())
            }
            STORE_TX_STORE_SIGNED_PRE_KEY -> {
                store.storeSignedPreKey(data.readInt(), data.readBytes())
                out.writeInt(STATUS_OK)
            }
            STORE_TX_CONTAINS_SIGNED_PRE_KEY -> out.writeBoolOk(store.containsSignedPreKey(data.readInt()))
            STORE_TX_REMOVE_SIGNED_PRE_KEY -> {
                store.removeSignedPreKey(data.readInt())
                out.writeInt(STATUS_OK)
            }
            else -> return false
        }
        return true
    }

    private fun handleKyberAndSenderKeys(code: Int, data: Parcel, out: Parcel): Boolean {
        when (code) {
            STORE_TX_LOAD_KYBER_PRE_KEY -> out.writeOptionalBytesOk(store.loadKyberPreKey(data.readInt()))
            STORE_TX_LOAD_KYBER_PRE_KEYS -> {
                out.writeInt(STATUS_OK)
                out.writeBytesList(store.loadKyberPreKeys())
            }
            STORE_TX_STORE_KYBER_PRE_KEY -> {
                store.storeKyberPreKey(data.readInt(), data.readBytes(), data.readInt() != 0)
                out.writeInt(STATUS_OK)
            }
            STORE_TX_CONTAINS_KYBER_PRE_KEY -> out.writeBoolOk(store.containsKyberPreKey(data.readInt()))
            STORE_TX_MARK_KYBER_PRE_KEY_USED -> {
                store.markKyberPreKeyUsed(data.readInt(), data.readInt(), data.readBytes())
                out.writeInt(STATUS_OK)
            }
            STORE_TX_STORE_SENDER_KEY -> {
                store.storeSenderKey(data.readStr(), data.readInt(), data.readStr(), data.readBytes())
                out.writeInt(STATUS_OK)
            }
            STORE_TX_LOAD_SENDER_KEY -> {
                out.writeOptionalBytesOk(store.loadSenderKey(data.readStr(), data.readInt(), data.readStr()))
            }
            else -> return false
        }
        return true
    }
}
