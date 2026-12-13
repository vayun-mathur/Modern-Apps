package com.vayunmathur.email.platform

import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException

/**
 * Runs one best-effort startup step without letting its failure kill the
 * process (GitHub #939).
 *
 * Every deferred startup step launched from `MainActivity` once `hasLoaded`
 * resolves — wear sync, widget previews (an Android 15+ only WorkManager
 * enqueue), hourly-sync / outbox scheduling, the IMAP IDLE foreground service,
 * and the one-time backfills — is fire-and-forget background work that must
 * never gate or crash the first screen.
 *
 * Each step runs in isolation: a failure is logged and reported as `false`,
 * and the remaining steps still run. [CancellationException] is the one
 * exception rethrown — it means the owning scope is going away, not that the
 * step failed.
 */
object StartupGuard {

    private const val TAG = "EmailStartup"

    /** Runs [step] in isolation; returns false (and logs) if it threw. */
    suspend fun runStep(name: String, step: suspend () -> Unit): Boolean {
        return try {
            step()
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Log.status(TAG, "Startup step '$name' failed; continuing without it", failure)
            false
        }
    }
}
