package com.vayunmathur.communicate.service

import android.os.Parcel
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STATUS_OK
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_CREATE_SENDER_KEY_DISTRIBUTION
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_DECRYPT_DM
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_DECRYPT_GROUP
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_ENCRYPT_DM
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_ENCRYPT_GROUP
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_PROCESS_PRE_KEY_BUNDLE
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_PROCESS_SENDER_KEY_DISTRIBUTION
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_SEALED_SENDER_DECRYPT
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_SEALED_SENDER_ENCRYPT
import com.vayunmathur.communicate.service.SignalCryptoProtocol.readBytesList
import com.vayunmathur.communicate.service.SignalCryptoProtocol.readPreKeyBundleInput
import com.vayunmathur.communicate.service.SignalCryptoProtocol.readProtocolIdentity

/**
 * Stateful protocol transaction dispatcher for [SignalCryptoBinder] (split for file length).
 */
internal object SignalCryptoProtocolBinder {

    fun handleProtocolOps(code: Int, data: Parcel, out: Parcel): Boolean {
        when (code) {
            TX_ENCRYPT_DM -> handleEncryptDm(data, out)
            TX_DECRYPT_DM -> handleDecryptDm(data, out)
            TX_PROCESS_PRE_KEY_BUNDLE -> handleProcessPreKeyBundle(data, out)
            TX_CREATE_SENDER_KEY_DISTRIBUTION -> handleCreateSkdm(data, out)
            TX_PROCESS_SENDER_KEY_DISTRIBUTION -> handleProcessSkdm(data, out)
            TX_ENCRYPT_GROUP -> handleEncryptGroup(data, out)
            TX_DECRYPT_GROUP -> handleDecryptGroup(data, out)
            TX_SEALED_SENDER_ENCRYPT -> handleSealedEncrypt(data, out)
            TX_SEALED_SENDER_DECRYPT -> handleSealedDecrypt(data, out)
            else -> return false
        }
        return true
    }

    private fun readStore(data: Parcel): RawProtocolStore {
        val callback = data.readStrongBinder()
        requireNotNull(callback) { "missing store callback binder" }
        return BinderRawProtocolStore(callback)
    }

    private fun handleEncryptDm(data: Parcel, out: Parcel) {
        val identity = data.readProtocolIdentity()
        val store = readStore(data)
        val aci = data.readString().orEmpty()
        val deviceId = data.readInt()
        val plaintext = data.createByteArray() ?: ByteArray(0)
        val res = SignalCryptoProtocolEngine.encryptDM(identity, store, aci, deviceId, plaintext)
        out.writeInt(STATUS_OK)
        out.writeInt(res.ciphertextType)
        out.writeInt(res.remoteRegistrationId)
        out.writeByteArray(res.data)
    }

    private fun handleDecryptDm(data: Parcel, out: Parcel) {
        val identity = data.readProtocolIdentity()
        val store = readStore(data)
        val aci = data.readString().orEmpty()
        val deviceId = data.readInt()
        val isPreKey = data.readInt() != 0
        val ciphertext = data.createByteArray() ?: ByteArray(0)
        val plain = SignalCryptoProtocolEngine.decryptDM(identity, store, aci, deviceId, isPreKey, ciphertext)
        out.writeInt(STATUS_OK)
        out.writeByteArray(plain)
    }

    private fun handleProcessPreKeyBundle(data: Parcel, out: Parcel) {
        val identity = data.readProtocolIdentity()
        val store = readStore(data)
        val aci = data.readString().orEmpty()
        val deviceId = data.readInt()
        val bundle = data.readPreKeyBundleInput()
        SignalCryptoProtocolEngine.processPreKeyBundle(identity, store, aci, deviceId, bundle)
        out.writeInt(STATUS_OK)
    }

    private fun handleCreateSkdm(data: Parcel, out: Parcel) {
        val identity = data.readProtocolIdentity()
        val store = readStore(data)
        val distId = data.readString().orEmpty()
        val skdm = SignalCryptoProtocolEngine.createSenderKeyDistribution(identity, store, distId)
        out.writeInt(STATUS_OK)
        out.writeByteArray(skdm)
    }

    private fun handleProcessSkdm(data: Parcel, out: Parcel) {
        val identity = data.readProtocolIdentity()
        val store = readStore(data)
        val senderAci = data.readString().orEmpty()
        val senderDevice = data.readInt()
        val skdm = data.createByteArray() ?: ByteArray(0)
        SignalCryptoProtocolEngine.processSenderKeyDistribution(identity, store, senderAci, senderDevice, skdm)
        out.writeInt(STATUS_OK)
    }

    private fun handleEncryptGroup(data: Parcel, out: Parcel) {
        val identity = data.readProtocolIdentity()
        val store = readStore(data)
        val distId = data.readString().orEmpty()
        val plaintext = data.createByteArray() ?: ByteArray(0)
        val res = SignalCryptoProtocolEngine.encryptGroup(identity, store, distId, plaintext)
        out.writeInt(STATUS_OK)
        out.writeInt(res.ciphertextType)
        out.writeInt(res.remoteRegistrationId)
        out.writeByteArray(res.data)
    }

    private fun handleDecryptGroup(data: Parcel, out: Parcel) {
        val identity = data.readProtocolIdentity()
        val store = readStore(data)
        val senderAci = data.readString().orEmpty()
        val senderDevice = data.readInt()
        val ciphertext = data.createByteArray() ?: ByteArray(0)
        val plain = SignalCryptoProtocolEngine.decryptGroup(identity, store, senderAci, senderDevice, ciphertext)
        out.writeInt(STATUS_OK)
        out.writeByteArray(plain)
    }

    private fun handleSealedEncrypt(data: Parcel, out: Parcel) {
        val identity = data.readProtocolIdentity()
        val store = readStore(data)
        val recipientAci = data.readString().orEmpty()
        val recipientDevice = data.readInt()
        val plaintext = data.createByteArray() ?: ByteArray(0)
        val certBytes = data.createByteArray() ?: ByteArray(0)
        val res = SignalCryptoProtocolEngine.sealedSenderEncrypt(
            identity,
            store,
            recipientAci,
            recipientDevice,
            plaintext,
            certBytes,
        )
        out.writeInt(STATUS_OK)
        out.writeInt(res.ciphertextType)
        out.writeInt(res.remoteRegistrationId)
        out.writeByteArray(res.data)
    }

    private fun handleSealedDecrypt(data: Parcel, out: Parcel) {
        val identity = data.readProtocolIdentity()
        val store = readStore(data)
        val ciphertext = data.createByteArray() ?: ByteArray(0)
        val trustRoots = data.readBytesList()
        val timestampMs = data.readLong()
        val res = SignalCryptoProtocolEngine.sealedSenderDecrypt(identity, store, ciphertext, trustRoots, timestampMs)
        out.writeInt(STATUS_OK)
        out.writeByteArray(res.paddedMessage)
        out.writeString(res.senderUuid)
        out.writeInt(res.senderDeviceId)
    }
}
