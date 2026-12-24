package com.vayunmathur.web.platform

/** Identifies which hardware API is requesting a device selection sheet. */
enum class WebHardwarePickerKind {
    SERIAL,
    HID,
    BLUETOOTH,
}

/** One selectable hardware device row shown inside [com.vayunmathur.web.ui.WebHardwarePickerSheet]. */
data class WebHardwarePickerItem(
    val id: String,
    val title: String,
    val subtitle: String,
)

/** Immutable UI state describing an in-flight WebSerial / WebHID / Web Bluetooth picker sheet. */
data class WebHardwarePickerPrompt(
    val kind: WebHardwarePickerKind,
    val origin: String,
    val host: String,
    val items: List<WebHardwarePickerItem>,
    val isScanning: Boolean = false,
    val onSelect: (String) -> Unit,
    val onCancel: () -> Unit,
)

/** Identifies which per-origin Web API is requesting explicit user consent. */
enum class WebApiConsentKind {
    NFC,
    MIDI,
    MIDI_SYSEX,
    NOTIFICATIONS,
    CLIPBOARD_READ,
}

/** Immutable UI state describing an in-flight per-origin Web API consent sheet. */
data class WebApiConsentPrompt(
    val kind: WebApiConsentKind,
    val origin: String,
    val host: String,
    val onAllow: () -> Unit,
    val onDeny: () -> Unit,
)
