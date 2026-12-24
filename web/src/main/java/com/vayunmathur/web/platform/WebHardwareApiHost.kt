package com.vayunmathur.web.platform

import android.content.Context
import android.webkit.WebView

/**
 * Unified per-WebView host owning all Hardware / Project Fugu Web API bridges beyond WebUSB:
 * WebSerial (`navigator.serial`), WebHID (`navigator.hid`), Web Bluetooth (`navigator.bluetooth`),
 * Web NFC (`window.NDEFReader`), and Web MIDI (`navigator.requestMIDIAccess`).
 *
 * Stored as a single view tag (`R.id.web_hardware_host_tag`) so browser tabs and `PwaBrowser`
 * drive attach, navigation cleanup, pause/resume, and full disposal in one call.
 */
internal class WebHardwareApiHost(
    context: Context,
    isPrivate: Boolean,
    permissionStore: WebHardwarePermissionStore = WebHardwarePermissionStore.shared(context),
    onPickerPrompt: (WebHardwarePickerPrompt?) -> Unit = {},
    onConsentPrompt: (WebApiConsentPrompt?) -> Unit = {},
    requestBluetoothPermissions: suspend () -> Boolean = { false },
) {
    private val serial = WebSerialBridge(
        context = context,
        isPrivate = isPrivate,
        permissionStore = permissionStore,
        onPickerPrompt = onPickerPrompt,
    )
    private val hid = WebHidBridge(
        context = context,
        isPrivate = isPrivate,
        permissionStore = permissionStore,
        onPickerPrompt = onPickerPrompt,
    )
    private val bluetooth = WebBluetoothBridge(
        context = context,
        isPrivate = isPrivate,
        permissionStore = permissionStore,
        onPickerPrompt = onPickerPrompt,
        requestBluetoothPermissions = requestBluetoothPermissions,
    )
    private val nfc = WebNfcBridge(
        context = context,
        isPrivate = isPrivate,
        permissionStore = permissionStore,
        onConsentPrompt = onConsentPrompt,
    )
    private val midi = WebMidiBridge(
        context = context,
        isPrivate = isPrivate,
        permissionStore = permissionStore,
        onConsentPrompt = onConsentPrompt,
    )

    fun attach(webView: WebView) {
        serial.attach(webView)
        hid.attach(webView)
        bluetooth.attach(webView)
        nfc.attach(webView)
        midi.attach(webView)
    }

    fun onNavigationStarted(view: WebView?, url: String?) {
        serial.onNavigationStarted(view, url)
        hid.onNavigationStarted(view, url)
        bluetooth.onNavigationStarted(view, url)
        nfc.onNavigationStarted(view, url)
        midi.onNavigationStarted(view, url)
    }

    fun onPause() {
        bluetooth.onPause()
        nfc.onPause()
    }

    fun onResume() {
        nfc.onResume()
    }

    fun dispose() {
        serial.dispose()
        hid.dispose()
        bluetooth.dispose()
        nfc.dispose()
        midi.dispose()
    }
}
