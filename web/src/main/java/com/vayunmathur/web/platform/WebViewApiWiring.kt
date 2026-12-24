package com.vayunmathur.web.platform

import android.Manifest
import android.content.Context
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.vayunmathur.web.R
import kotlinx.coroutines.CompletableDeferred

/**
 * Composable helper providing a suspend Bluetooth permission requester (`BLUETOOTH_SCAN` +
 * `BLUETOOTH_CONNECT`) that only prompts when a webpage invokes `navigator.bluetooth.requestDevice()`.
 */
@Composable
internal fun rememberBluetoothPermissionRequester(): suspend () -> Boolean {
    val pending = remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val granted = result[Manifest.permission.BLUETOOTH_SCAN] == true &&
            result[Manifest.permission.BLUETOOTH_CONNECT] == true
        pending.value?.complete(granted)
        pending.value = null
    }
    DisposableEffect(Unit) {
        onDispose {
            pending.value?.complete(false)
            pending.value = null
        }
    }
    return remember(launcher) {
        suspend {
            pending.value?.complete(false)
            val def = CompletableDeferred<Boolean>()
            pending.value = def
            runCatching {
                launcher.launch(
                    arrayOf(
                        Manifest.permission.BLUETOOTH_SCAN,
                        Manifest.permission.BLUETOOTH_CONNECT,
                    ),
                )
            }.onFailure {
                pending.value = null
                def.complete(false)
            }
            def.await()
        }
    }
}

/** Attaches WebUSB and all Hardware Web API bridges to [webView]. */
internal fun attachWebViewApis(
    webView: WebView,
    context: Context,
    isPrivate: Boolean,
    usbPermissionStore: WebUsbPermissionStore,
    hardwarePermissionStore: WebHardwarePermissionStore,
    onWebUsbPrompt: (WebUsbPickerPrompt?) -> Unit,
    onHardwarePickerPrompt: (WebHardwarePickerPrompt?) -> Unit,
    onApiConsentPrompt: (WebApiConsentPrompt?) -> Unit,
    requestBluetoothPermissions: suspend () -> Boolean,
) {
    val usbBridge = WebUsbBridge(
        context = context,
        isPrivate = isPrivate,
        permissionStore = usbPermissionStore,
        onPromptChange = onWebUsbPrompt,
    )
    webView.setTag(R.id.webusb_bridge_tag, usbBridge)
    usbBridge.attach(webView)

    val hardwareHost = WebHardwareApiHost(
        context = context,
        isPrivate = isPrivate,
        permissionStore = hardwarePermissionStore,
        onPickerPrompt = onHardwarePickerPrompt,
        onConsentPrompt = onApiConsentPrompt,
        requestBluetoothPermissions = requestBluetoothPermissions,
    )
    webView.setTag(R.id.web_hardware_host_tag, hardwareHost)
    hardwareHost.attach(webView)
}

/** Notifies every attached Web API bridge on [webView] that a main-frame navigation started. */
internal fun onWebViewNavigationStarted(webView: WebView, url: String?) {
    (webView.getTag(R.id.webusb_bridge_tag) as? WebUsbBridge)?.onNavigationStarted(webView, url)
    (webView.getTag(R.id.web_hardware_host_tag) as? WebHardwareApiHost)?.onNavigationStarted(webView, url)
}

/** Pauses foreground hardware sessions (e.g. NFC reader mode, active BLE scan) for [webView]. */
internal fun onWebViewApisPaused(webView: WebView?) {
    (webView?.getTag(R.id.web_hardware_host_tag) as? WebHardwareApiHost)?.onPause()
}

/** Resumes foreground hardware sessions for [webView]. */
internal fun onWebViewApisResumed(webView: WebView?) {
    (webView?.getTag(R.id.web_hardware_host_tag) as? WebHardwareApiHost)?.onResume()
}

/** Disposes and detaches all Web API bridges owned by [webView]. */
internal fun disposeWebViewApis(webView: WebView) {
    (webView.getTag(R.id.webusb_bridge_tag) as? WebUsbBridge)?.dispose()
    webView.setTag(R.id.webusb_bridge_tag, null)
    (webView.getTag(R.id.web_hardware_host_tag) as? WebHardwareApiHost)?.dispose()
    webView.setTag(R.id.web_hardware_host_tag, null)
}
