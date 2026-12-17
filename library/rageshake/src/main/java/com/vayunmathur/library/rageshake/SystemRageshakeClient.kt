package com.vayunmathur.library.rageshake

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger

/**
 * Bound-service client for the MAOS headless rageshake app.
 *
 * While started (activity resumed), binds to the preinstalled service resolved
 * via [RageshakeContract.resolveSystemService] and registers a main-thread
 * [Messenger] callback so the app receives shake triggers without holding the
 * GrapheneOS Sensors (`OTHER_SENSORS`) permission.
 */
internal class SystemRageshakeClient(
    private val context: Context,
    private val onShake: () -> Unit,
) {
    private val appContext = context.applicationContext
    private var started = false
    private var bound = false
    private var serviceMessenger: Messenger? = null

    private val clientMessenger =
        Messenger(
            object : Handler(Looper.getMainLooper()) {
                override fun handleMessage(msg: Message) {
                    if (msg.what == RageshakeContract.MSG_SHAKE && started) {
                        onShake()
                    }
                }
            },
        )

    private val connection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName,
                service: IBinder,
            ) {
                val remote = Messenger(service)
                if (!started) {
                    // Activity paused before the bind completed; tear down immediately.
                    unbindSilently()
                    return
                }
                serviceMessenger = remote
                sendToService(remote, RageshakeContract.MSG_REGISTER)
            }

            override fun onServiceDisconnected(name: ComponentName) {
                serviceMessenger = null
            }

            override fun onBindingDied(name: ComponentName) {
                serviceMessenger = null
                unbindSilently()
            }
        }

    /**
     * Attempts to bind to the preinstalled MAOS rageshake service. Returns
     * false when no system rageshake provider is installed (non-MAOS devices),
     * signalling [ShakeSensor] to fall back to the local accelerometer.
     */
    fun start(): Boolean {
        if (started) return bound
        val component = RageshakeContract.resolveSystemService(appContext) ?: return false
        val intent = Intent(RageshakeContract.ACTION_RAGESHAKE_SERVICE).setComponent(component)
        started = true
        val ok =
            runCatching {
                appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            }.getOrDefault(false)
        if (!ok) {
            started = false
            unbindSilently()
            return false
        }
        bound = true
        return true
    }

    /** Unsubscribes and unbinds so the system service can release the accelerometer. */
    fun stop() {
        started = false
        serviceMessenger?.let { sendToService(it, RageshakeContract.MSG_UNREGISTER) }
        serviceMessenger = null
        unbindSilently()
    }

    private fun sendToService(
        remote: Messenger,
        what: Int,
    ) {
        runCatching {
            val msg = Message.obtain(null, what)
            msg.replyTo = clientMessenger
            remote.send(msg)
        }
    }

    private fun unbindSilently() {
        if (!bound) return
        bound = false
        runCatching { appContext.unbindService(connection) }
    }
}
