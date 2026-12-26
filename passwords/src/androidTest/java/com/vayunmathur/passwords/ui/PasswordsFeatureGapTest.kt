package com.vayunmathur.passwords.ui

import android.app.Application
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.passwords.data.PASSKEY_LINK_DETACHED
import com.vayunmathur.passwords.data.PasswordRepository
import com.vayunmathur.passwords.data.SyncSnapshot
import com.vayunmathur.passwords.domain.ImportSource
import com.vayunmathur.passwords.platform.KdbxBackupFormat
import com.vayunmathur.passwords.platform.PasswordsViewModel
import com.vayunmathur.passwords.sync.KdbxDocument
import com.vayunmathur.passwords.sync.KdbxSyncEngine
import com.vayunmathur.passwords.sync.KdbxSyncResult
import com.vayunmathur.passwords.sync.KdbxSyncSettings
import com.vayunmathur.passwords.sync.NativeKdbxCodec
import com.vayunmathur.passwords.sync.prepareNewKdbxFile
import com.vayunmathur.passwords.util.KdbxNative
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * On-device data-layer and native-engine E2E coverage for Passwords:
 * - Encrypted SQLCipher Room CRUD across passwords, passkeys, and sync snapshots
 *   using deterministic fixtures (via the non-auth keystore mirror).
 * - Native Rust KDBX export/import round-trip ([KdbxBackupFormat] + [KdbxNative])
 *   preserving passkey links and rejecting wrong passwords or corrupt blobs.
 * - Bidirectional [KdbxSyncEngine] push, pull, delete tombstone, quarantine on
 *   ambiguous foreign absence, and [prepareNewKdbxFile] reset.
 * - Real file-backed CSV import ([ImportSource.BITWARDEN] & [ImportSource.PROTON_PASS]).
 */
@RunWith(AndroidJUnit4::class)
class PasswordsFeatureGapTest {
    @Before
    fun setUp() {
        PasswordsE2eHarness.resetVaultAndSettings()
    }

    @After
    fun tearDown() {
        PasswordsE2eHarness.resetVaultAndSettings()
    }

    @Test
    fun vaultRepository_encryptedCrud_passwordsPasskeysAndSnapshots() {
        val repo = PasswordRepository.get(PasswordsE2eHarness.targetContext)
        val pwSyncId = "e2e00000000000000000000000000301"
        val pkSyncId = "e2e00000000000000000000000000302"

        PasswordsE2eHarness.syncIo {
            repo.upsertPassword(PasswordsE2eHarness.samplePassword(syncId = pwSyncId))
            val createdPw = repo.getPasswordBySyncId(pwSyncId)
            assertNotNull("created password missing", createdPw)
            assertEquals("GitHub", createdPw!!.name)
            assertEquals(listOf("github.com", "https://gist.github.com"), createdPw.websites)

            repo.upsertPassword(createdPw.copy(username = "octocat-v2", note = "updated note"))
            val updatedPw = repo.getPasswordBySyncId(pwSyncId)
            assertEquals("octocat-v2", updatedPw?.username)
            assertEquals("updated note", updatedPw?.note)

            repo.upsertPasskey(
                PasswordsE2eHarness.samplePasskey(
                    linkedPasswordSyncId = pwSyncId,
                    syncId = pkSyncId,
                ),
            )
            val createdPk = repo.getPasskeyBySyncId(pkSyncId)
            assertNotNull("created passkey missing", createdPk)
            assertEquals(pwSyncId, createdPk!!.linkedPasswordSyncId)

            repo.snapshots.upsert(
                SyncSnapshot(
                    syncId = pwSyncId,
                    kind = SyncSnapshot.KIND_PASSWORD,
                    contentHash = "hash-fixed-001",
                    localUpdatedAt = PasswordsE2eHarness.FIXED_TIME_MS,
                    remoteModified = PasswordsE2eHarness.FIXED_TIME_MS,
                    lastSyncedAt = PasswordsE2eHarness.FIXED_TIME_MS,
                ),
            )
            assertEquals(1, repo.snapshots.getAll().size)

            repo.deletePasskeyBySyncId(pkSyncId)
            assertNull(repo.getPasskeyBySyncId(pkSyncId))
            repo.deletePasswordBySyncId(pwSyncId)
            assertNull(repo.getPasswordBySyncId(pwSyncId))
            repo.snapshots.deleteBySyncId(pwSyncId)
            assertTrue(repo.snapshots.getAll().isEmpty())
        }
    }

    @Test
    fun kdbxBackupFormat_nativeExportImportRoundTrip_andRejectsWrongPasswordOrCorruptBytes() {
        assertTrue("native Rust KDBX library must load on device", KdbxNative.available)
        val ctx = PasswordsE2eHarness.targetContext
        val repo = PasswordRepository.get(ctx)
        val format = KdbxBackupFormat(repo)

        val linkedPwSyncId = "e2e00000000000000000000000000401"
        val linkedPkSyncId = "e2e00000000000000000000000000402"
        val detachedPkSyncId = "e2e00000000000000000000000000403"

        val exportedBytes =
            PasswordsE2eHarness.syncIo {
                repo.upsertPassword(PasswordsE2eHarness.samplePassword(syncId = linkedPwSyncId))
                repo.upsertPasskey(
                    PasswordsE2eHarness.samplePasskey(
                        rpId = "sso.example.org",
                        rpName = "Linked Key",
                        credentialId = "cred_linked_01",
                        linkedPasswordSyncId = linkedPwSyncId,
                        syncId = linkedPkSyncId,
                    ),
                )
                repo.upsertPasskey(
                    PasswordsE2eHarness.samplePasskey(
                        rpId = "detached.example.org",
                        rpName = "Detached Key",
                        credentialId = "cred_detached_02",
                        linkedPasswordSyncId = PASSKEY_LINK_DETACHED,
                        syncId = detachedPkSyncId,
                    ),
                )
                val out = ByteArrayOutputStream()
                format.export(ctx, PasswordsE2eHarness.TEST_KDBX_PASSPHRASE, out)
                out.toByteArray()
            }
        assertTrue("exported KDBX payload must be non-empty", exportedBytes.isNotEmpty())

        // Clear local vault, reject wrong password & corrupt payload, then restore cleanly.
        PasswordsE2eHarness.syncIo {
            repo.deleteAllPasswords()
            repo.deleteAllPasskeys()

            val wrongPwFailure =
                runCatching {
                    format.import(ctx, "wrong-password", ByteArrayInputStream(exportedBytes))
                }
            assertTrue("wrong KDBX password must fail import", wrongPwFailure.isFailure)
            assertTrue("failed import must not insert rows", repo.getAllPasswords().isEmpty())

            val corruptFailure =
                runCatching {
                    format.import(
                        ctx,
                        PasswordsE2eHarness.TEST_KDBX_PASSPHRASE,
                        ByteArrayInputStream("not-a-kdbx-vault".toByteArray()),
                    )
                }
            assertTrue("corrupt KDBX payload must fail import", corruptFailure.isFailure)

            format.import(ctx, PasswordsE2eHarness.TEST_KDBX_PASSPHRASE, ByteArrayInputStream(exportedBytes))

            val restoredPasswords = repo.getAllPasswords()
            val restoredPasskeys = repo.getAllPasskeys()
            assertEquals(1, restoredPasswords.size)
            assertEquals(2, restoredPasskeys.size)
            val restoredPw = restoredPasswords.single()
            assertEquals("GitHub", restoredPw.name)
            assertEquals("Hunter2!Secret", restoredPw.password)
            assertEquals(PasswordsE2eHarness.TEST_TOTP_SECRET, restoredPw.totpSecret)
            assertEquals(listOf("github.com", "https://gist.github.com"), restoredPw.websites)

            val restoredLinkedPk = restoredPasskeys.first { it.rpName == "Linked Key" }
            assertEquals(
                "manual passkey link must remap to restored password syncId",
                restoredPw.syncId,
                restoredLinkedPk.linkedPasswordSyncId,
            )
            val restoredDetachedPk = restoredPasskeys.first { it.rpName == "Detached Key" }
            assertEquals(PASSKEY_LINK_DETACHED, restoredDetachedPk.linkedPasswordSyncId)
        }
    }

    @Test
    fun kdbxSyncEngine_nativePushPullDeleteTombstoneAndQuarantine() {
        assertTrue("native Rust KDBX library must load on device", KdbxNative.available)
        val ctx = PasswordsE2eHarness.targetContext
        val repo = PasswordRepository.get(ctx)
        val engine = KdbxSyncEngine(repo, NativeKdbxCodec)
        val doc = InMemoryKdbxDocument()
        val pw1SyncId = "e2e00000000000000000000000000501"
        val pw2SyncId = "e2e00000000000000000000000000502"

        PasswordsE2eHarness.syncIo {
            // 1) Initial push of two local entries into an empty KDBX document.
            repo.upsertPassword(PasswordsE2eHarness.samplePassword(name = "Alpha", syncId = pw1SyncId))
            repo.upsertPassword(PasswordsE2eHarness.samplePassword(name = "Beta", syncId = pw2SyncId))
            val pushResult = engine.sync(doc, PasswordsE2eHarness.TEST_KDBX_PASSPHRASE)
            assertTrue("expected Success on initial push, got $pushResult", pushResult is KdbxSyncResult.Success)
            assertEquals(2, (pushResult as KdbxSyncResult.Success).pushed)
            assertTrue(doc.bytes.isNotEmpty())

            // 2) Wrong vault password fails closed without touching local entries.
            val wrongPw = engine.sync(doc, "incorrect-vault-password")
            assertEquals(KdbxSyncResult.WrongPassword, wrongPw)
            assertEquals(2, repo.getAllPasswords().size)

            // 3) Local deletion writes an explicit tombstone on sync.
            repo.deletePasswordBySyncId(pw2SyncId)
            val deleteSync = engine.sync(doc, PasswordsE2eHarness.TEST_KDBX_PASSPHRASE)
            assertTrue("expected Success on delete sync, got $deleteSync", deleteSync is KdbxSyncResult.Success)
            assertEquals(1, (deleteSync as KdbxSyncResult.Success).deletedRemote)

            // 4) Ambiguous foreign absence (file truncated to empty) quarantines without deleting Alpha.
            doc.bytes = ByteArray(0)
            val quarantined = engine.sync(doc, PasswordsE2eHarness.TEST_KDBX_PASSPHRASE)
            assertTrue("expected Quarantined, got $quarantined", quarantined is KdbxSyncResult.Quarantined)
            assertNotNull("quarantine must not delete local entries", repo.getPasswordBySyncId(pw1SyncId))

            // 5) prepareNewKdbxFile clears baseline snapshots and quarantine so the new empty file syncs cleanly.
            KdbxSyncSettings.recordQuarantine(ctx, KdbxSyncSettings.QUARANTINE_FOREIGN_DELETE)
            prepareNewKdbxFile(ctx, repo, "content://e2e/fresh.kdbx")
            assertTrue(repo.snapshots.getAll().isEmpty())
            val freshPush = engine.sync(doc, PasswordsE2eHarness.TEST_KDBX_PASSPHRASE)
            assertTrue("expected Success after prepareNewKdbxFile, got $freshPush", freshPush is KdbxSyncResult.Success)
            assertEquals(1, (freshPush as KdbxSyncResult.Success).pushed)
        }
    }

    @Test
    fun csvImport_bitwardenAndProtonPass_persistsIntoEncryptedVault() {
        val ctx = PasswordsE2eHarness.targetContext
        val app = ctx.applicationContext as Application
        val repo = PasswordRepository.get(ctx)
        val vm = PasswordsViewModel(app, repo)

        val bitwardenCsv = File(ctx.cacheDir, "e2e-bitwarden.csv")
        val protonCsv = File(ctx.cacheDir, "e2e-proton.csv")
        try {
            bitwardenCsv.writeText(
                "\uFEFFname,login_username,login_password,login_uri,login_totp\n" +
                    "BW Entry,bwuser,bwpass123,https://bw.example.com," +
                    "otpauth://totp/BW?secret=${PasswordsE2eHarness.TEST_TOTP_SECRET}\n",
            )
            vm.importCsv(Uri.fromFile(bitwardenCsv), ImportSource.BITWARDEN)
            assertTrue(
                "Bitwarden CSV import never completed",
                PasswordsE2eHarness.waitUntil(PasswordsE2eHarness.CONTENT_TIMEOUT_MS) {
                    !vm.importing.value && vm.importMessage.value != null
                },
            )
            assertEquals("Imported 1 rows, skipped 0 rows", vm.importMessage.value)

            protonCsv.writeText(
                "name,url,email,username,password,note,totp,type\n" +
                    "Proton Login,\"https://a.example,https://b.example\",p@example.com,puser,ppass,hello,,login\n" +
                    "Deploy Key,,,,,ssh-ed25519,,sshKey\n",
            )
            vm.importCsv(Uri.fromFile(protonCsv), ImportSource.PROTON_PASS)
            assertTrue(
                "Proton Pass CSV import never completed",
                PasswordsE2eHarness.waitUntil(PasswordsE2eHarness.CONTENT_TIMEOUT_MS) {
                    !vm.importing.value && vm.importMessage.value == "Imported 2 rows, skipped 0 rows"
                },
            )

            val all = PasswordsE2eHarness.syncIo { repo.getAllPasswords() }
            assertEquals(3, all.size)
            val bw = all.first { it.name == "BW Entry" }
            assertEquals(PasswordsE2eHarness.TEST_TOTP_SECRET, bw.totpSecret)
            val proton = all.first { it.name == "Proton Login" }
            assertEquals(listOf("https://a.example", "https://b.example"), proton.websites)
            assertEquals("p@example.com", proton.email)
            assertEquals("hello", proton.note)
            assertTrue(all.any { it.name == "sshKey: Deploy Key" })
        } finally {
            bitwardenCsv.delete()
            protonCsv.delete()
        }
    }

    private class InMemoryKdbxDocument : KdbxDocument {
        var bytes: ByteArray = ByteArray(0)

        override fun read(): ByteArray = bytes

        override fun write(bytes: ByteArray) {
            this.bytes = bytes
        }
    }
}
