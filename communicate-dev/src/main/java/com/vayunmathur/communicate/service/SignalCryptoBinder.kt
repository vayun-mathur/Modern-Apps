package com.vayunmathur.communicate.service

import android.os.Binder
import android.os.Parcel
import com.vayunmathur.communicate.service.SignalCryptoProtocol.CRYPTO_DESCRIPTOR
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STATUS_ERROR
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STATUS_ILLEGAL_ARGUMENT
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STATUS_INVALID_KEY_ID
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STATUS_NO_SESSION
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STATUS_OK
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STATUS_REUSED_BASE_KEY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.STATUS_UNTRUSTED_IDENTITY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_COMPUTE_SAFETY_NUMBER
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_DERIVE_GROUP_SECRET_PARAMS
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_EC_RAW_PUBLIC_KEY_BYTES
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_EC_SIGN
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_EC_VERIFY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_GENERATE_EC_KEY_PAIR
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_GENERATE_IDENTITY_KEY_PAIR
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_GENERATE_KYBER1024_KEY_PAIR
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_SEALED_SENDER_DECRYPT
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_VERIFY_ALTERNATE_IDENTITY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_ZK_BUILD_GROUP_AUTH
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_ZK_DECRYPT_GROUP_BLOB
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_ZK_DECRYPT_GROUP_UUID
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_ZK_ENCRYPT_GROUP_BLOB
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_ZK_ENCRYPT_SERVICE_ID
import org.signal.libsignal.metadata.ProtocolInvalidKeyIdException
import org.signal.libsignal.metadata.ProtocolNoSessionException
import org.signal.libsignal.metadata.ProtocolUntrustedIdentityException
import org.signal.libsignal.protocol.InvalidKeyIdException
import org.signal.libsignal.protocol.NoSessionException
import org.signal.libsignal.protocol.ReusedBaseKeyException
import org.signal.libsignal.protocol.UntrustedIdentityException

/**
 * Isolated-worker [Binder] serving pure-compute and stateful `libsignal` crypto transactions.
 */
internal class SignalCryptoBinder : Binder() {

    private fun Parcel.readBytes(): ByteArray = createByteArray() ?: ByteArray(0)

    private fun Parcel.writeKeyPair(kp: KeyPairBytes) {
        writeInt(STATUS_OK)
        writeByteArray(kp.publicKey)
        writeByteArray(kp.privateKey)
    }

    private fun Parcel.writeBool(value: Boolean) {
        writeInt(STATUS_OK)
        writeInt(if (value) 1 else 0)
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code < TX_GENERATE_IDENTITY_KEY_PAIR || code > TX_SEALED_SENDER_DECRYPT) {
            return super.onTransact(code, data, reply, flags)
        }
        val out = reply ?: return true
        data.enforceInterface(CRYPTO_DESCRIPTOR)
        try {
            val handled = handleKeyOps(code, data, out) ||
                handleZkOps(code, data, out) ||
                SignalCryptoRecordBinder.handleRecordOps(code, data, out) ||
                SignalCryptoProtocolBinder.handleProtocolOps(code, data, out)
            if (!handled) {
                out.writeInt(STATUS_ERROR)
                out.writeString("unknown crypto tx $code")
            }
        } catch (expected: Throwable) {
            writeError(out, expected)
        }
        return true
    }

    private fun handleKeyOps(code: Int, data: Parcel, out: Parcel): Boolean {
        when (code) {
            TX_GENERATE_IDENTITY_KEY_PAIR -> out.writeKeyPair(SignalCryptoEngine.generateIdentityKeyPair())
            TX_GENERATE_EC_KEY_PAIR -> out.writeKeyPair(SignalCryptoEngine.generateEcKeyPair())
            TX_GENERATE_KYBER1024_KEY_PAIR -> out.writeKeyPair(SignalCryptoEngine.generateKyber1024KeyPair())
            TX_EC_SIGN -> {
                val sig = SignalCryptoEngine.ecSign(data.readBytes(), data.readBytes())
                out.writeInt(STATUS_OK)
                out.writeByteArray(sig)
            }
            TX_EC_VERIFY -> {
                val ok = SignalCryptoEngine.ecVerify(
                    pubBytes = data.readBytes(),
                    isRaw32 = data.readInt() != 0,
                    message = data.readBytes(),
                    sig64 = data.readBytes(),
                )
                out.writeBool(ok)
            }
            TX_EC_RAW_PUBLIC_KEY_BYTES -> {
                val raw = SignalCryptoEngine.ecRawPublicKeyBytes(data.readBytes())
                out.writeInt(STATUS_OK)
                out.writeByteArray(raw)
            }
            TX_VERIFY_ALTERNATE_IDENTITY -> {
                val ok = SignalCryptoEngine.verifyAlternateIdentity(
                    data.readBytes(),
                    data.readBytes(),
                    data.readBytes(),
                )
                out.writeBool(ok)
            }
            TX_COMPUTE_SAFETY_NUMBER -> {
                val text = SignalCryptoEngine.computeSafetyNumber(
                    data.readString().orEmpty(),
                    data.readBytes(),
                    data.readString().orEmpty(),
                    data.readBytes(),
                )
                out.writeInt(STATUS_OK)
                out.writeString(text)
            }
            else -> return false
        }
        return true
    }

    private fun handleZkOps(code: Int, data: Parcel, out: Parcel): Boolean {
        when (code) {
            TX_DERIVE_GROUP_SECRET_PARAMS -> {
                val params = SignalCryptoEngine.deriveGroupSecretParams(data.readBytes())
                out.writeInt(STATUS_OK)
                out.writeByteArray(params.secretParams)
                out.writeByteArray(params.groupIdentifier)
            }
            TX_ZK_ENCRYPT_SERVICE_ID -> {
                val ct = SignalCryptoEngine.zkEncryptServiceId(data.readBytes(), data.readString().orEmpty())
                out.writeInt(STATUS_OK)
                out.writeByteArray(ct)
            }
            TX_ZK_ENCRYPT_GROUP_BLOB -> {
                val ct = SignalCryptoEngine.zkEncryptGroupBlob(data.readBytes(), data.readBytes())
                out.writeInt(STATUS_OK)
                out.writeByteArray(ct)
            }
            TX_ZK_DECRYPT_GROUP_BLOB -> {
                val pt = SignalCryptoEngine.zkDecryptGroupBlob(data.readBytes(), data.readBytes())
                out.writeInt(STATUS_OK)
                out.writeByteArray(pt)
            }
            TX_ZK_DECRYPT_GROUP_UUID -> {
                val uuid = SignalCryptoEngine.zkDecryptGroupUuid(data.readBytes(), data.readBytes())
                out.writeInt(STATUS_OK)
                out.writeString(uuid)
            }
            TX_ZK_BUILD_GROUP_AUTH -> handleZkBuildGroupAuth(data, out)
            else -> return false
        }
        return true
    }

    private fun handleZkBuildGroupAuth(data: Parcel, out: Parcel) {
        val authz = SignalCryptoEngine.zkBuildGroupAuth(
            serverPublicParams = data.readBytes(),
            secretParamsBytes = data.readBytes(),
            aci = data.readString().orEmpty(),
            pni = data.readString().orEmpty(),
            redemptionTimeSeconds = data.readLong(),
            credentialBytes = data.readBytes(),
        )
        out.writeInt(STATUS_OK)
        out.writeString(authz)
    }

    private fun writeError(out: Parcel, err: Throwable) {
        when (err) {
            is UntrustedIdentityException -> {
                out.writeInt(STATUS_UNTRUSTED_IDENTITY)
                out.writeString(err.name.orEmpty())
            }
            is ProtocolUntrustedIdentityException -> {
                val inner = err.cause as? UntrustedIdentityException
                out.writeInt(STATUS_UNTRUSTED_IDENTITY)
                out.writeString(inner?.name ?: err.sender.orEmpty())
            }
            is InvalidKeyIdException, is ProtocolInvalidKeyIdException -> {
                out.writeInt(STATUS_INVALID_KEY_ID)
                out.writeString(err.message.orEmpty())
            }
            is NoSessionException, is ProtocolNoSessionException -> {
                out.writeInt(STATUS_NO_SESSION)
                out.writeString(err.message.orEmpty())
            }
            is ReusedBaseKeyException, is ReusedKyberBaseKeyException -> {
                out.writeInt(STATUS_REUSED_BASE_KEY)
                out.writeString(err.message.orEmpty())
            }
            is IllegalArgumentException -> {
                out.writeInt(STATUS_ILLEGAL_ARGUMENT)
                out.writeString(err.message.orEmpty())
            }
            else -> {
                out.writeInt(STATUS_ERROR)
                out.writeString(err.message ?: err::class.java.simpleName)
            }
        }
    }
}
