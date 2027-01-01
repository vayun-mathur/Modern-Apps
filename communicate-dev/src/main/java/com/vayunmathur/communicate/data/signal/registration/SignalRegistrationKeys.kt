package com.vayunmathur.communicate.data.signal.registration

import android.util.Base64
import com.vayunmathur.communicate.data.signal.SignalAuthData
import com.vayunmathur.communicate.service.KeyPairBytes
import com.vayunmathur.communicate.service.SignalCryptoClient
import java.security.SecureRandom

/**
 * Generates the client key material for a fresh Signal registration.
 *
 * All native Signal key generation and XEdDSA signing run in-process via pure-Rust
 * `communicate_signal_pq` through [SignalCryptoClient].
 */
class SignalRegistrationKeys private constructor(val authScaffold: SignalAuthData) {
    /** Registration-id bounds and factories for [SignalRegistrationKeys]. */
    companion object {
        private const val MAX_REGISTRATION_ID = 0x3FFF
        private const val UAK_SIZE = 16
        private const val PASSWORD_BYTES = 16

        fun generate(phoneNumber: String): SignalRegistrationKeys {
            val rng = SecureRandom()
            fun regId() = rng.nextInt(MAX_REGISTRATION_ID) + 1

            val aciIdentity = SignalCryptoClient.generateIdentityKeyPair()
            val pniIdentity = SignalCryptoClient.generateIdentityKeyPair()
            val aciRegId = regId()
            val pniRegId = regId()

            val aciSignedKp = SignalCryptoClient.generateEcKeyPair()
            val pniSignedKp = SignalCryptoClient.generateEcKeyPair()
            val aciSignedId = 1
            val pniSignedId = 1
            // EC pub serialize is 33B (0x05||32)
            val aciSignedSig = SignalCryptoClient.ecSign(aciIdentity.privateKey, aciSignedKp.publicKey)
            val pniSignedSig = SignalCryptoClient.ecSign(pniIdentity.privateKey, pniSignedKp.publicKey)

            // Kyber-1024 last-resort — SignalPqPreKey keeps 0x08 tag intact
            val aciPq = SignalPqPreKey.generate(aciIdentity.privateKey, 1)
            val pniPq = SignalPqPreKey.generate(pniIdentity.privateKey, 1)

            val password = generatePassword(rng)
            // unidentifiedAccessKey is EXACTLY 16 bytes; server rejects 32-byte values with HTTP 422.
            val uak = ByteArray(UAK_SIZE).also { rng.nextBytes(it) }

            val scaffold = buildAuthScaffold(
                phoneNumber, aciIdentity, pniIdentity, aciRegId, pniRegId,
                aciSignedKp, pniSignedKp, aciSignedId, pniSignedId, aciSignedSig, pniSignedSig,
                aciPq, pniPq, password, uak,
            )
            return SignalRegistrationKeys(scaffold)
        }

        /** Build the auth scaffold from generated key material. */
        @Suppress("LongParameterList")
        private fun buildAuthScaffold(
            phoneNumber: String,
            aciIdentity: KeyPairBytes,
            pniIdentity: KeyPairBytes,
            aciRegId: Int,
            pniRegId: Int,
            aciSignedKp: KeyPairBytes,
            pniSignedKp: KeyPairBytes,
            aciSignedId: Int,
            pniSignedId: Int,
            aciSignedSig: ByteArray,
            pniSignedSig: ByteArray,
            aciPq: SignalPqPreKey.Generated,
            pniPq: SignalPqPreKey.Generated,
            password: String,
            uak: ByteArray,
        ): SignalAuthData {
            val aciPubB64 = b64(aciIdentity.publicKey)
            val pniPubB64 = b64(pniIdentity.publicKey)
            val aciPrivB64 = b64(aciIdentity.privateKey)
            val pniPrivB64 = b64(pniIdentity.privateKey)

            return SignalAuthData(
                phoneNumber = phoneNumber,
                aci = "",
                pni = "",
                deviceId = 1,
                // Legacy single-identity mirror (ACI) for SignalE2E/RustSignalCrypto compat
                identityPrivateKey = aciPrivB64,
                identityPublicKey = aciPubB64,
                registrationId = aciRegId,
                signedPreKeyId = aciSignedId,
                signedPreKeyPublic = b64(aciSignedKp.publicKey),
                signedPreKeyPrivate = b64(aciSignedKp.privateKey),
                signedPreKeySignature = b64(aciSignedSig),
                pqLastResortKeyId = aciPq.keyId,
                pqLastResortPublic = b64(aciPq.publicKey),
                pqLastResortSecret = b64(aciPq.secretKey),
                pqLastResortSignature = b64(aciPq.signature),
                kyberPreKeyId = aciPq.keyId,
                kyberPreKeyPublic = b64(aciPq.publicKey),
                kyberPreKeySecret = b64(aciPq.secretKey),
                kyberPreKeySignature = b64(aciPq.signature),
                // Dual-identity (preferred)
                aciIdentityPrivateKey = aciPrivB64,
                aciIdentityPublicKey = aciPubB64,
                pniIdentityPrivateKey = pniPrivB64,
                pniIdentityPublicKey = pniPubB64,
                aciRegistrationId = aciRegId,
                pniRegistrationId = pniRegId,
                aciSignedPreKeyId = aciSignedId,
                aciSignedPreKeyPublic = b64(aciSignedKp.publicKey),
                aciSignedPreKeyPrivate = b64(aciSignedKp.privateKey),
                aciSignedPreKeySignature = b64(aciSignedSig),
                pniSignedPreKeyId = pniSignedId,
                pniSignedPreKeyPublic = b64(pniSignedKp.publicKey),
                pniSignedPreKeyPrivate = b64(pniSignedKp.privateKey),
                pniSignedPreKeySignature = b64(pniSignedSig),
                aciPqLastResortKeyId = aciPq.keyId,
                aciPqLastResortPublic = b64(aciPq.publicKey),
                aciPqLastResortSecret = b64(aciPq.secretKey),
                aciPqLastResortSignature = b64(aciPq.signature),
                pniPqLastResortKeyId = pniPq.keyId,
                pniPqLastResortPublic = b64(pniPq.publicKey),
                pniPqLastResortSecret = b64(pniPq.secretKey),
                pniPqLastResortSignature = b64(pniPq.signature),
                password = password,
                unidentifiedAccessKey = b64(uak),
                registrationLock = null,
                verificationSessionId = null,
                registered = false,
            )
        }

        private fun generatePassword(rng: SecureRandom): String {
            val b = ByteArray(PASSWORD_BYTES).also { rng.nextBytes(it) }
            return Base64.encodeToString(b, Base64.NO_WRAP or Base64.NO_PADDING)
        }

        private fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.NO_WRAP)
    }
}
