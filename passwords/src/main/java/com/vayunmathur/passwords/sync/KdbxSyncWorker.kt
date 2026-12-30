package com.vayunmathur.passwords.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.vayunmathur.library.log.Log
import com.vayunmathur.passwords.data.PasswordRepository
import com.vayunmathur.passwords.data.VaultLockedException
import com.vayunmathur.passwords.data.VaultSession
import kotlinx.coroutines.CancellationException

/** Drives the kdbx sync from WorkManager: periodically, on app open, and after local edits. */
class KdbxSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        // Background periodic work cannot decrypt a locked vault; sync runs automatically on
        // biometric unlock in MainActivity and after edits/autofill saves while unlocked.
        if (!VaultSession.isUnlocked) return Result.success()

        return try {
            val repository = PasswordRepository.get(applicationContext)
            when (val result = runKdbxSync(applicationContext, repository)) {
                is KdbxSyncResult.Success, KdbxSyncResult.NotConfigured -> Result.success()
                is KdbxSyncResult.Quarantined -> {
                    // Ambiguous foreign absence: hold for explicit user review.
                    // Failure (not retry) so WorkManager does not hammer the
                    // file; the user resolves it from the settings screen.
                    Log.status(TAG, "KDBX quarantined: ${result.count} ids ambiguous")
                    Result.failure()
                }
                KdbxSyncResult.WrongPassword, KdbxSyncResult.VerifyFailed -> Result.failure()
                KdbxSyncResult.FileMissing, is KdbxSyncResult.Error -> Result.retry()
            }
        } catch (expected: CancellationException) {
            throw expected
        } catch (expected: VaultLockedException) {
            Log.dev(TAG, "Vault locked during KDBX sync; skipping", expected)
            Result.success()
        } catch (expected: Exception) {
            Log.error(TAG, "KDBX sync worker failed; retrying", expected)
            Result.retry()
        }
    }

    /** Shared constants and helpers for KdbxSyncWorker. */
    companion object {
        private const val TAG = "KdbxSyncWorker"
    }
}
