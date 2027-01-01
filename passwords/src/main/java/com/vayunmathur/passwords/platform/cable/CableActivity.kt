package com.vayunmathur.passwords.platform.cable

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.vayunmathur.library.biometric.unlockDatabaseWithBiometrics
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.applyWindowHardening
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.passwords.R
import com.vayunmathur.passwords.data.VaultSession

/**
 * Entry point for scanned caBLE QR codes. The Camera app resolves a `FIDO:/…` value to a generic
 * "open URL" whose `fido:` scheme lands here via an `ACTION_VIEW` intent-filter (see the manifest).
 *
 * Flow: validate the URI → a single biometric prompt that both verifies the user and unwraps the
 * biometric vault DEK into [VaultSession] → request the Nearby-devices / notification runtime
 * permissions (first run only) → start [CableService]. The activity finishes immediately after
 * handing off.
 */
class CableActivity : FragmentActivity() {
    private var fidoUri: String? = null

    private val permissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions(),
        ) {
            // Android 14+ throws SecurityException from startForeground(CONNECTED_DEVICE)
            // when required Bluetooth permissions are denied. Abort cleanly instead of crashing.
            if (hasBluetoothPermissions()) {
                ensureBluetoothThenStart()
            } else {
                Log.error(TAG, "Bluetooth permissions denied; cannot start caBLE foreground service")
                AppMessages.show(getString(R.string.cable_status_failed))
                finish()
            }
        }

    private val enableBluetoothLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) {
            if (CableBluetooth.isEnabled(this)) {
                startSessionAndFinish()
            } else {
                AppMessages.show(getString(R.string.cable_bluetooth_disabled_message))
                finish()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyWindowHardening(hideOverlayWindows = true, hideRecentsScreenshot = true)

        val uri = intent?.data?.toString() ?: intent?.getStringExtra(CableService.EXTRA_FIDO_URI)
        if (uri == null || !looksLikeFido(uri)) {
            Log.error(TAG, "No FIDO caBLE URI in intent")
            finish()
            return
        }
        fidoUri = uri
        verifyUser()
    }

    private fun looksLikeFido(uri: String): Boolean =
        uri.startsWith("fido:", ignoreCase = true) || uri.startsWith("FIDO:/")

    /** Single biometric prompt = approval + user verification + vault DEK unwrap for cross-device sign-in. */
    private fun verifyUser() {
        unlockDatabaseWithBiometrics(
            activity = this,
            onSuccess = { passphrase ->
                VaultSession.unlockFromPassphrase(passphrase)
                requestPermissionsThenStart()
            },
            onFailure = { message ->
                message?.let { AppMessages.show(it) }
                finish()
            },
        )
    }

    private fun hasBluetoothPermissions(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADVERTISE) ==
            PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestPermissionsThenStart() {
        val needed =
            buildList {
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.POST_NOTIFICATIONS)
            }.filter {
                ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
            }

        if (needed.isEmpty()) {
            ensureBluetoothThenStart()
        } else {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    /**
     * Pre-flight check before the caBLE flow: prompt to enable Bluetooth (using the existing
     * permission state — BLUETOOTH_CONNECT is granted by now) so a disabled radio shows a
     * dialog/message instead of failing silently in the service notification.
     */
    private fun ensureBluetoothThenStart() {
        if (!CableBluetooth.isSupported(this)) {
            Log.error(TAG, "Bluetooth not supported; cannot run caBLE session")
            AppMessages.show(getString(R.string.cable_bluetooth_unsupported_message))
            finish()
            return
        }
        if (!CableBluetooth.isEnabled(this)) {
            try {
                enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } catch (expected: ActivityNotFoundException) {
                Log.error(TAG, "No handler for ACTION_REQUEST_ENABLE", expected)
                AppMessages.show(getString(R.string.cable_bluetooth_disabled_message))
                finish()
            }
            return
        }
        startSessionAndFinish()
    }

    private fun startSessionAndFinish() {
        val uri = fidoUri
        if (uri != null) {
            val intent =
                Intent(this, CableService::class.java).apply {
                    putExtra(CableService.EXTRA_FIDO_URI, uri)
                    putExtra(CableService.EXTRA_USER_VERIFIED, true)
                }
            ContextCompat.startForegroundService(this, intent)
        }
        finish()
    }

    /** Shared constants and helpers for CableActivity. */
    companion object {
        private const val TAG = "CableActivity"
    }
}
