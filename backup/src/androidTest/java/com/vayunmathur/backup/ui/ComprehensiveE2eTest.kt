package com.vayunmathur.backup.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.backup.data.BackendType
import com.vayunmathur.backup.domain.crypto.Bip39
import com.vayunmathur.backup.platform.crypto.KeyManager
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/**
 * Comprehensive UI E2E suite covering every user action and state in `:backup`:
 * - Empty onboarding state, recovery-code generation, unconfirmed abandon/switch, confirm
 * - Restore-existing recovery code validation (empty, short, bad checksum, valid mixed-case)
 * - Destination configuration (SAF folder picker cancel, WebDAV blank/invalid/valid/trimming)
 * - Seeded Dashboard states (SAF with history `lastRun > 0`, SAF fallback label, WebDAV)
 * - Category & schedule toggles (`App data`, `Photos, videos & audio`), WorkManager schedule,
 *   and persistence across activity relaunch
 * - Changing destination on Dashboard (valid + invalid URL error preserving active config)
 * - Manual `Back up files now` & `Restore files` offline error handling and UI recovery
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    private val harness = BackupTestHarness()

    @Before
    fun setUp() {
        harness.resetAppState()
    }

    @After
    fun tearDown() {
        harness.resetAppState()
    }

    @Test
    fun onboarding_emptyState_andUnconfirmedRecoveryCode_notPersisted() {
        harness.launchMainActivity()
        harness.waitText("Set up Backup")
        harness.waitText("Save your 12-word recovery code to restore backups.")
        harness.waitText("Backup destination")
        harness.waitText("No destination selected")
        harness.waitText("Choose folder")
        harness.waitText("Or WebDAV / Nextcloud")
        assertFalse("Save WebDAV must be disabled when URL is blank", harness.isButtonEnabled("Save WebDAV"))

        harness.scrollToText("Recovery code")
        harness.waitText("New backup")
        harness.waitText("Restore existing")
        harness.clickText("Generate recovery code")

        val words = harness.parseNumberedRecoveryWords()
        assertTrue("generated 12 words must be a valid BIP-39 mnemonic", Bip39.isValid(words))
        harness.scrollToText("I saved my code")

        // Switching to Restore mode without confirming must never persist a master key.
        harness.clickText("Restore existing")
        harness.scrollToText("12-word recovery code")
        assertFalse(
            "Restore with code must be disabled when input is blank",
            harness.isButtonEnabled("Restore with code"),
        )
        assertFalse(
            "unconfirmed generated code must not be stored in KeyManager",
            KeyManager(harness.targetContext).hasMasterKey(),
        )

        // Switching back to New backup keeps the generated code visible until confirmed.
        harness.clickText("New backup")
        harness.scrollToText("I saved my code")
        assertEquals(words, harness.parseNumberedRecoveryWords())

        // Relaunching without confirming stays on Onboarding with no stored key.
        harness.finishAllActivities()
        harness.launchMainActivity()
        harness.waitText("Set up Backup")
        assertFalse(KeyManager(harness.targetContext).hasMasterKey())
    }

    @Test
    fun onboarding_webDavValidation_andPartialDestinationPersists() {
        harness.launchMainActivity()
        harness.waitText("Set up Backup")
        assertFalse("Save WebDAV must start disabled", harness.isButtonEnabled("Save WebDAV"))

        // Invalid scheme is rejected and leaves destination unconfigured.
        harness.fillLabeledField("WebDAV URL", "ftp://dav.example.invalid/backup")
        assertTrue("Save WebDAV must enable when URL is non-blank", harness.isButtonEnabled("Save WebDAV"))
        harness.clickText("Save WebDAV")
        harness.scrollToTop()
        harness.waitText("Use an http:// or https:// URL")
        harness.waitText("No destination selected")
        assertFalse(harness.readSettings().isConfigured)

        // Scheme-less host is also rejected.
        harness.fillLabeledField("WebDAV URL", "not-a-valid-url")
        harness.clickText("Save WebDAV")
        harness.scrollToTop()
        harness.waitText("Use an http:// or https:// URL")

        // Valid URL + credentials with padding whitespace are trimmed and saved.
        harness.fillLabeledField("WebDAV URL", "  ${BackupTestHarness.TEST_WEBDAV_URL}  ")
        harness.fillLabeledField("Username", "  ${BackupTestHarness.TEST_WEBDAV_USER}  ")
        harness.fillLabeledField("Password", BackupTestHarness.TEST_WEBDAV_PASS)
        harness.clickText("Save WebDAV")

        val persisted =
            harness.waitForSettings("WebDAV settings persisted") {
                it.backendType == BackendType.WEBDAV && it.webdavUrl == BackupTestHarness.TEST_WEBDAV_URL
            }
        assertEquals(BackupTestHarness.TEST_WEBDAV_USER, persisted.webdavUser)
        assertEquals(BackupTestHarness.TEST_WEBDAV_PASS, persisted.webdavPassword)

        harness.scrollToTop()
        harness.waitText("WebDAV destination saved")
        harness.waitText("WebDAV: ${BackupTestHarness.TEST_WEBDAV_URL}")
        // Destination alone (without recovery key) must remain on Onboarding.
        harness.waitText("Set up Backup")
        harness.assertTextAbsent("What to back up")
    }

    @Test
    fun onboarding_chooseFolder_cancelReturnsCleanly() {
        harness.launchMainActivity()
        harness.waitText("Set up Backup")
        harness.exerciseChooseFolderCancel("Set up Backup")
        harness.scrollToTop()
        harness.waitText("No destination selected")
        assertEquals(BackendType.NONE, harness.readSettings().backendType)
    }

    @Test
    fun onboarding_restoreCodeValidation_andValidRestoreAdvancesToDashboard() {
        // Seed destination only so confirming a valid restore code completes onboarding.
        harness.runSeedDestinationOnly()
        harness.launchMainActivity()
        harness.waitText("Set up Backup")
        harness.waitText("WebDAV: ${BackupTestHarness.TEST_WEBDAV_URL}")

        harness.clickText("Restore existing")
        harness.scrollToText("12-word recovery code")
        assertFalse(
            "Restore with code must be disabled when blank",
            harness.isButtonEnabled("Restore with code"),
        )

        // Too-few words rejected.
        harness.fillLabeledField("12-word recovery code", "abandon ability able")
        assertTrue(harness.isButtonEnabled("Restore with code"))
        harness.clickText("Restore with code")
        harness.scrollToTop()
        harness.waitText("Invalid 12-word recovery code")
        assertFalse(KeyManager(harness.targetContext).hasMasterKey())

        // Switching mode chips dismisses the error banner.
        harness.clickText("New backup")
        harness.scrollToTop()
        harness.assertTextAbsent("Invalid 12-word recovery code")
        harness.clickText("Restore existing")

        // 12 wordlist words with an invalid checksum are rejected.
        harness.fillLabeledField("12-word recovery code", BackupTestHarness.INVALID_CHECKSUM_MNEMONIC)
        harness.clickText("Restore with code")
        harness.scrollToTop()
        harness.waitText("Invalid 12-word recovery code")
        assertFalse(KeyManager(harness.targetContext).hasMasterKey())

        // Valid 12-word mnemonic (mixed case + surrounding whitespace) succeeds and opens Dashboard.
        harness.fillLabeledField("12-word recovery code", BackupTestHarness.VALID_MNEMONIC_MIXED_CASE)
        harness.clickText("Restore with code")

        harness.waitText("Status")
        harness.waitText("What to back up")
        harness.assertTextAbsent("Set up Backup")
        assertTrue(KeyManager(harness.targetContext).hasMasterKey())

        val normalizedWords =
            BackupTestHarness.VALID_MNEMONIC_MIXED_CASE
                .trim()
                .lowercase(Locale.ROOT)
                .split(Regex("\\s+"))
        val expectedKey = KeyManager.deriveMasterKey(Bip39.mnemonicToSeed(normalizedWords))
        assertArrayEquals(expectedKey, KeyManager(harness.targetContext).getMasterKey())
    }

    @Test
    fun dashboard_seededSafWithHistory_showsFolderAndLastRun() {
        harness.seedOnboardedSaf(
            treeUri = BackupTestHarness.TEST_SAF_URI,
            lastRun = BackupTestHarness.FIXED_LAST_RUN_MILLIS,
        )
        harness.launchMainActivity()
        harness.waitText("Backup")
        harness.waitText("Status")
        harness.waitText("Folder: MyBackups")
        harness.waitTextContains("Last run: ")
        harness.assertTextAbsent("No backups yet")
        harness.scrollToText("What to back up")
        harness.scrollToText("Back up files now")
        harness.scrollToText("Restore files")
    }

    @Test
    fun dashboard_seededSafFallbackLabel_showsFolderSelected() {
        harness.seedOnboardedSaf(
            treeUri = BackupTestHarness.TEST_SAF_FALLBACK_URI,
            lastRun = 0L,
        )
        harness.launchMainActivity()
        harness.waitText("Backup")
        harness.waitText("Status")
        harness.waitText("Folder: selected")
        harness.waitText("No backups yet")
    }

    @Test
    fun dashboard_categoryAndScheduleToggles_persistAndManageWorkManager() {
        harness.seedOnboardedSaf(appBackupEnabled = false, fileBackupEnabled = false)
        harness.launchMainActivity()
        harness.waitText("Status")
        harness.scrollToText("What to back up")
        harness.waitText("Requires system install")
        harness.waitText("Daily encrypted backup")

        assertFalse("App data toggle should start off", harness.isToggleChecked("App data"))
        assertFalse(
            "Photos, videos & audio toggle should start off",
            harness.isToggleChecked("Photos, videos & audio"),
        )

        // Enable both toggles and verify persistence + WorkManager scheduling.
        harness.clickText("App data")
        harness.waitForSettings("appBackupEnabled=true") { it.appBackupEnabled }
        harness.waitUntil(description = "App data switch checked") {
            harness.isToggleChecked("App data")
        }

        harness.clickText("Photos, videos & audio")
        harness.waitForSettings("fileBackupEnabled=true") { it.fileBackupEnabled }
        harness.waitUntil(description = "Media backup switch checked") {
            harness.isToggleChecked("Photos, videos & audio")
        }
        harness.waitForWorkerScheduled(scheduled = true)

        // Relaunch MainActivity and verify both toggle states survive process/activity restart.
        harness.finishAllActivities()
        harness.launchMainActivity()
        harness.waitText("Status")
        assertTrue("App data toggle must persist ON across relaunch", harness.isToggleChecked("App data"))
        assertTrue(
            "Media backup toggle must persist ON across relaunch",
            harness.isToggleChecked("Photos, videos & audio"),
        )

        // Turn both off and verify WorkManager cancels the periodic schedule.
        harness.clickText("App data")
        harness.waitForSettings("appBackupEnabled=false") { !it.appBackupEnabled }
        harness.waitUntil(description = "App data switch unchecked") {
            !harness.isToggleChecked("App data")
        }

        harness.clickText("Photos, videos & audio")
        harness.waitForSettings("fileBackupEnabled=false") { !it.fileBackupEnabled }
        harness.waitUntil(description = "Media backup switch unchecked") {
            !harness.isToggleChecked("Photos, videos & audio")
        }
        harness.waitForWorkerScheduled(scheduled = false)
    }

    @Test
    fun dashboard_changeDestination_validatesAndUpdatesStatus() {
        harness.seedOnboardedWebDav(
            url = BackupTestHarness.TEST_WEBDAV_URL,
            user = BackupTestHarness.TEST_WEBDAV_USER,
            password = BackupTestHarness.TEST_WEBDAV_PASS,
            fileBackupEnabled = true,
        )
        harness.launchMainActivity()
        harness.waitText("Status")
        harness.waitText("WebDAV: ${BackupTestHarness.TEST_WEBDAV_URL}")

        // BackendSection pre-fills existing WebDAV URL and username.
        harness.scrollToText("Backup destination")
        harness.scrollToText(BackupTestHarness.TEST_WEBDAV_URL)
        harness.scrollToText(BackupTestHarness.TEST_WEBDAV_USER)

        // Invalid WebDAV URL reports error and keeps existing destination intact.
        harness.fillLabeledField("WebDAV URL", "ftp://invalid.example")
        harness.clickText("Save WebDAV")
        harness.scrollToTop()
        harness.waitText("Use an http:// or https:// URL")
        harness.waitText("WebDAV: ${BackupTestHarness.TEST_WEBDAV_URL}")
        assertEquals(BackupTestHarness.TEST_WEBDAV_URL, harness.readSettings().webdavUrl)

        // Valid new WebDAV URL updates Status, BackendSection, persisted config, and schedule.
        harness.fillLabeledField("WebDAV URL", BackupTestHarness.TEST_WEBDAV_URL_ALT)
        harness.fillLabeledField("Username", "bob")
        harness.fillLabeledField("Password", "new-secret")
        harness.clickText("Save WebDAV")

        val updated =
            harness.waitForSettings("updated WebDAV destination") {
                it.backendType == BackendType.WEBDAV && it.webdavUrl == BackupTestHarness.TEST_WEBDAV_URL_ALT
            }
        assertEquals("bob", updated.webdavUser)
        assertEquals("new-secret", updated.webdavPassword)
        harness.waitForWorkerScheduled(scheduled = true)

        harness.scrollToTop()
        harness.waitText("WebDAV destination saved")
        harness.waitText("WebDAV: ${BackupTestHarness.TEST_WEBDAV_URL_ALT}")

        // Choose folder cancel on Dashboard returns cleanly without altering the active destination.
        harness.exerciseChooseFolderCancel("Backup")
        harness.scrollToTop()
        harness.waitText("WebDAV: ${BackupTestHarness.TEST_WEBDAV_URL_ALT}")
    }

    @Test
    fun dashboard_backupNowAndRestoreFiles_unreachableDestinationRecoversCleanly() {
        harness.seedOnboardedWebDav(url = BackupTestHarness.TEST_UNREACHABLE_LOCAL_WEBDAV_URL)
        harness.launchMainActivity()
        harness.waitText("Status")

        // Trigger Back up files now against local closed port (instant offline error, no internet).
        harness.clickText("Back up files now")
        harness.waitUntil(description = "Back up files now finishes and re-enables actions") {
            harness.isButtonEnabled("Back up files now") && harness.isButtonEnabled("Restore files")
        }
        harness.scrollToTop()
        harness.assertTextAbsent("Backing up files…")
        assertEquals(harness.packageName, harness.device.currentPackageName)

        // Trigger Restore files against local closed port and verify clean UI recovery.
        harness.clickText("Restore files")
        harness.waitUntil(description = "Restore files finishes and re-enables actions") {
            harness.isButtonEnabled("Restore files") && harness.isButtonEnabled("Back up files now")
        }
        harness.scrollToTop()
        harness.assertTextAbsent("Restoring files…")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    private fun BackupTestHarness.runSeedDestinationOnly() {
        kotlinx.coroutines.runBlocking {
            com.vayunmathur.backup.data.BackupConfig(targetContext).setWebDavBackend(
                BackupTestHarness.TEST_WEBDAV_URL,
                BackupTestHarness.TEST_WEBDAV_USER,
                BackupTestHarness.TEST_WEBDAV_PASS,
            )
        }
    }
}
