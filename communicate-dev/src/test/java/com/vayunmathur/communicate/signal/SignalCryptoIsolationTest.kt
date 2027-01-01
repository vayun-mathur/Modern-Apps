package com.vayunmathur.communicate.signal

import android.util.Base64
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.data.signal.SignalDatabase
import com.vayunmathur.communicate.data.signal.e2e.SignalE2E
import com.vayunmathur.communicate.data.signal.e2e.ensureLocalPreKeys
import com.vayunmathur.communicate.data.signal.e2e.hasSignedPreKeyMatching
import com.vayunmathur.communicate.data.signal.registration.SignalRegistrationKeys
import com.vayunmathur.communicate.service.KeyPairBytes
import com.vayunmathur.communicate.service.SignalCryptoClient
import com.vayunmathur.communicate.service.UntrustedIdentityException
import com.vayunmathur.communicate.service.buildDecryptionErrorPlaintext
import com.vayunmathur.communicate.service.buildKyberPreKeyRecord
import com.vayunmathur.communicate.service.buildPreKeyRecord
import com.vayunmathur.communicate.service.buildSignedPreKeyRecord
import com.vayunmathur.communicate.service.deriveGroupSecretParams
import com.vayunmathur.communicate.service.parseSenderCertificate
import com.vayunmathur.communicate.service.signedPreKeyRecordPublicKey
import com.vayunmathur.communicate.service.testCreateSenderCertificate
import com.vayunmathur.communicate.service.testGenerateServerSecretParams
import com.vayunmathur.communicate.service.testIssueAuthCredentialWithPni
import com.vayunmathur.communicate.service.zkBuildGroupAuth
import com.vayunmathur.communicate.service.zkDecryptGroupBlob
import com.vayunmathur.communicate.service.zkDecryptGroupUuid
import com.vayunmathur.communicate.service.zkEncryptGroupBlob
import com.vayunmathur.communicate.service.zkEncryptServiceId
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Verifies end-to-end JNI round-trips through pure-Rust `libcommunicate_signal_pq.so`
 * ([SignalCryptoClient] + `SignalStoreCallback` <-> `RoomRawProtocolStore`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SignalCryptoIsolationTest {

    private companion object {
        const val ALICE_ACI = "3f0e5a2c-1111-2222-3333-444455556666"
        const val ALICE_PNI_UUID = "3f0e5a2c-1111-2222-3333-444455557777"
        const val BOB_ACI = "7c1d9b4e-aaaa-bbbb-cccc-ddddeeeeffff"
        const val DIST_UUID = "11111111-2222-3333-4444-555555555555"
        const val FIXED_TIME_MS = 1_700_000_000_000L
        const val FIXED_CERT_EXPIRY_MS = 1_700_086_400_000L
        const val FIXED_REDEMPTION_SEC = 1_699_920_000L
    }

    private lateinit var dbA: SignalDatabase
    private lateinit var dbB: SignalDatabase

    @BeforeTest
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        dbA = Room.inMemoryDatabaseBuilder(ctx, SignalDatabase::class.java)
            .setDriver(BundledSQLiteDriver()).allowMainThreadQueries().build()
        dbB = Room.inMemoryDatabaseBuilder(ctx, SignalDatabase::class.java)
            .setDriver(BundledSQLiteDriver()).allowMainThreadQueries().build()
    }

    @AfterTest
    fun tearDown() {
        dbA.close()
        dbB.close()
    }

    @Test
    fun keyGenSignVerifyRawBytesAndAlternateIdentity_roundTripOverJni() {
        val id = SignalCryptoClient.generateIdentityKeyPair()
        assertEquals(33, id.publicKey.size)
        assertEquals(32, id.privateKey.size)

        val ec = SignalCryptoClient.generateEcKeyPair()
        val msg = "pure-rust-crypto-payload".toByteArray()
        val sig = SignalCryptoClient.ecSign(ec.privateKey, msg)
        assertEquals(64, sig.size)
        assertTrue(SignalCryptoClient.ecVerify(ec.publicKey, isRaw32 = false, message = msg, sig64 = sig))

        val raw32 = SignalCryptoClient.ecRawPublicKeyBytes(ec.publicKey)
        assertEquals(32, raw32.size)
        assertTrue(SignalCryptoClient.ecVerify(raw32, isRaw32 = true, message = msg, sig64 = sig))
        assertFalse(SignalCryptoClient.ecVerify(raw32, isRaw32 = true, message = "tampered".toByteArray(), sig64 = sig))

        val kyber = SignalCryptoClient.generateKyber1024KeyPair()
        assertEquals(1569, kyber.publicKey.size)
        assertEquals(0x08.toByte(), kyber.publicKey[0])
        assertTrue(kyber.privateKey.isNotEmpty())

        // PNI alternate-identity signature verification
        val pniPair = SignalCryptoClient.generateIdentityKeyPair()
        val aciPair = SignalCryptoClient.generateIdentityKeyPair()
        val altSig = SignalCryptoClient.signAlternateIdentity(pniPair.publicKey, pniPair.privateKey, aciPair.publicKey)
        assertTrue(SignalCryptoClient.verifyAlternateIdentity(pniPair.publicKey, aciPair.publicKey, altSig))
        assertFalse(SignalCryptoClient.verifyAlternateIdentity(pniPair.publicKey, id.publicKey, altSig))
    }

    @Test
    fun safetyNumberAndGroupsV2ZkOps_roundTripOverJni() {
        val aliceId = SignalCryptoClient.generateIdentityKeyPair()
        val bobId = SignalCryptoClient.generateIdentityKeyPair()
        val snA = SignalCryptoClient.computeSafetyNumber(ALICE_ACI, aliceId.publicKey, BOB_ACI, bobId.publicKey)
        val snB = SignalCryptoClient.computeSafetyNumber(BOB_ACI, bobId.publicKey, ALICE_ACI, aliceId.publicKey)
        assertNotNull(snA)
        assertEquals(60, snA.length)
        assertEquals(snA, snB)

        val masterKey = ByteArray(32) { (it + 7).toByte() }
        val derived = SignalCryptoClient.deriveGroupSecretParams(masterKey)
        assertEquals(32, derived.groupIdentifier.size)
        assertTrue(derived.secretParams.isNotEmpty())

        val ctUuid = SignalCryptoClient.zkEncryptServiceId(derived.secretParams, ALICE_ACI)
        assertEquals("<ACI:$ALICE_ACI>", SignalCryptoClient.zkDecryptGroupUuid(derived.secretParams, ctUuid))

        val blob = "secret-group-title".toByteArray()
        val ctBlob = SignalCryptoClient.zkEncryptGroupBlob(derived.secretParams, blob)
        assertTrue(SignalCryptoClient.zkDecryptGroupBlob(derived.secretParams, ctBlob).contentEquals(blob))

        val serverKp = SignalCryptoClient.testGenerateServerSecretParams()
        val cred = SignalCryptoClient.testIssueAuthCredentialWithPni(
            serverSecretParams = serverKp.privateKey,
            aci = ALICE_ACI,
            pni = "PNI:$ALICE_PNI_UUID",
            redemptionTimeSeconds = FIXED_REDEMPTION_SEC,
        )
        val authz = SignalCryptoClient.zkBuildGroupAuth(
            serverPublicParams = serverKp.publicKey,
            secretParamsBytes = derived.secretParams,
            aci = ALICE_ACI,
            pni = "PNI:$ALICE_PNI_UUID",
            redemptionTimeSeconds = FIXED_REDEMPTION_SEC,
            credentialBytes = cred,
        )
        assertTrue(authz.isNotEmpty())
        assertTrue(String(Base64.decode(authz, Base64.NO_WRAP), Charsets.UTF_8).contains(":"))
    }

    @Test
    fun certParseDecryptionErrorAndRecords_roundTripOverJni() {
        val trustKey = SignalCryptoClient.generateEcKeyPair()
        val id = SignalCryptoClient.generateIdentityKeyPair()
        val certBytes = issueCertBytes(trustKey, id.publicKey, ALICE_ACI)
        val parsed = SignalCryptoClient.parseSenderCertificate(certBytes)
        assertEquals(FIXED_CERT_EXPIRY_MS, parsed.expiration)
        assertFalse(parsed.includesE164)
        assertTrue(parsed.serialized.contentEquals(certBytes))

        assertFailsWith<Throwable> {
            SignalCryptoClient.parseSenderCertificate(byteArrayOf(1, 2, 3, 4))
        }

        val ec = SignalCryptoClient.generateEcKeyPair()
        assertTrue(SignalCryptoClient.buildPreKeyRecord(5, ec.publicKey, ec.privateKey).isNotEmpty())
        val sig = SignalCryptoClient.ecSign(id.privateKey, ec.publicKey)
        val spkRec = SignalCryptoClient.buildSignedPreKeyRecord(6, FIXED_TIME_MS, ec.publicKey, ec.privateKey, sig)
        assertTrue(SignalCryptoClient.signedPreKeyRecordPublicKey(spkRec).contentEquals(ec.publicKey))

        val kyber = SignalCryptoClient.generateKyber1024KeyPair()
        val kyberSig = SignalCryptoClient.ecSign(id.privateKey, kyber.publicKey)
        val kyberRec = SignalCryptoClient.buildKyberPreKeyRecord(
            7, FIXED_TIME_MS, kyber.publicKey, kyber.privateKey, kyberSig,
        )
        assertTrue(kyberRec.isNotEmpty())
    }

    @Test
    fun twoPartyPqxdhRatchetGroupSealedAndUntrusted_roundTripOverStoreCallback() {
        val authA = SignalRegistrationKeys.generate("+14155550101").authScaffold.copy(aci = ALICE_ACI)
        val authB = SignalRegistrationKeys.generate("+14155550102").authScaffold.copy(aci = BOB_ACI)
        val alice = SignalE2E(dbA, authA)
        val bob = SignalE2E(dbB, authB)

        val bobBundle = buildBundleForPeer(bob, authB)
        alice.processPreKeyBundle(BOB_ACI, 1, bobBundle)
        assertTrue(alice.hasSession(BOB_ACI, 1))

        // 2-party PQXDH + Double Ratchet + SPQR round-trip + DecryptionErrorMessage
        val m1 = "hello-pure-rust".toByteArray()
        val enc1 = alice.encryptDM(BOB_ACI, 1, m1)
        val errBody = SignalCryptoClient.buildDecryptionErrorPlaintext(
            originalContent = enc1.data,
            envelopeType = enc1.ciphertextType,
            timestamp = FIXED_TIME_MS,
            senderDevice = 1,
        )
        assertTrue(errBody.isNotEmpty())
        assertTrue(bob.decryptDM(ALICE_ACI, 1, isPreKey = true, ciphertext = enc1.data).contentEquals(m1))
        val m2 = "reply-pure-rust".toByteArray()
        val enc2 = bob.encryptDM(ALICE_ACI, 1, m2)
        assertTrue(alice.decryptDM(BOB_ACI, 1, isPreKey = false, ciphertext = enc2.data).contentEquals(m2))

        // Group SenderKey round-trip
        val distId = UUID.fromString(DIST_UUID)
        val skdm = alice.createSenderKeyDistribution(distId)
        bob.processSenderKeyDistribution(ALICE_ACI, 1, skdm)
        val gEnc = alice.encryptGroup(distId, "group-pure-rust".toByteArray())
        assertTrue(bob.decryptGroup(ALICE_ACI, 1, gEnc.data).contentEquals("group-pure-rust".toByteArray()))

        // Sealed Sender encrypt + decrypt over established session
        val trustKey = SignalCryptoClient.generateEcKeyPair()
        val aliceCert = issueCertBytes(trustKey, Base64.decode(authA.effectiveAciPublic(), Base64.NO_WRAP), ALICE_ACI)
        val sealedEnc = alice.sealedSenderEncryptBytes(BOB_ACI, 1, "sealed-pure-rust".toByteArray(), aliceCert)
        val sealedDec = bob.sealedSenderDecryptResultBytes(
            sealedEnc.data,
            listOf(trustKey.publicKey),
            timestampMs = FIXED_TIME_MS,
        )
        assertTrue(sealedDec.paddedMessage.contentEquals("sealed-pure-rust".toByteArray()))
        assertEquals(ALICE_ACI, sealedDec.senderUuid)
        assertEquals(1, sealedDec.senderDeviceId)

        // UntrustedIdentityException propagation across JNI status framing
        val wrongBob = SignalRegistrationKeys.generate("+14155550103").authScaffold.copy(aci = BOB_ACI)
        val wrongBundle = bobBundle.copy(
            identityKey = Base64.decode(wrongBob.effectiveAciPublic(), Base64.NO_WRAP),
        )
        val untrusted = assertFailsWith<UntrustedIdentityException> {
            alice.processPreKeyBundle(BOB_ACI, 1, wrongBundle)
        }
        assertEquals(BOB_ACI, untrusted.name)
    }

    @Test
    fun cdsiEnclaveId_isValidProductionMrEnclaveHex() {
        val hex = SignalCryptoClient.cdsiEnclaveIdProdHex()
        assertEquals(64, hex.length)
        assertTrue(hex.all { it in '0'..'9' || it in 'a'..'f' })
    }

    private fun buildBundleForPeer(
        peer: SignalE2E,
        peerAuth: com.vayunmathur.communicate.data.signal.SignalAuthData,
    ): SignalE2E.ParsedPreKeyBundle {
        val upload = peer.ensureLocalPreKeys()
        val signed = upload.signedPreKey ?: SignalE2E.PreKeyUpload.KeyEntity(
            id = peerAuth.signedPreKeyId,
            publicKey = Base64.decode(peerAuth.signedPreKeyPublic, Base64.NO_WRAP),
            signature = Base64.decode(peerAuth.signedPreKeySignature, Base64.NO_WRAP),
        )
        assertTrue(peer.hasSignedPreKeyMatching(signed.id, signed.publicKey))
        val kyber = upload.lastResortKyber ?: error("missing kyber prekey")
        val oneTime = upload.oneTimeEcPreKeys.first()
        return SignalE2E.ParsedPreKeyBundle(
            registrationId = peerAuth.effectiveAciRegId(),
            preKeyId = oneTime.id,
            preKeyPublic = oneTime.publicKey,
            signedPreKeyId = signed.id,
            signedPreKeyPublic = signed.publicKey,
            signedPreKeySignature = signed.signature ?: ByteArray(0),
            identityKey = Base64.decode(peerAuth.effectiveAciPublic(), Base64.NO_WRAP),
            kyberPreKeyId = kyber.id,
            kyberPreKeyPublic = kyber.publicKey,
            kyberPreKeySignature = kyber.signature ?: ByteArray(0),
        )
    }

    private fun issueCertBytes(trustKey: KeyPairBytes, senderPubBytes: ByteArray, senderAci: String): ByteArray =
        SignalCryptoClient.testCreateSenderCertificate(
            trustPriv32 = trustKey.privateKey,
            keyId = 1,
            senderUuid = senderAci,
            senderE164 = null,
            senderDeviceId = 1,
            senderPub33 = senderPubBytes,
            expirationMs = FIXED_CERT_EXPIRY_MS,
        )
}
