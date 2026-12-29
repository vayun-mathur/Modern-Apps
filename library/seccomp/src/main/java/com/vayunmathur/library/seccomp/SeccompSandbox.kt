package com.vayunmathur.library.seccomp

import android.content.Context
import com.vayunmathur.library.log.CrashCapture
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.log.RageshakeContributors
import java.io.File

/** Outcome recorded when [SeccompSandbox] installs or inspects the process seccomp-BPF filter. */
sealed interface SeccompInstallStatus {
    /** Filter has not yet been requested in this process. */
    data object NotInstalled : SeccompInstallStatus

    /** Skipped because the process is running on a host JVM / Robolectric test runner. */
    data object SkippedNonAndroid : SeccompInstallStatus

    /** Native library `libma_seccomp.so` was unavailable for the current ABI. */
    data object LibraryUnavailable : SeccompInstallStatus

    /** Filter was freshly installed (or already active) across all threads via `TSYNC`. */
    data class Active(
        val profile: Int,
        val flags: Int,
        val arch: String,
        val instructionCount: Int,
        val alreadyInstalled: Boolean,
    ) : SeccompInstallStatus

    /** Installation failed with a negative native/errno status code. */
    data class Failed(
        val profile: Int,
        val flags: Int,
        val errorCode: Int,
    ) : SeccompInstallStatus
}

/**
 * Process-wide entry point for installing the pure-Rust seccomp-BPF explicit syscall allowlist.
 *
 * Called automatically at app startup by [SeccompInitProvider]; isolated worker processes may
 * also invoke [installIsolatedWorker] to apply the ultra-tight worker profile.
 */
object SeccompSandbox {
    private const val TAG = "SeccompSandbox"
    private const val RC_INSTALLED = 0
    private const val RC_ALREADY_INSTALLED = 1
    private const val MAX_TRAP_RECORD_CHARS = 512

    /** Forensic record file written by the async-signal-safe `SIGSYS` handler under `filesDir/crashes/`. */
    const val TRAP_FILE_NAME: String = "seccomp_last_trap.txt"

    @Volatile
    private var lastStatus: SeccompInstallStatus = SeccompInstallStatus.NotInstalled

    @Volatile
    private var trapRecordFile: File? = null

    /** Most recent installation outcome for diagnostics and tests. */
    fun status(): SeccompInstallStatus = lastStatus

    /** Location of the `SIGSYS` forensic trap file under an app's [filesDir]. */
    fun trapFile(filesDir: File): File = File(CrashCapture.crashesDir(filesDir), TRAP_FILE_NAME)

    /**
     * Derive the hosting app's capability flags from its manifest permissions and install the
     * app seccomp-BPF allowlist across all threads (`SECCOMP_FILTER_FLAG_TSYNC`). Idempotent.
     *
     * Creates `<filesDir>/crashes/` beforehand so the async-signal-safe `SIGSYS` forensic trap
     * recorder can write `seccomp_last_trap.txt` via `openat`/`write`/`close` without `mkdirat`.
     */
    fun installForApp(context: Context): SeccompInstallStatus {
        val flags = SeccompPolicy.resolveForPackage(context)
        val trapFile = prepareTrapFile(context)
        return installProfile(SeccompPolicy.PROFILE_APP, flags, trapFile)
    }

    /**
     * Install the ultra-tight `IsolatedWorker` seccomp-BPF allowlist (no `socket`, no `openat`,
     * no `execve`, no `clone`, Binder-only `ioctl`, no `PROT_EXEC` on `mmap`/`mprotect`).
     */
    fun installIsolatedWorker(killOnViolation: Boolean = false): SeccompInstallStatus {
        val flags = if (killOnViolation) SeccompPolicy.FLAG_KILL_ON_VIOLATION else SeccompPolicy.FLAG_OFFLINE
        return installProfile(SeccompPolicy.PROFILE_ISOLATED_WORKER, flags, trapFile = null)
    }

    internal fun installProfile(
        profile: Int,
        flags: Int,
        trapFile: File? = null,
    ): SeccompInstallStatus {
        if (trapFile != null) {
            trapRecordFile = trapFile
        }
        if (!SeccompNative.isAndroidRuntime) {
            lastStatus = SeccompInstallStatus.SkippedNonAndroid
            registerRageshakeDiagnostic()
            return lastStatus
        }
        if (!SeccompNative.available) {
            lastStatus = SeccompInstallStatus.LibraryUnavailable
            Log.error(TAG, "libma_seccomp unavailable; seccomp allowlist not installed")
            registerRageshakeDiagnostic()
            return lastStatus
        }

        val rc = SeccompNative.nativeInstall(profile, flags, trapFile?.absolutePath)
        val result =
            when (rc) {
                RC_INSTALLED, RC_ALREADY_INSTALLED -> {
                    val arch = runCatching { SeccompNative.nativeCurrentArchName() }.getOrDefault("unknown")
                    val insns =
                        runCatching {
                            SeccompNative.nativeFilterInstructionCount(
                                profile,
                                flags,
                            )
                        }.getOrDefault(-1)
                    val active =
                        SeccompInstallStatus.Active(
                            profile = profile,
                            flags = flags,
                            arch = arch,
                            instructionCount = insns,
                            alreadyInstalled = rc == RC_ALREADY_INSTALLED,
                        )
                    Log.status(
                        TAG,
                        "seccomp-bpf active arch=$arch profile=$profile " +
                            "caps=${SeccompPolicy.describeFlags(flags)} insns=$insns " +
                            "alreadyInstalled=${active.alreadyInstalled}",
                    )
                    active
                }
                else -> {
                    Log.error(TAG, "seccomp-bpf install failed profile=$profile flags=$flags rc=$rc")
                    SeccompInstallStatus.Failed(profile = profile, flags = flags, errorCode = rc)
                }
            }
        lastStatus = result
        registerRageshakeDiagnostic()
        return result
    }

    private fun prepareTrapFile(context: Context): File? =
        runCatching {
            val filesDir = context.filesDir ?: return null
            val crashesDir = CrashCapture.crashesDir(filesDir)
            if (!crashesDir.exists()) {
                crashesDir.mkdirs()
            }
            if (crashesDir.isDirectory) File(crashesDir, TRAP_FILE_NAME) else null
        }.getOrNull()

    internal fun registerRageshakeDiagnostic(
        statusProvider: () -> SeccompInstallStatus = { lastStatus },
        trapFileProvider: () -> File? = { trapRecordFile },
    ) {
        runCatching {
            RageshakeContributors.register("seccomp") {
                formatDiagnostic(statusProvider(), readLastTrap(trapFileProvider()))
            }
        }
    }

    internal fun readLastTrap(file: File?): String? {
        if (file == null || !file.isFile) return null
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        return sanitizeTrapRecord(raw)
    }

    internal fun formatDiagnostic(
        status: SeccompInstallStatus,
        lastTrap: String? = null,
    ): String {
        val base =
            when (status) {
                SeccompInstallStatus.NotInstalled -> "state=not_installed"
                SeccompInstallStatus.SkippedNonAndroid -> "state=skipped_non_android"
                SeccompInstallStatus.LibraryUnavailable -> "state=library_unavailable"
                is SeccompInstallStatus.Active ->
                    "state=active arch=${status.arch} profile=${status.profile} " +
                        "caps=${SeccompPolicy.describeFlags(status.flags)} insns=${status.instructionCount}"
                is SeccompInstallStatus.Failed ->
                    "state=failed profile=${status.profile} flags=${status.flags} rc=${status.errorCode}"
            }
        val cleanTrap = lastTrap?.let(::sanitizeTrapRecord)
        return if (cleanTrap != null) "$base\nlast_trap=$cleanTrap" else base
    }

    private fun sanitizeTrapRecord(raw: String): String? {
        val normalized =
            raw
                .trim()
                .replace(Regex("[\\r\\n\\t]+"), " ")
                .replace(Regex(" {2,}"), " ")
                .take(MAX_TRAP_RECORD_CHARS)
                .trim()
        return normalized.ifEmpty { null }
    }
}
