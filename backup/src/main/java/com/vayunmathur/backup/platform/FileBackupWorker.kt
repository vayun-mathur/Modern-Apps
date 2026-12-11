package com.vayunmathur.backup.platform

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.vayunmathur.backup.data.BackendType
import com.vayunmathur.backup.data.BackupConfig
import com.vayunmathur.backup.data.backend.BackendFactory
import com.vayunmathur.backup.data.backend.BackupRepository
import com.vayunmathur.backup.data.files.FileBackupManager
import com.vayunmathur.backup.domain.crypto.Crypto
import com.vayunmathur.backup.platform.crypto.KeyManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.util.concurrent.TimeUnit

/**
 * Periodic encrypted file/media backup, scheduled through WorkManager.
 * No-ops unless a backend is configured, a master key exists, and file backup is
 * enabled in [BackupConfig]. Local SAF schedules run offline ([NetworkType.NOT_REQUIRED]);
 * WebDAV schedules require connectivity ([NetworkType.CONNECTED]).
 */
class FileBackupWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        runCatching {
            val config = BackupConfig(applicationContext)
            val settings = config.settings.first()
            if (!settings.fileBackupEnabled) return@runCatching
            val backend = BackendFactory.create(applicationContext, settings) ?: return@runCatching
            val keyManager = KeyManager(applicationContext)
            if (!keyManager.hasMasterKey()) return@runCatching

            val repo = BackupRepository(backend, Crypto(keyManager.getMasterKey()))
            FileBackupManager(applicationContext, repo).backupAll()
            config.setLastRun(System.currentTimeMillis())
        }.fold(
            onSuccess = { Result.success() },
            onFailure = { err ->
                when (err) {
                    is CancellationException -> throw err
                    // Wrong recovery key, corrupt keystore entry, or revoked SAF grant
                    // cannot heal by retrying in a loop; fail until the user intervenes.
                    is GeneralSecurityException,
                    is SecurityException,
                    is IllegalArgumentException,
                    -> Result.failure()
                    else -> Result.retry()
                }
            },
        )
    }

    /** Work name and scheduling entry points for [FileBackupWorker]. */
    companion object {
        const val WORK_NAME = "backup_file_backup"
        private const val LEGACY_PERIODIC_NAME = "${WORK_NAME}_periodic"
        private const val LEGACY_IMMEDIATE_NAME = "${WORK_NAME}_immediate"
        private const val INTERVAL_HOURS = 24L

        fun schedule(context: Context, backendType: BackendType = BackendType.SAF) {
            val workManager = WorkManager.getInstance(context)
            val networkType = if (backendType == BackendType.WEBDAV) {
                NetworkType.CONNECTED
            } else {
                NetworkType.NOT_REQUIRED
            }
            val request = PeriodicWorkRequestBuilder<FileBackupWorker>(INTERVAL_HOURS, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(networkType).build())
                .build()
            workManager.cancelUniqueWork(LEGACY_PERIODIC_NAME)
            workManager.cancelUniqueWork(LEGACY_IMMEDIATE_NAME)
            workManager.enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }

        fun cancel(context: Context) {
            val workManager = WorkManager.getInstance(context)
            workManager.cancelUniqueWork(WORK_NAME)
            workManager.cancelUniqueWork(LEGACY_PERIODIC_NAME)
            workManager.cancelUniqueWork(LEGACY_IMMEDIATE_NAME)
        }
    }
}
