package com.vayunmathur.email.platform

import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.content.Context
import android.os.ParcelFileDescriptor
import com.vayunmathur.email.data.EmailBackupCodec
import com.vayunmathur.email.data.EmailBackupPayload
import com.vayunmathur.email.data.EmailRepository
import com.vayunmathur.email.data.EmailSettings
import com.vayunmathur.email.data.toBackupAccount
import com.vayunmathur.email.data.toRestoredAccount
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.BaseBackupAgent
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * Key/value (platform) backup for Email.
 *
 * Declaring this agent switches the app from Auto Backup file rules to
 * key/value backup, exactly as in weather: the raw SQLCipher `email-db`
 * is never copied (its passphrase is wrapped by the non-exportable
 * `db_no_auth_key`, so a restored file cannot be opened, and its rows
 * hold Keystore-sealed passwords). Instead the agent stages one
 * sanitized payload file — accounts, folders and blocked senders with
 * every secret field stripped by [toBackupAccount] — plus the
 * `email_settings` preferences, and [BaseBackupAgent] carries them in
 * its single backup entity. Messages, drafts and the outbox are mail
 * content and are deliberately not backed up; they re-sync from the
 * server once the account is re-authenticated.
 *
 * On restore the payload is imported into the fresh (locally keyed)
 * database with empty credential fields, so accounts are present on
 * first launch and prompt for their app password instead of being
 * silently dropped or crashing sync with undecryptable secrets.
 */
class AppBackupAgent : BaseBackupAgent() {

    override val prefNames: List<String>
        get() = listOf(EmailSettings.PREFS_NAME)

    override val extraFiles: List<File>
        get() = listOf(backupFile(this))

    override fun onBackup(
        oldState: ParcelFileDescriptor?,
        data: BackupDataOutput?,
        newState: ParcelFileDescriptor?,
    ) {
        writeBackupPayload()
        super.onBackup(oldState, data, newState)
    }

    override fun onRestore(
        data: BackupDataInput?,
        appVersionCode: Int,
        newState: ParcelFileDescriptor?,
    ) {
        super.onRestore(data, appVersionCode, newState)
        importBackupPayload()
    }

    private fun writeBackupPayload() {
        try {
            val payload = runBlocking(Dispatchers.IO) {
                val repo = EmailRepository.get(this@AppBackupAgent)
                val db = repo.getDatabase()
                val accounts = db.accountDao().getAccounts()
                EmailBackupPayload(
                    accounts = accounts.map { it.toBackupAccount() },
                    folders = accounts.flatMap { account ->
                        db.accountDao().getFoldersFlow(account.email).first()
                    },
                    blockedSenders = db.accountDao().getBlockedSendersFlow().first()
                        .map { it.address },
                )
            }
            val file = backupFile(this)
            file.parentFile?.mkdirs()
            file.writeText(EmailBackupCodec.encode(payload))
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            // A database that will not open must not fail the whole
            // backup: stage no payload and let preferences still carry.
            Log.status(TAG, "Backup payload skipped; database unavailable", failure)
            backupFile(this).delete()
        }
    }

    private fun importBackupPayload() {
        val file = backupFile(this)
        if (!file.exists()) return
        try {
            val payload = EmailBackupCodec.decode(file.readText()) ?: return
            runBlocking(Dispatchers.IO) {
                val dao = EmailRepository.get(this@AppBackupAgent).getDatabase().accountDao()
                payload.accounts.forEach { dao.insertAccount(it.toRestoredAccount()) }
                if (payload.folders.isNotEmpty()) dao.insertFolders(payload.folders)
                payload.blockedSenders.forEach {
                    dao.insertBlockedSender(com.vayunmathur.email.data.BlockedSender(it))
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Log.status(TAG, "Restored accounts import failed", failure)
        } finally {
            // The staging file has served its purpose; live state is in
            // the database now. Deleting also keeps it out of any later
            // file-based transfer.
            file.delete()
        }
    }

    companion object {
        private const val TAG = "EmailBackupAgent"

        /** Staging file for the sanitized payload, under files/ (never file-backed-up raw). */
        fun backupFile(context: Context): File =
            File(context.filesDir, "email_backup/accounts.json")
    }
}
