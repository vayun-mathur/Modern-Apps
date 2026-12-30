package com.vayunmathur.communicate.data.signal.registration

import com.vayunmathur.communicate.service.SignalCryptoClient
import org.signal.libsignal.protocol.ecc.ECPrivateKey

/**
 * Post-quantum (Kyber1024 / ML-KEM 1024) last-resort prekey for Signal registration.
 *
 * Key generation and XEdDSA signing execute inside `SignalCryptoIsolatedService` via
 * [SignalCryptoClient].
 */
object SignalPqPreKey {

    private const val KYBER1024_PUB_SIZE = 1569

    /** A generated post-quantum (Kyber1024) pre-key for Signal registration. */
    data class Generated(
        val keyId: Int,
        val publicKey: ByteArray,   // 1569B = 0x08 || 1568 raw Kyber1024 pub (tag INTACT for wire)
        val secretKey: ByteArray,   // KEMSecretKey.serialize() (includes 0x08 tag)
        val signature: ByteArray,   // XEdDSA signature over publicKey (full 1569B)
    )

    /**
     * Signing input is the FULL serialized public key (1569B including 0x08 tag).
     * Do NOT strip the tag - libsignal signs pub.serialize() verbatim.
     */
    fun signingInput(serializedPublicKey1569: ByteArray): ByteArray = serializedPublicKey1569

    fun generate(identityPrivate32: ByteArray, keyId: Int): Generated {
        val kp = SignalCryptoClient.generateKyber1024KeyPair()
        val pub = kp.publicKey
        require(pub.size == KYBER1024_PUB_SIZE) { "Kyber1024 pub serialize must be 1569B, got ${pub.size}" }
        val signature = SignalCryptoClient.ecSign(identityPrivate32, signingInput(pub))
        return Generated(keyId = keyId, publicKey = pub, secretKey = kp.privateKey, signature = signature)
    }

    /** Test-compatibility overload taking an [ECPrivateKey]. */
    fun generateWithECPrivate(identityPrivate: ECPrivateKey, keyId: Int): Generated =
        generate(identityPrivate.serialize(), keyId)
}
