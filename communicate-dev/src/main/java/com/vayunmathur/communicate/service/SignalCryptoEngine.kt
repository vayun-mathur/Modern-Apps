package com.vayunmathur.communicate.service

import android.os.Process
import com.google.protobuf.CodedOutputStream
import java.io.ByteArrayOutputStream
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import org.signal.libsignal.metadata.certificate.SenderCertificate
import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.ServiceId
import org.signal.libsignal.protocol.ecc.ECKeyPair
import org.signal.libsignal.protocol.ecc.ECPrivateKey
import org.signal.libsignal.protocol.ecc.ECPublicKey
import org.signal.libsignal.protocol.fingerprint.NumericFingerprintGenerator
import org.signal.libsignal.protocol.kem.KEMKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyType
import org.signal.libsignal.protocol.kem.KEMPublicKey
import org.signal.libsignal.protocol.kem.KEMSecretKey
import org.signal.libsignal.protocol.message.DecryptionErrorMessage
import org.signal.libsignal.protocol.message.PlaintextContent
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SessionRecord
import org.signal.libsignal.protocol.state.SignedPreKeyRecord
import org.signal.libsignal.zkgroup.ServerPublicParams
import org.signal.libsignal.zkgroup.auth.AuthCredentialWithPniResponse
import org.signal.libsignal.zkgroup.auth.ClientZkAuthOperations
import org.signal.libsignal.zkgroup.groups.ClientZkGroupCipher
import org.signal.libsignal.zkgroup.groups.GroupMasterKey
import org.signal.libsignal.zkgroup.groups.GroupSecretParams
import org.signal.libsignal.zkgroup.groups.UuidCiphertext

/**
 * Pure-compute `org.signal.libsignal.*` operations that execute inside [SignalCryptoIsolatedService].
 *
 * On real Android ART every entry point enforces `Process.isIsolated()` so `libsignal_jni.so` can
 * never be invoked inside the main app process.
 */
@OptIn(ExperimentalEncodingApi::class)
internal object SignalCryptoEngine {
    private const val SAFETY_ITERATIONS = 5200
    private const val SAFETY_VERSION = 2

    private const val PROTO_KYBER_ID = 1
    private const val PROTO_KYBER_PUBLIC_KEY = 2
    private const val PROTO_KYBER_SECRET_KEY = 3
    private const val PROTO_KYBER_SIGNATURE = 4
    private const val PROTO_KYBER_TIMESTAMP = 5

    internal fun assertIsolatedProcess() {
        if (SignalCryptoProtocol.isAndroidArtRuntime) {
            check(Process.isIsolated()) { "SignalCryptoEngine must only run in an isolatedProcess" }
        }
    }

    /**
     * Eagerly load `libsignal_jni.so` before `SeccompSandbox.installIsolatedWorker()` blocks
     * `openat` and `mmap(PROT_EXEC)`.
     */
    fun warmUpNative() {
        assertIsolatedProcess()
        IdentityKeyPair.generate()
    }

    fun generateIdentityKeyPair(): KeyPairBytes {
        assertIsolatedProcess()
        val kp = IdentityKeyPair.generate()
        return KeyPairBytes(kp.publicKey.serialize(), kp.privateKey.serialize())
    }

    fun generateEcKeyPair(): KeyPairBytes {
        assertIsolatedProcess()
        val kp = ECKeyPair.generate()
        return KeyPairBytes(kp.publicKey.serialize(), kp.privateKey.serialize())
    }

    fun ecSign(priv32: ByteArray, message: ByteArray): ByteArray {
        assertIsolatedProcess()
        return ECPrivateKey(priv32).calculateSignature(message)
    }

    fun ecVerify(pubBytes: ByteArray, isRaw32: Boolean, message: ByteArray, sig64: ByteArray): Boolean {
        assertIsolatedProcess()
        val pub = if (isRaw32) ECPublicKey.fromPublicKeyBytes(pubBytes) else ECPublicKey(pubBytes)
        return pub.verifySignature(message, sig64)
    }

    fun ecRawPublicKeyBytes(serialized: ByteArray): ByteArray {
        assertIsolatedProcess()
        return ECPublicKey(serialized).publicKeyBytes
    }

    fun verifyAlternateIdentity(pniIdBytes: ByteArray, aciIdBytes: ByteArray, sig: ByteArray): Boolean {
        assertIsolatedProcess()
        return IdentityKey(pniIdBytes).verifyAlternateIdentity(IdentityKey(aciIdBytes), sig)
    }

    fun generateKyber1024KeyPair(): KeyPairBytes {
        assertIsolatedProcess()
        val kp = KEMKeyPair.generate(KEMKeyType.KYBER_1024)
        return KeyPairBytes(kp.publicKey.serialize(), kp.secretKey.serialize())
    }

    fun computeSafetyNumber(
        localAci: String,
        localIdKey: ByteArray,
        remoteAci: String,
        remoteIdKey: ByteArray,
    ): String? {
        assertIsolatedProcess()
        val generator = NumericFingerprintGenerator(SAFETY_ITERATIONS)
        val fingerprint = generator.createFor(
            SAFETY_VERSION,
            ServiceId.Aci.parseFromString(localAci).toServiceIdBinary(),
            IdentityKey(localIdKey),
            ServiceId.Aci.parseFromString(remoteAci).toServiceIdBinary(),
            IdentityKey(remoteIdKey),
        )
        return fingerprint.displayableFingerprint.displayText
    }

    fun deriveGroupSecretParams(masterKey32: ByteArray): GroupParamsBytes {
        assertIsolatedProcess()
        val secretParams = GroupSecretParams.deriveFromMasterKey(GroupMasterKey(masterKey32))
        return GroupParamsBytes(
            secretParams = secretParams.serialize(),
            groupIdentifier = secretParams.publicParams.groupIdentifier.serialize(),
        )
    }

    fun zkEncryptServiceId(secretParamsBytes: ByteArray, aci: String): ByteArray {
        assertIsolatedProcess()
        val parsed = ServiceId.Aci.parseFromString(aci)
        return ClientZkGroupCipher(GroupSecretParams(secretParamsBytes)).encrypt(parsed).serialize()
    }

    fun zkEncryptGroupBlob(secretParamsBytes: ByteArray, plaintext: ByteArray): ByteArray {
        assertIsolatedProcess()
        return ClientZkGroupCipher(GroupSecretParams(secretParamsBytes)).encryptBlob(plaintext)
    }

    fun zkDecryptGroupBlob(secretParamsBytes: ByteArray, ciphertext: ByteArray): ByteArray {
        assertIsolatedProcess()
        return ClientZkGroupCipher(GroupSecretParams(secretParamsBytes)).decryptBlob(ciphertext)
    }

    fun zkDecryptGroupUuid(secretParamsBytes: ByteArray, uuidCiphertext: ByteArray): String? {
        assertIsolatedProcess()
        val serviceId = ClientZkGroupCipher(GroupSecretParams(secretParamsBytes))
            .decrypt(UuidCiphertext(uuidCiphertext))
        return (serviceId as? ServiceId.Aci)?.toString()
    }

    @Suppress("LongParameterList")
    fun zkBuildGroupAuth(
        serverPublicParams: ByteArray,
        secretParamsBytes: ByteArray,
        aci: String,
        pni: String,
        redemptionTimeSeconds: Long,
        credentialBytes: ByteArray,
    ): String {
        assertIsolatedProcess()
        val secretParams = GroupSecretParams(secretParamsBytes)
        val operations = ClientZkAuthOperations(ServerPublicParams(serverPublicParams))
        val parsedAci = ServiceId.Aci.parseFromString(aci)
        val parsedPni = ServiceId.Pni.parseFromString(pni)
        val withPni = operations.receiveAuthCredentialWithPniAsServiceId(
            parsedAci,
            parsedPni,
            redemptionTimeSeconds,
            AuthCredentialWithPniResponse(credentialBytes),
        )
        val presentation = operations.createAuthCredentialPresentation(secretParams, withPni)
        val username = secretParams.publicParams.serialize().joinToString("") { "%02x".format(it) }
        val password = presentation.serialize().joinToString("") { "%02x".format(it) }
        return Base64.Default.encode("$username:$password".toByteArray(Charsets.UTF_8))
    }

    fun parseSenderCertificate(certBytes: ByteArray): ParsedCertData {
        assertIsolatedProcess()
        val cert = SenderCertificate(certBytes)
        return ParsedCertData(
            serialized = cert.serialized,
            expiration = cert.expiration,
            includesE164 = cert.senderE164.isPresent,
        )
    }

    fun buildDecryptionErrorPlaintext(
        originalContent: ByteArray,
        envelopeType: Int,
        timestamp: Long,
        senderDevice: Int,
    ): ByteArray {
        assertIsolatedProcess()
        val errorMessage = DecryptionErrorMessage.forOriginalMessage(
            originalContent,
            envelopeType,
            timestamp,
            senderDevice,
        )
        return PlaintextContent(errorMessage).serialize()
    }

    fun parsePreKeyMessageHeader(ciphertext: ByteArray): PreKeyHeaderData {
        assertIsolatedProcess()
        val message = PreKeySignalMessage(ciphertext)
        return PreKeyHeaderData(
            registrationId = message.registrationId,
            signedPreKeyId = message.signedPreKeyId,
            preKeyId = message.preKeyId.orElse(null),
            identityKeySize = message.identityKey.serialize().size,
        )
    }

    fun sessionHasSenderChain(recordBytes: ByteArray): Boolean {
        assertIsolatedProcess()
        if (recordBytes.isEmpty()) return false
        return SessionRecord(recordBytes).hasSenderChain()
    }

    fun sessionRemoteRegistrationId(recordBytes: ByteArray): Int {
        assertIsolatedProcess()
        return SessionRecord(recordBytes).remoteRegistrationId
    }

    fun archiveSessionRecord(recordBytes: ByteArray): ByteArray {
        assertIsolatedProcess()
        val record = if (recordBytes.isEmpty()) SessionRecord() else SessionRecord(recordBytes)
        record.archiveCurrentState()
        return record.serialize()
    }

    fun buildPreKeyRecord(id: Int, pub33: ByteArray, priv32: ByteArray): ByteArray {
        assertIsolatedProcess()
        val kp = ECKeyPair(ECPublicKey(pub33), ECPrivateKey(priv32))
        return PreKeyRecord(id, kp).serialize()
    }

    fun buildSignedPreKeyRecord(
        id: Int,
        timestamp: Long,
        pub33: ByteArray,
        priv32: ByteArray,
        signature: ByteArray,
    ): ByteArray {
        assertIsolatedProcess()
        val kp = ECKeyPair(ECPublicKey(pub33), ECPrivateKey(priv32))
        return SignedPreKeyRecord(id, timestamp, kp, signature).serialize()
    }

    fun signedPreKeyRecordPublicKey(recordBytes: ByteArray): ByteArray {
        assertIsolatedProcess()
        return SignedPreKeyRecord(recordBytes).keyPair.publicKey.serialize()
    }

    fun buildKyberPreKeyRecord(
        id: Int,
        timestamp: Long,
        pub1569: ByteArray,
        secret: ByteArray,
        signature: ByteArray,
    ): ByteArray {
        assertIsolatedProcess()
        // Validate both halves via libsignal before encoding the canonical protobuf record.
        val validPub = KEMPublicKey(pub1569).serialize()
        val validSecret = KEMSecretKey(secret).serialize()
        val out = ByteArrayOutputStream()
        val coded = CodedOutputStream.newInstance(out)
        coded.writeUInt32(PROTO_KYBER_ID, id)
        coded.writeByteArray(PROTO_KYBER_PUBLIC_KEY, validPub)
        coded.writeByteArray(PROTO_KYBER_SECRET_KEY, validSecret)
        coded.writeByteArray(PROTO_KYBER_SIGNATURE, signature)
        coded.writeFixed64(PROTO_KYBER_TIMESTAMP, timestamp)
        coded.flush()
        return KyberPreKeyRecord(out.toByteArray()).serialize()
    }
}
