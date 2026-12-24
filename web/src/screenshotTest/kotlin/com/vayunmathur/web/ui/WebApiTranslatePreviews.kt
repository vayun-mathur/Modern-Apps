package com.vayunmathur.web.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.web.platform.WebApiConsentKind
import com.vayunmathur.web.platform.WebHardwarePickerItem
import com.vayunmathur.web.platform.WebHardwarePickerKind

private const val API_PREVIEW_PHONE = "spec:width=411dp,height=891dp,dpi=420"

/**
 * Translator-only screenshot captures (`group = "translate"`) covering the hardware
 * and platform Web API picker and consent sheets.
 */
class WebApiTranslatePreviews {

    @PreviewTest
    @Preview(name = "99c-webserial-picker-empty", device = API_PREVIEW_PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99cWebSerialPickerEmpty() {
        ApiSheetPreviewFrame("https://esphome.github.io") {
            WebHardwarePickerSheetContent(
                kind = WebHardwarePickerKind.SERIAL,
                origin = "https://esphome.github.io",
                host = "esphome.github.io",
                items = emptyList(),
                onSelect = {},
                onCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99d-webhid-picker-empty", device = API_PREVIEW_PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99dWebHidPickerEmpty() {
        ApiSheetPreviewFrame("https://usevia.app") {
            WebHardwarePickerSheetContent(
                kind = WebHardwarePickerKind.HID,
                origin = "https://usevia.app",
                host = "usevia.app",
                items = emptyList(),
                onSelect = {},
                onCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99e-webbt-picker-scanning", device = API_PREVIEW_PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99eWebBluetoothPickerScanning() {
        ApiSheetPreviewFrame("https://ble.example.com") {
            WebHardwarePickerSheetContent(
                kind = WebHardwarePickerKind.BLUETOOTH,
                origin = "https://ble.example.com",
                host = "ble.example.com",
                items = emptyList(),
                isScanning = true,
                onSelect = {},
                onCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99f-webbt-picker-results", device = API_PREVIEW_PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99fWebBluetoothPickerResults() {
        ApiSheetPreviewFrame("https://ble.example.com") {
            WebHardwarePickerSheetContent(
                kind = WebHardwarePickerKind.BLUETOOTH,
                origin = "https://ble.example.com",
                host = "ble.example.com",
                items = listOf(
                    WebHardwarePickerItem(
                        id = "AA:BB:CC:DD:EE:01",
                        title = "Heart Rate Sensor",
                        subtitle = "AA:BB:CC:DD:EE:01 • -54 dBm",
                    ),
                ),
                isScanning = true,
                onSelect = {},
                onCancel = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99g-webnfc-consent", device = API_PREVIEW_PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99gWebNfcConsent() {
        ApiSheetPreviewFrame("https://nfc.example.com") {
            WebApiConsentSheetContent(
                kind = WebApiConsentKind.NFC,
                origin = "https://nfc.example.com",
                host = "nfc.example.com",
                onAllow = {},
                onDeny = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99h-webmidi-consent", device = API_PREVIEW_PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99hWebMidiConsent() {
        ApiSheetPreviewFrame("https://midi.example.com") {
            WebApiConsentSheetContent(
                kind = WebApiConsentKind.MIDI,
                origin = "https://midi.example.com",
                host = "midi.example.com",
                onAllow = {},
                onDeny = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99i-webmidi-sysex-consent", device = API_PREVIEW_PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99iWebMidiSysexConsent() {
        ApiSheetPreviewFrame("https://synth.example.com") {
            WebApiConsentSheetContent(
                kind = WebApiConsentKind.MIDI_SYSEX,
                origin = "https://synth.example.com",
                host = "synth.example.com",
                onAllow = {},
                onDeny = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99j-webnotif-consent", device = API_PREVIEW_PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99jWebNotificationsConsent() {
        ApiSheetPreviewFrame("https://chat.example.com") {
            WebApiConsentSheetContent(
                kind = WebApiConsentKind.NOTIFICATIONS,
                origin = "https://chat.example.com",
                host = "chat.example.com",
                onAllow = {},
                onDeny = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99k-webclip-consent", device = API_PREVIEW_PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99kWebClipboardConsent() {
        ApiSheetPreviewFrame("https://docs.example.com") {
            WebApiConsentSheetContent(
                kind = WebApiConsentKind.CLIPBOARD_READ,
                origin = "https://docs.example.com",
                host = "docs.example.com",
                onAllow = {},
                onDeny = {},
            )
        }
    }
}

@Composable
private fun ApiSheetPreviewFrame(
    omniboxUrl: String,
    sheetContent: @Composable () -> Unit,
) {
    DynamicTheme(darkTheme = true) {
        Box(Modifier.fillMaxSize()) {
            BrowserChrome(omniboxText = omniboxUrl, tabCount = 2) { padding ->
                Column(Modifier.fillMaxSize()) {}
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f)),
            )
            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 1.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            ) {
                sheetContent()
            }
        }
    }
}
