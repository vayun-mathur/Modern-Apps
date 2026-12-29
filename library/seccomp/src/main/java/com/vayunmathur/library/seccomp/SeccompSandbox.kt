package com.vayunmathur.library.seccomp

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.log.RageshakeContributors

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

    @Volatile
    private var lastStatus: SeccompInstallStatus = SeccompInstallStatus.NotInstalled

    /** Most recent installation outcome for diagnostics and tests. */
    fun status(): SeccompInstallStatus = lastStatus

    /**
     * Derive the hosting app's capability flags from its manifest permissions and install the
     * app seccomp-BPF allowlist across all threads (`SECCOMP_FILTER_FLAG_TSYNC`). Idempotent.
     */
    fun installForApp(context: Context): SeccompInstallStatus {
        val flags = SeccompPolicy.resolveForPackage(context)
        return installProfile(SeccompPolicy.PROFILE_APP, flags)
    }

    /**
     * Install the ultra-tight `IsolatedWorker` seccomp-BPF allowlist (no `socket`, no `openat`,
     * no `execve`, no `clone`, Binder-only `ioctl`, no `PROT_EXEC` on `mmap`/`mprotect`).
     */
    fun installIsolatedWorker(killOnViolation: Boolean = false): SeccompInstallStatus {
        val flags = if (killOnViolation) SeccompPolicy.FLAG_KILL_ON_VIOLATION else SeccompPolicy.FLAG_OFFLINE
        return installProfile(SeccompPolicy.PROFILE_ISOLATED_WORKER, flags)
    }

    internal fun installProfile(
        profile: Int,
        flags: Int,
    ): SeccompInstallStatus {
        if (!SeccompNative.isAndroidRuntime) {
            lastStatus = SeccompInstallStatus.SkippedNonAndroid
            return lastStatus
        }
        if (!SeccompNative.available) {
            lastStatus = SeccompInstallStatus.LibraryUnavailable
            Log.error(TAG, "libma_seccomp unavailable; seccomp allowlist not installed")
            return lastStatus
        }

        val rc = SeccompNative.nativeInstall(profile, flags)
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

    private fun registerRageshakeDiagnostic() {
        runCatching {
            RageshakeContributors.register("seccomp") { formatDiagnostic(lastStatus) }
        }
    }

    internal fun formatDiagnostic(status: SeccompInstallStatus): String =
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
}
