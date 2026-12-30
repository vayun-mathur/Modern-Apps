package com.vayunmathur.communicate.service

import android.os.Parcel
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STATUS_OK
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_ARCHIVE_SESSION_RECORD
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_BUILD_DECRYPTION_ERROR_PLAINTEXT
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_BUILD_KYBER_PRE_KEY_RECORD
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_BUILD_PRE_KEY_RECORD
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_BUILD_SIGNED_PRE_KEY_RECORD
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_PARSE_PRE_KEY_MESSAGE_HEADER
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_PARSE_SENDER_CERTIFICATE
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_SESSION_HAS_SENDER_CHAIN
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_SESSION_REMOTE_REGISTRATION_ID
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_SIGNED_PRE_KEY_RECORD_PUBLIC_KEY

/**
 * Certificate, header, and record transaction dispatcher for [SignalCryptoBinder] (split for file length).
 */
internal object SignalCryptoRecordBinder {

    private fun Parcel.readBytes(): ByteArray = createByteArray() ?: ByteArray(0)

    private fun Parcel.writeBytesOk(bytes: ByteArray) {
        writeInt(STATUS_OK)
        writeByteArray(bytes)
    }

    fun handleRecordOps(code: Int, data: Parcel, out: Parcel): Boolean =
        handleCertAndSessionOps(code, data, out) || handlePreKeyRecordOps(code, data, out)

    private fun handleCertAndSessionOps(code: Int, data: Parcel, out: Parcel): Boolean {
        when (code) {
            TX_PARSE_SENDER_CERTIFICATE -> {
                val parsed = SignalCryptoEngine.parseSenderCertificate(data.readBytes())
                out.writeInt(STATUS_OK)
                out.writeByteArray(parsed.serialized)
                out.writeLong(parsed.expiration)
                out.writeInt(if (parsed.includesE164) 1 else 0)
            }
            TX_BUILD_DECRYPTION_ERROR_PLAINTEXT -> {
                val body = SignalCryptoEngine.buildDecryptionErrorPlaintext(
                    data.readBytes(),
                    data.readInt(),
                    data.readLong(),
                    data.readInt(),
                )
                out.writeBytesOk(body)
            }
            TX_PARSE_PRE_KEY_MESSAGE_HEADER -> {
                val hdr = SignalCryptoEngine.parsePreKeyMessageHeader(data.readBytes())
                out.writeInt(STATUS_OK)
                out.writeInt(hdr.registrationId)
                out.writeInt(hdr.signedPreKeyId)
                out.writeInt(hdr.preKeyId ?: -1)
                out.writeInt(hdr.identityKeySize)
            }
            TX_SESSION_HAS_SENDER_CHAIN -> {
                val has = SignalCryptoEngine.sessionHasSenderChain(data.readBytes())
                out.writeInt(STATUS_OK)
                out.writeInt(if (has) 1 else 0)
            }
            TX_SESSION_REMOTE_REGISTRATION_ID -> {
                val regId = SignalCryptoEngine.sessionRemoteRegistrationId(data.readBytes())
                out.writeInt(STATUS_OK)
                out.writeInt(regId)
            }
            TX_ARCHIVE_SESSION_RECORD -> out.writeBytesOk(SignalCryptoEngine.archiveSessionRecord(data.readBytes()))
            else -> return false
        }
        return true
    }

    private fun handlePreKeyRecordOps(code: Int, data: Parcel, out: Parcel): Boolean {
        when (code) {
            TX_BUILD_PRE_KEY_RECORD -> {
                val rec = SignalCryptoEngine.buildPreKeyRecord(data.readInt(), data.readBytes(), data.readBytes())
                out.writeBytesOk(rec)
            }
            TX_BUILD_SIGNED_PRE_KEY_RECORD -> {
                val rec = SignalCryptoEngine.buildSignedPreKeyRecord(
                    data.readInt(),
                    data.readLong(),
                    data.readBytes(),
                    data.readBytes(),
                    data.readBytes(),
                )
                out.writeBytesOk(rec)
            }
            TX_SIGNED_PRE_KEY_RECORD_PUBLIC_KEY -> {
                out.writeBytesOk(SignalCryptoEngine.signedPreKeyRecordPublicKey(data.readBytes()))
            }
            TX_BUILD_KYBER_PRE_KEY_RECORD -> {
                val rec = SignalCryptoEngine.buildKyberPreKeyRecord(
                    data.readInt(),
                    data.readLong(),
                    data.readBytes(),
                    data.readBytes(),
                    data.readBytes(),
                )
                out.writeBytesOk(rec)
            }
            else -> return false
        }
        return true
    }
}
