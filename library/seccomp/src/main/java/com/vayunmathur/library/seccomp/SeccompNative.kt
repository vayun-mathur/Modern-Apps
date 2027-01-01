package com.vayunmathur.library.seccomp

import android.os.Build
import com.vayunmathur.library.log.NativeLoader

/**
 * Guarded JNI bridge to the pure-Rust seccomp-BPF library (`libma_seccomp.so`).
 *
 * This is the sole [NativeLoader.load] caller for `ma_seccomp`. On non-Android host JVMs and
 * Robolectric sandboxes, [isAndroidRuntime] returns `false` so unit-test runners never load the
 * native library or apply an Android syscall filter to the Gradle worker JVM.
 */
internal object SeccompNative {
    private const val TAG = "SeccompNative"
    private const val LIB_NAME = "ma_seccomp"

    val isAndroidRuntime: Boolean by lazy {
        val vmName = System.getProperty("java.vm.name").orEmpty()
        val fingerprint = runCatching { Build.FINGERPRINT }.getOrDefault("")
        vmName.contains("Dalvik", ignoreCase = true) &&
            !fingerprint.equals("robolectric", ignoreCase = true)
    }

    val available: Boolean by lazy {
        if (!isAndroidRuntime) {
            false
        } else {
            NativeLoader.load(LIB_NAME, TAG)
        }
    }

    external fun nativeInstall(
        profile: Int,
        flags: Int,
        trapPath: String?,
        writablePathsNewline: String?,
        allowSharedStorage: Boolean,
    ): Int

    external fun nativeLandlockAbi(): Int

    external fun nativeLandlockEnforced(): Boolean

    external fun nativeFilterInstructionCount(
        profile: Int,
        flags: Int,
    ): Int

    external fun nativeCurrentArchName(): String
}
