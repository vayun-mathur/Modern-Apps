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
import com.vayunmathur.communicate.service.SignalCryptoClient
import com.vayunmathur.communicate.service.SignalCryptoIsolatedService
import com.vayunmathur.communicate.service.SignalNetProcessClient
import com.vayunmathur.communicate.service.SignalNetProcessService
import com.vayunmathur.communicate.service.buildDecryptionErrorPlaintext
import com.vayunmathur.communicate.service.buildKyberPreKeyRecord
import com.vayunmathur.communicate.service.buildPreKeyRecord
import com.vayunmathur.communicate.service.buildSignedPreKeyRecord
import com.vayunmathur.communicate.service.deriveGroupSecretParams
import com.vayunmathur.communicate.service.parseSenderCertificate
import com.vayunmathur.communicate.service.signedPreKeyRecordPublicKey
import com.vayunmathur.communicate.service.zkBuildGroupAuth
import com.vayunmathur.communicate.service.zkDecryptGroupBlob
import com.vayunmathur.communicate.service.zkDecryptGroupUuid
import com.vayunmathur.communicate.service.zkEncryptGroupBlob
import com.vayunmathur.communicate.service.zkEncryptServiceId
import java.security.SecureRandom
import java.time.Instant
import java.util.Optional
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
import org.signal.libsignal.metadata.certificate.ServerCertificate
import org.signal.libsignal.protocol.IdentityKey
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.ServiceId
import org.signal.libsignal.protocol.UntrustedIdentityException
import org.signal.libsignal.protocol.ecc.ECKeyPair
import org.signal.libsignal.protocol.ecc.ECPrivateKey
import org.signal.libsignal.protocol.ecc.ECPublicKey
import org.signal.libsignal.zkgroup.ServerSecretParams
import org.signal.libsignal.zkgroup.auth.ServerZkAuthOperations

/**
 * Verifies real Binder `Parcel` + `IBinder.transact()` round-trips through
 * [SignalCryptoIsolatedService] (including [StoreCallbackBinder] <-> [BinderRawProtocolStore])
 * and [SignalNetProcessService].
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
        SignalCryptoClient.binderOverrideForTest = SignalCryptoIsolatedService.createBinderForTest()
        SignalNetProcessClient.binderOverrideForTest = SignalNetProcessService.createBinderForTest()
    }

    @AfterTest
    fun tearDown() {
        SignalCryptoClient.binderOverrideForTest = null
        SignalNetProcessClient.binderOverrideForTest = null
        dbA.close()
        dbB.close()
    }

    @Test
    fun keyGenSignVerifyRawBytesAndAlternateIdentity_roundTripOverBinder() {
        val id = SignalCryptoClient.generateIdentityKeyPair()
        assertEquals(33, id.publicKey.size)
        assertEquals(32, id.privateKey.size)

        val ec = SignalCryptoClient.generateEcKeyPair()
        val msg = "isolated-crypto-payload".toByteArray()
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
        val pniIkp = IdentityKeyPair(IdentityKey(pniPair.publicKey), ECPrivateKey(pniPair.privateKey))
        val altSig = pniIkp.signAlternateIdentity(IdentityKey(aciPair.publicKey))
        assertTrue(SignalCryptoClient.verifyAlternateIdentity(pniPair.publicKey, aciPair.publicKey, altSig))
        assertFalse(SignalCryptoClient.verifyAlternateIdentity(pniPair.publicKey, id.publicKey, altSig))
    }

    @Test
    fun safetyNumberAndGroupsV2ZkOps_roundTripOverBinder() {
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

        val serverSecret = ServerSecretParams.generate()
        val serverPub = serverSecret.publicParams.serialize()
        val cred = ServerZkAuthOperations(serverSecret).issueAuthCredentialWithPniZkc(
            SecureRandom(byteArrayOf(1, 2, 3, 4)),
            ServiceId.Aci.parseFromString(ALICE_ACI),
            ServiceId.Pni(UUID.fromString(ALICE_PNI_UUID)),
            Instant.ofEpochSecond(FIXED_REDEMPTION_SEC),
        ).serialize()
        val authz = SignalCryptoClient.zkBuildGroupAuth(
            serverPublicParams = serverPub,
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
    fun certParseDecryptionErrorAndRecords_roundTripOverBinder() {
        val trustKey = ECKeyPair.generate()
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
    fun twoPartyPqxdhRatchetGroupSealedAndUntrusted_roundTripOverStoreCallbackBinder() {
        val authA = SignalRegistrationKeys.generate("+14155550101").authScaffold.copy(aci = ALICE_ACI)
        val authB = SignalRegistrationKeys.generate("+14155550102").authScaffold.copy(aci = BOB_ACI)
        val alice = SignalE2E(dbA, authA)
        val bob = SignalE2E(dbB, authB)

        val bobBundle = buildBundleForPeer(bob, authB)
        alice.processPreKeyBundle(BOB_ACI, 1, bobBundle)
        assertTrue(alice.hasSession(BOB_ACI, 1))

        // 2-party PQXDH + Double Ratchet round-trip + DecryptionErrorMessage build over Binder
        val m1 = "hello-over-binder".toByteArray()
        val enc1 = alice.encryptDM(BOB_ACI, 1, m1)
        val errBody = SignalCryptoClient.buildDecryptionErrorPlaintext(
            originalContent = enc1.data,
            envelopeType = enc1.ciphertextType,
            timestamp = FIXED_TIME_MS,
            senderDevice = 1,
        )
        assertTrue(errBody.isNotEmpty())
        assertTrue(bob.decryptDM(ALICE_ACI, 1, isPreKey = true, ciphertext = enc1.data).contentEquals(m1))
        val m2 = "reply-over-binder".toByteArray()
        val enc2 = bob.encryptDM(ALICE_ACI, 1, m2)
        assertTrue(alice.decryptDM(BOB_ACI, 1, isPreKey = false, ciphertext = enc2.data).contentEquals(m2))

        // Group SenderKey round-trip
        val distId = UUID.fromString(DIST_UUID)
        val skdm = alice.createSenderKeyDistribution(distId)
        bob.processSenderKeyDistribution(ALICE_ACI, 1, skdm)
        val gEnc = alice.encryptGroup(distId, "group-over-binder".toByteArray())
        assertTrue(bob.decryptGroup(ALICE_ACI, 1, gEnc.data).contentEquals("group-over-binder".toByteArray()))

        // Sealed Sender encrypt + decrypt over established session
        val trustKey = ECKeyPair.generate()
        val aliceCert = issueCertBytes(trustKey, Base64.decode(authA.effectiveAciPublic(), Base64.NO_WRAP), ALICE_ACI)
        val sealedEnc = alice.sealedSenderEncryptBytes(BOB_ACI, 1, "sealed-over-binder".toByteArray(), aliceCert)
        val sealedDec = bob.sealedSenderDecryptResultBytes(
            sealedEnc.data,
            listOf(trustKey.publicKey.serialize()),
            timestampMs = FIXED_TIME_MS,
        )
        assertTrue(sealedDec.paddedMessage.contentEquals("sealed-over-binder".toByteArray()))
        assertEquals(ALICE_ACI, sealedDec.senderUuid)
        assertEquals(1, sealedDec.senderDeviceId)

        // UntrustedIdentityException propagation across Binder status code
        val wrongBob = SignalRegistrationKeys.generate("+14155550103").authScaffold.copy(aci = BOB_ACI)
        val wrongBundle = bobBundle.copy(
            identityKey = Base64.decode(wrongBob.effectiveAciPublic(), Base64.NO_WRAP),
        )
        val untrusted = assertFailsWith<UntrustedIdentityException> {
            alice.processPreKeyBundle(BOB_ACI, 1, wrongBundle)
        }
        assertEquals(BOB_ACI, untrusted.name)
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

    @Test
    fun netProcessServiceBinder_roundTripCheck() {
        assertEquals("signal_net_ok", SignalNetProcessClient.ping())
    }

    private fun issueCertBytes(trustKey: ECKeyPair, senderPubBytes: ByteArray, senderAci: String): ByteArray {
        val serverKey = ECKeyPair.generate()
        val serverCert = ServerCertificate(trustKey.privateKey, 1, serverKey.publicKey)
        return serverCert.issue(
            serverKey.privateKey,
            senderAci,
            Optional.empty(),
            1,
            ECPublicKey(senderPubBytes),
            FIXED_CERT_EXPIRY_MS,
        ).serialized
    }
}
