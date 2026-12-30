package com.vayunmathur.communicate.service

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.seccomp.SeccompSandbox

/**
 * Isolated worker process (`android:isolatedProcess="true"`) hosting all pure-compute
 * `org.signal.libsignal.*` native crypto and protocol operations under the `IsolatedWorker`
 * seccomp-BPF allowlist.
 *
 * `libsignal_jni.so` is loaded eagerly in [onCreate] before [SeccompSandbox.installIsolatedWorker]
 * locks down `openat` and `mmap(PROT_EXEC)`.
 */
class SignalCryptoIsolatedService : Service() {

    private val binder = SignalCryptoBinder()

    override fun onCreate() {
        super.onCreate()
        // 1. Eagerly dlopen libsignal_jni.so before seccomp blocks openat + mmap(PROT_EXEC).
        SignalCryptoEngine.warmUpNative()
        // 2. Install the ultra-tight IsolatedWorker seccomp-BPF allowlist across all threads.
        val status = SeccompSandbox.installIsolatedWorker()
        Log.status(TAG, "isolated signal crypto worker ready: seccomp=$status")
    }

    override fun onBind(intent: Intent?): IBinder = binder

    /** Test factory for Robolectric Binder Parcel round-trip tests. */
    companion object {
        private const val TAG = "SignalCryptoIsolatedService"

        internal fun createBinderForTest(): IBinder = SignalCryptoBinder()
    }
}
