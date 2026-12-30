package com.vayunmathur.passwords.data

import android.content.Context
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.GeneralSecurityException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VaultCryptoAndSessionTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: PasswordDatabase
    private lateinit var repo: PasswordRepository

    @Before fun setUp() {
        FakeAndroidKeyStore.install()
        VaultSession.resetForTest()
        PasswordRepository.resetTestInstance()
        db =
            Room
                .inMemoryDatabaseBuilder(ctx, PasswordDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        repo = PasswordRepository.createForTest(ctx, db)
        PasswordRepository.setTestInstance(repo)
    }

    @After fun tearDown() {
        PasswordRepository.resetTestInstance()
        VaultSession.resetForTest()
        db.close()
    }

    @Test fun passwordEncryptionRoundTripAndCiphertextPrefixes() {
        val dek = VaultCrypto.deriveDek("biometric-passphrase-001")
        assertEquals(VaultCrypto.DEK_BYTES, dek.size)

        val plain =
            Password(
                id = 7L,
                name = "GitHub",
                username = "octocat",
                email = "octo@example.com",
                password = "correct-horse-battery-staple",
                note = "recovery codes: 1234",
                totpSecret = "JBSWY3DPEHPK3PXP",
                websites = listOf("github.com", "gist.github.com"),
                syncId = "sync-pw-001",
                updatedAt = 1_700_000_000_001L,
            )
        val encrypted = VaultCrypto.encryptPassword(plain, dek)

        assertTrue(VaultCrypto.isEncryptedString(encrypted.username))
        assertTrue(VaultCrypto.isEncryptedString(encrypted.email))
        assertTrue(VaultCrypto.isEncryptedString(encrypted.password))
        assertTrue(VaultCrypto.isEncryptedString(encrypted.note))
        assertTrue(VaultCrypto.isEncryptedString(encrypted.totpSecret!!))
        assertFalse(encrypted.password.contains("correct-horse"))
        assertFalse(VaultCrypto.hasLegacyPlaintextPassword(encrypted))

        // Non-secret metadata remains untouched for locked autofill matching.
        assertEquals(plain.id, encrypted.id)
        assertEquals(plain.name, encrypted.name)
        assertEquals(plain.websites, encrypted.websites)
        assertEquals(plain.syncId, encrypted.syncId)
        assertEquals(plain.updatedAt, encrypted.updatedAt)

        // Fresh IVs ensure encrypting the same plaintext twice produces distinct ciphertexts.
        val encryptedAgain = VaultCrypto.encryptPassword(plain, dek)
        assertNotEquals(encrypted.password, encryptedAgain.password)

        assertEquals(plain, VaultCrypto.decryptPassword(encrypted, dek))
        assertEquals(plain, VaultCrypto.decryptPassword(encryptedAgain, dek))

        // Empty strings and null optional TOTP stay empty/null.
        val minimal =
            Password(
                id = 8L,
                name = "Empty",
                username = "",
                email = "",
                password = "",
                note = "",
                totpSecret = null,
                syncId = "sync-pw-002",
                updatedAt = 1_700_000_000_002L,
            )
        val encMinimal = VaultCrypto.encryptPassword(minimal, dek)
        assertEquals("", encMinimal.username)
        assertEquals("", encMinimal.password)
        assertNull(encMinimal.totpSecret)
        assertEquals(minimal, VaultCrypto.decryptPassword(encMinimal, dek))
    }

    @Test fun passkeyEncryptionRoundTripAndMav1Prefix() {
        val dek = VaultCrypto.deriveDek("biometric-passphrase-002")
        // PKCS#8 DER always begins with 0x30 (ASN.1 SEQUENCE), distinct from MAV1 (0x4D...).
        val pkcs8 = byteArrayOf(0x30, 0x41, 0x02, 0x01, 0x00, 0x11, 0x22, 0x33, 0x44)
        val plain =
            Passkey(
                id = 3L,
                rpId = "github.com",
                rpName = "GitHub",
                credentialId = "cred-abc-123",
                userId = "user-id-1",
                userName = "octocat",
                userDisplayName = "Octo Cat",
                privateKeyBytes = pkcs8,
                creationTime = 1_700_000_000_100L,
                lastUsedTime = 1_700_000_000_200L,
                signCount = 4,
                linkedPasswordSyncId = "sync-pw-001",
                syncId = "sync-pk-001",
                updatedAt = 1_700_000_000_300L,
            )
        val encrypted = VaultCrypto.encryptPasskey(plain, dek)

        assertTrue(VaultCrypto.isEncryptedBytes(encrypted.privateKeyBytes))
        assertEquals(0x4D.toByte(), encrypted.privateKeyBytes[0])
        assertEquals(0x41.toByte(), encrypted.privateKeyBytes[1])
        assertEquals(0x56.toByte(), encrypted.privateKeyBytes[2])
        assertEquals(0x31.toByte(), encrypted.privateKeyBytes[3])
        assertFalse(VaultCrypto.hasLegacyPlaintextPasskey(encrypted))
        assertEquals(plain.rpId, encrypted.rpId)
        assertEquals(plain.credentialId, encrypted.credentialId)
        assertEquals(plain.userName, encrypted.userName)

        val decrypted = VaultCrypto.decryptPasskey(encrypted, dek)
        assertEquals(plain, decrypted)
        assertContentEquals(pkcs8, decrypted.privateKeyBytes)

        // Empty privateKeyBytes stays empty.
        val emptyKey = plain.copy(privateKeyBytes = ByteArray(0))
        val encEmpty = VaultCrypto.encryptPasskey(emptyKey, dek)
        assertEquals(0, encEmpty.privateKeyBytes.size)
        assertEquals(emptyKey, VaultCrypto.decryptPasskey(encEmpty, dek))
    }

    @Test fun rawSqliteStoresOnlyCiphertextWhileAutofillIndexStaysReadableWhenLocked(): Unit =
        runBlocking {
            VaultSession.unlockFromPassphrase("biometric-passphrase-003")

            val pwId =
                repo.upsertPasswordRaw(
                    Password(
                        name = "Proton Mail",
                        username = "alice_secret_user",
                        email = "alice@proton.me",
                        password = "ultra-secret-password-99",
                        note = "private-note-xyz",
                        totpSecret = "SECRETBASE32TOTP",
                        websites = listOf("proton.me", "account.proton.me"),
                        syncId = "sync-proton-1",
                        updatedAt = 1_700_000_001_000L,
                    ),
                )
            val pkBytes = byteArrayOf(0x30, 0x20, 0x05, 0x06, 0x07, 0x08)
            repo.upsertPasskeyRaw(
                Passkey(
                    rpId = "proton.me",
                    rpName = "Proton",
                    credentialId = "cred-proton-1",
                    userId = "uid-proton",
                    userName = "alice@proton.me",
                    userDisplayName = "Alice",
                    privateKeyBytes = pkBytes,
                    creationTime = 1_700_000_001_000L,
                    lastUsedTime = 1_700_000_001_000L,
                    signCount = 1,
                    syncId = "sync-pk-proton-1",
                    updatedAt = 1_700_000_001_000L,
                ),
            )

            // Inspect RAW SQLite rows directly through DAOs: ZERO plaintext secrets on disk.
            val rawPw = db.passwordDao().getAll().single()
            assertEquals("Proton Mail", rawPw.name)
            assertEquals(listOf("proton.me", "account.proton.me"), rawPw.websites)
            assertTrue(rawPw.username.startsWith("v1:"))
            assertTrue(rawPw.email.startsWith("v1:"))
            assertTrue(rawPw.password.startsWith("v1:"))
            assertTrue(rawPw.note.startsWith("v1:"))
            val rawTotp = assertNotNull(rawPw.totpSecret)
            assertTrue(rawTotp.startsWith("v1:"))
            assertFalse(rawPw.username.contains("alice_secret_user"))
            assertFalse(rawPw.email.contains("alice@proton.me"))
            assertFalse(rawPw.password.contains("ultra-secret"))
            assertFalse(rawPw.note.contains("private-note"))
            assertFalse(rawTotp.contains("SECRETBASE32"))

            val rawPk = db.passkeyDao().getAll().single()
            assertEquals("proton.me", rawPk.rpId)
            assertTrue(VaultCrypto.isEncryptedBytes(rawPk.privateKeyBytes))
            assertFalse(rawPk.privateKeyBytes.contentEquals(pkBytes))

            // Lock vault: non-secret autofill index MUST remain readable; every secret read/write MUST fail.
            VaultSession.lock()
            assertFalse(VaultSession.isUnlocked)

            val index = repo.getAutofillIndex()
            assertEquals(1, index.size)
            assertEquals(pwId, index.single().id)
            assertEquals("Proton Mail", index.single().name)
            assertEquals(listOf("proton.me", "account.proton.me"), index.single().websites)

            assertFailsWith<VaultLockedException> { repo.getAllPasswords() }
            assertFailsWith<VaultLockedException> { repo.getPasswordById(pwId) }
            assertFailsWith<VaultLockedException> { repo.getPasswordBySyncId("sync-proton-1") }
            assertFailsWith<VaultLockedException> { repo.getPasswordsUpdatedSince(0L) }
            assertFailsWith<VaultLockedException> {
                repo.upsertPassword(
                    Password(name = "X", syncId = "sx", updatedAt = 1L),
                )
            }
            assertFailsWith<VaultLockedException> {
                repo.upsertPasswordRaw(
                    Password(name = "X", syncId = "sx", updatedAt = 1L),
                )
            }
            assertFailsWith<VaultLockedException> { repo.passwords.first() }
            assertFailsWith<VaultLockedException> { repo.getPasswordByIdFlow(pwId).first() }

            assertFailsWith<VaultLockedException> { repo.getAllPasskeys() }
            assertFailsWith<VaultLockedException> { repo.getPasskeyBySyncId("sync-pk-proton-1") }
            assertFailsWith<VaultLockedException> { repo.getPasskeysUpdatedSince(0L) }
            assertFailsWith<VaultLockedException> { repo.getPasskeysByRpId("proton.me") }
            assertFailsWith<VaultLockedException> { repo.getPasskeyByCredentialId("cred-proton-1") }
            assertFailsWith<VaultLockedException> {
                repo.upsertPasskey(
                    Passkey(rpId = "x.com", syncId = "spk", creationTime = 1L, lastUsedTime = 1L, updatedAt = 1L),
                )
            }
            assertFailsWith<VaultLockedException> {
                repo.upsertPasskeyRaw(
                    Passkey(rpId = "x.com", syncId = "spk", creationTime = 1L, lastUsedTime = 1L, updatedAt = 1L),
                )
            }
            assertFailsWith<VaultLockedException> { repo.passkeys.first() }
        }

    @Test fun tamperedCiphertextColumnSwapAndWrongDekFailClosed() {
        val dek = VaultCrypto.deriveDek("right-passphrase")
        val wrongDek = VaultCrypto.deriveDek("wrong-passphrase")

        val ct = VaultCrypto.encryptString("s3cret", dek, VaultCrypto.AAD_PASSWORD_PASSWORD)

        // Wrong DEK fails closed.
        assertFailsWith<GeneralSecurityException> {
            VaultCrypto.decryptString(ct, wrongDek, VaultCrypto.AAD_PASSWORD_PASSWORD)
        }
        // Column-swap AAD mismatch fails closed.
        assertFailsWith<GeneralSecurityException> {
            VaultCrypto.decryptString(ct, dek, VaultCrypto.AAD_PASSWORD_USERNAME)
        }
        // Tampered ciphertext bit fails closed.
        val decoded =
            java.util.Base64
                .getDecoder()
                .decode(ct.removePrefix("v1:"))
        decoded[decoded.lastIndex] = (decoded[decoded.lastIndex].toInt() xor 0x01).toByte()
        val tampered =
            "v1:" +
                java.util.Base64
                    .getEncoder()
                    .encodeToString(decoded)
        assertFailsWith<GeneralSecurityException> {
            VaultCrypto.decryptString(tampered, dek, VaultCrypto.AAD_PASSWORD_PASSWORD)
        }
        // Malformed / truncated prefixed strings fail closed.
        assertFailsWith<GeneralSecurityException> {
            VaultCrypto.decryptString("v1:%%%not-base64%%%", dek, VaultCrypto.AAD_PASSWORD_PASSWORD)
        }
        assertFailsWith<GeneralSecurityException> {
            VaultCrypto.decryptString(
                "v1:" +
                    java.util.Base64
                        .getEncoder()
                        .encodeToString(ByteArray(10)),
                dek,
                VaultCrypto.AAD_PASSWORD_PASSWORD,
            )
        }

        // Binary key blob: wrong DEK, AAD mismatch, tamper, truncation all fail closed.
        val encBytes = VaultCrypto.encryptBytes(byteArrayOf(0x30, 0x01, 0x02), dek, VaultCrypto.AAD_PASSKEY_PRIVATE_KEY)
        assertFailsWith<GeneralSecurityException> {
            VaultCrypto.decryptBytes(encBytes, wrongDek, VaultCrypto.AAD_PASSKEY_PRIVATE_KEY)
        }
        assertFailsWith<GeneralSecurityException> {
            VaultCrypto.decryptBytes(encBytes, dek, "passkey:wrongColumn")
        }
        val tamperedBytes = encBytes.copyOf()
        tamperedBytes[tamperedBytes.lastIndex] = (tamperedBytes[tamperedBytes.lastIndex].toInt() xor 0xFF).toByte()
        assertFailsWith<GeneralSecurityException> {
            VaultCrypto.decryptBytes(tamperedBytes, dek, VaultCrypto.AAD_PASSKEY_PRIVATE_KEY)
        }
        assertFailsWith<GeneralSecurityException> {
            VaultCrypto.decryptBytes(
                byteArrayOf(0x4D, 0x41, 0x56, 0x31, 0x00, 0x01),
                dek,
                VaultCrypto.AAD_PASSKEY_PRIVATE_KEY,
            )
        }
    }

    @Test fun legacyPlaintextMigrationEncryptsInPlaceAndPreservesUpdatedAt() =
        runBlocking {
            val originalPwTime = 1_700_000_123_456L
            val originalPkTime = 1_700_000_654_321L
            val legacyPkBytes = byteArrayOf(0x30, 0x39, 0x02, 0x01, 0x00, 0x55)

            val legacyPw =
                Password(
                    name = "Legacy Bank",
                    username = "legacy_user",
                    email = "legacy@bank.example",
                    password = "legacy_plaintext_pw",
                    note = "legacy_note",
                    totpSecret = "LEGACYOTP",
                    websites = listOf("bank.example"),
                    syncId = "sync-legacy-pw",
                    updatedAt = originalPwTime,
                )
            val legacyPk =
                Passkey(
                    rpId = "bank.example",
                    rpName = "Legacy Bank",
                    credentialId = "legacy-cred",
                    userId = "uid-legacy",
                    userName = "legacy_user",
                    userDisplayName = "Legacy User",
                    privateKeyBytes = legacyPkBytes,
                    creationTime = originalPkTime,
                    lastUsedTime = originalPkTime,
                    signCount = 2,
                    syncId = "sync-legacy-pk",
                    updatedAt = originalPkTime,
                )

            db.passwordDao().upsertRaw(legacyPw)
            db.passkeyDao().upsertRaw(legacyPk)

            assertTrue(VaultCrypto.hasLegacyPlaintextPassword(db.passwordDao().getAll().single()))
            assertTrue(VaultCrypto.hasLegacyPlaintextPasskey(db.passkeyDao().getAll().single()))

            VaultSession.unlockFromPassphrase("migration-passphrase")
            repo.migrateLegacyPlaintextIfNeeded()

            val rawPwAfter = db.passwordDao().getAll().single()
            val rawPkAfter = db.passkeyDao().getAll().single()
            assertFalse(VaultCrypto.hasLegacyPlaintextPassword(rawPwAfter))
            assertFalse(VaultCrypto.hasLegacyPlaintextPasskey(rawPkAfter))
            assertEquals(originalPwTime, rawPwAfter.updatedAt)
            assertEquals(originalPkTime, rawPkAfter.updatedAt)

            // Decrypted reads match original plaintext verbatim.
            val decryptedPw = repo.getPasswordBySyncId("sync-legacy-pw")!!
            assertEquals("legacy_user", decryptedPw.username)
            assertEquals("legacy@bank.example", decryptedPw.email)
            assertEquals("legacy_plaintext_pw", decryptedPw.password)
            assertEquals("legacy_note", decryptedPw.note)
            assertEquals("LEGACYOTP", decryptedPw.totpSecret)
            assertEquals(originalPwTime, decryptedPw.updatedAt)

            val decryptedPk = repo.getPasskeyBySyncId("sync-legacy-pk")!!
            assertContentEquals(legacyPkBytes, decryptedPk.privateKeyBytes)
            assertEquals(originalPkTime, decryptedPk.updatedAt)
        }

    @Test fun vaultSessionExpirationZeroesAndLocksDekDeterministically() {
        var nowMs = 10_000L
        VaultSession.clockMs = { nowMs }
        VaultSession.timeoutMs = 300_000L

        assertFalse(VaultSession.isUnlocked)
        assertFalse(VaultSession.unlockedFlow.value)
        assertNull(VaultSession.getDekOrNull())

        VaultSession.unlockFromPassphrase("timed-passphrase")
        assertTrue(VaultSession.isUnlocked)
        assertTrue(VaultSession.unlockedFlow.value)
        assertNotNull(VaultSession.getDekOrNull())

        nowMs += 299_999L
        assertTrue(VaultSession.isUnlocked)
        assertNotNull(VaultSession.getDekOrNull())

        nowMs += 1L
        assertFalse(VaultSession.isUnlocked)
        assertFalse(VaultSession.unlockedFlow.value)
        assertNull(VaultSession.getDekOrNull())
        assertFailsWith<VaultLockedException> { VaultSession.requireDek() }
    }

    @Test fun biometricUnlockNeverMirrorsToDbNoAuthKey() =
        runBlocking {
            val noAuthHelper = DatabaseHelper(ctx)
            assertFalse(noAuthHelper.isKeyGenerated())

            VaultSession.unlockFromPassphrase("biometric-only-passphrase")
            repo.upsertPasswordRaw(
                Password(
                    name = "NoMirror",
                    username = "u",
                    password = "p",
                    websites = listOf("example.com"),
                    syncId = "sync-nomirror",
                    updatedAt = 1_700_000_009_000L,
                ),
            )
            assertEquals(1, repo.getAllPasswords().size)
            assertFalse(noAuthHelper.isKeyGenerated())
        }
}
