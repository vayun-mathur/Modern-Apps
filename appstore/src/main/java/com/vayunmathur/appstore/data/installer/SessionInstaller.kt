package com.vayunmathur.appstore.data.installer
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import androidx.core.app.ActivityCompat
import com.vayunmathur.appstore.data.security.InstallRequirement
import com.vayunmathur.appstore.data.security.InstallVerifier
import com.vayunmathur.appstore.data.security.VerificationResult
import com.vayunmathur.appstore.platform.reason
import com.vayunmathur.library.log.Log
import java.io.File

/**
 * Installer for single + split APKs via PackageInstaller.
 *
 * [requirement] is mandatory rather than defaulted: every install path has to state what
 * it expects of the bytes, so a new caller cannot accidentally inherit "check nothing".
 * Verification runs before the session is created, so rejected bytes are never written
 * into a PackageInstaller session at all.
 */
class SessionInstaller(
    private val context: Context,
) {
    /** Holds the logging tag for the session-based installer. */
    companion object {
        private const val TAG = "SessionInstaller"
    }

    /**
     * Outcome of an install attempt, including why it was refused.
     *
     * [transientFailure] is true when the install failed due to a download, network, or
     * dispenser error rather than a security/compatibility verification block.
     */
    data class Outcome(
        val started: Boolean,
        val verification: VerificationResult,
        val transientFailure: Boolean = false,
    )

    suspend fun installSplits(
        packageName: String,
        files: List<File>,
        requirement: InstallRequirement,
        totalSize: Long = -1L,
        unarchiveId: Int? = null,
    ): Outcome {
        if (files.isEmpty()) {
            Log.status(TAG, "No files to install for $packageName")
            return Outcome(false, VerificationResult.Rejected("nothing was downloaded"))
        }

        val verification = InstallVerifier.verify(context, files, requirement)
        if (verification is VerificationResult.Rejected) {
            Log.error(TAG, "Refusing to install $packageName: ${verification.reason}")
            files.forEach { runCatching { it.delete() } }
            return Outcome(false, verification)
        }

        val started = commit(packageName, files, totalSize, unarchiveId)
        return Outcome(started, verification)
    }

    private fun isInstalled(packageName: String): Boolean =
        runCatching {
            context.packageManager.getPackageInfo(packageName, 0)
        }.isSuccess

    /**
     * Whether the OS actually granted the privileged INSTALL_PACKAGES permission
     * declared in the manifest.
     *
     * MAOS grants it to the store as a privileged app, enabling silent installs.
     * Stock Android (sideloaded or regular user install) never grants it, so this
     * returns false there and every install keeps the user-confirmed flow. Public
     * API check only; never throws.
     */
    private fun hasSilentInstallPermission(): Boolean =
        runCatching {
            ActivityCompat.checkSelfPermission(
                context,
                android.Manifest.permission.INSTALL_PACKAGES,
            ) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

    private fun commit(
        packageName: String,
        files: List<File>,
        totalSize: Long,
        unarchiveId: Int? = null,
    ): Boolean {
        val computedSize = if (totalSize > 0) totalSize else files.sumOf { it.length() }
        return try {
            val pm = context.packageManager
            val installer = pm.packageInstaller

            // Abandon any of our own still-pending sessions for this package before opening a
            // new one. A previous attempt the user dismissed at the system prompt (or one that
            // failed after the session was created) leaves a pending session, and committing a
            // second session for the same package makes PackageManager reject it with
            // INSTALL_FAILED_DUPLICATE_PACKAGE ("Duplicate package ... in pending install
            // requests"). Multi-split installs (e.g. Accrescent) hit this most, being slower.
            abandonPendingSessions(installer, packageName)

            val params = sessionParams(computedSize, packageName, unarchiveId)

            val sessionId = installer.createSession(params)
            val session =
                try {
                    installer.openSession(sessionId)
                } catch (expected: Exception) {
                    runCatching { installer.abandonSession(sessionId) }
                    throw expected
                }

            try {
                writeFiles(session, files)
                commitSession(session, sessionId)
            } catch (expected: java.io.IOException) {
                Log.error(TAG, "Write/commit failed for $packageName: ${expected.message}", expected)
                abandonQuietly(session)
                return false
            } catch (expected: SecurityException) {
                // openWrite/fsync/commit can refuse with SecurityException, not just
                // IOException. Abandon and close so no pending session leaks.
                Log.error(TAG, "Write/commit failed for $packageName: ${expected.message}", expected)
                abandonQuietly(session)
                return false
            } catch (expected: IllegalStateException) {
                Log.error(TAG, "Write/commit failed for $packageName: ${expected.message}", expected)
                abandonQuietly(session)
                return false
            } catch (expected: IllegalArgumentException) {
                Log.error(TAG, "Write/commit failed for $packageName: ${expected.message}", expected)
                abandonQuietly(session)
                return false
            }

            Log.status(TAG, "Commit started for $packageName sessionId=$sessionId")
            true
        } catch (expected: SecurityException) {
            Log.error(TAG, "Install failed for $packageName: ${expected.message}", expected)
            false
        } catch (expected: java.io.IOException) {
            Log.error(TAG, "Install failed for $packageName: ${expected.message}", expected)
            false
        } catch (expected: IllegalStateException) {
            Log.error(TAG, "Install failed for $packageName: ${expected.message}", expected)
            false
        }
    }

    private fun abandonPendingSessions(
        installer: android.content.pm.PackageInstaller,
        packageName: String,
    ) {
        try {
            installer.mySessions
                .filter { it.appPackageName == packageName }
                .forEach {
                    try {
                        installer.abandonSession(it.sessionId)
                    } catch (expected: SecurityException) {
                        Log.status(TAG, "abandon ${it.sessionId}", expected)
                    }
                }
        } catch (expected: SecurityException) {
            Log.status(TAG, "list sessions", expected)
        }
    }

    private fun sessionParams(
        computedSize: Long,
        packageName: String,
        unarchiveId: Int? = null,
    ): PackageInstaller.SessionParams =
        PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            if (computedSize > 0) setSize(computedSize)
            setAppPackageName(packageName)
            // Unarchival (API 35+): stamping the session with the system's
            // unarchive id is what restores the archived user data on
            // commit instead of installing fresh. Gated, like every other
            // versioned call here, so older devices never touch the API.
            if (unarchiveId != null &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
            ) {
                setUnarchiveId(unarchiveId)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // API 34+. Below that the system fills the installer package
                // in from the calling UID anyway.
                setInstallerPackageName(context.packageName)
                setRequestUpdateOwnership(true)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                setPackageSource(PackageInstaller.PACKAGE_SOURCE_STORE)
            }
            // Silent install is only offered for updates: the OS honours
            // USER_ACTION_NOT_REQUIRED when this app is the target's update owner, and
            // a first-time install of a package owned by someone else would prompt
            // anyway. First installs keep the confirmation dialog unconditionally —
            // unless the OS granted the privileged INSTALL_PACKAGES permission (MAOS),
            // in which case silent commits are allowed for first installs too. The
            // permission check is what makes this degrade gracefully: stock Android
            // never grants it, so the flow there is byte-for-byte the old one.
            if (isInstalled(packageName) || hasSilentInstallPermission()) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            setInstallLocation(android.content.pm.PackageInfo.INSTALL_LOCATION_AUTO)
            setOriginatingUid(Process.myUid())
        }

    private fun writeFiles(
        session: PackageInstaller.Session,
        files: List<File>,
    ) {
        for (file in files) {
            val name = file.name
            session.openWrite(name, 0, file.length()).use { out ->
                file.inputStream().use { input ->
                    input.copyTo(out)
                }
                session.fsync(out)
            }
        }
    }

    private fun abandonQuietly(session: PackageInstaller.Session) {
        try {
            session.abandon()
        } catch (expected: SecurityException) {
            Log.status(TAG, "abandon session", expected)
        } catch (expected: IllegalStateException) {
            Log.status(TAG, "abandon session", expected)
        }
        runCatching { session.close() }
    }

    private fun commitSession(
        session: PackageInstaller.Session,
        sessionId: Int,
    ) {
        val intent =
            Intent(context, InstallStatusReceiver::class.java).apply {
                action = InstallStatusReceiver.ACTION_INSTALL_STATUS
            }
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        val pendingIntent =
            PendingIntent.getBroadcast(
                context,
                sessionId,
                intent,
                pendingFlags,
            )
        session.commit(pendingIntent.intentSender)
        session.close()
    }
}
