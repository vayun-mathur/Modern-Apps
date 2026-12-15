package com.vayunmathur.wallet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import androidx.wear.compose.material.MaterialTheme
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.PreviewStringCapture
import com.vayunmathur.library.wearlink.wallet.WearPass
import com.vayunmathur.library.wearlink.wallet.WearPassField

/** Round watch, 454x454px class (227dp at 320dpi). */
private const val ROUND = "spec:width=227dp,height=227dp,dpi=320"

private const val NOW_MS = 1_786_500_000_000L

private val fixturePass =
    WearPass(
        id = "pass.org.maproj.boarding:ABC123",
        kind = "BOARDING_PASS",
        organizationName = "Maproj Air",
        description = "Flight to New York",
        logoText = "Maproj Air",
        primaryFields = listOf(WearPassField("From", "SFO"), WearPassField("To", "JFK")),
        secondaryFields = listOf(WearPassField("Seat", "14A")),
        relevantDate = "2027-01-01T08:00:00Z",
        expirationDate = "2027-01-02T08:00:00Z",
        expirationAtMillis = 1_800_000_000_000L,
        barcodeFormat = "PKBarcodeFormatQR",
        barcodeMessage = "M1FIXTURE/SFOJFK",
    )

/** Store listing images for the watch experience of `:wallet`. */
class WearMetadataPreviews {
    @PreviewTest
    @Preview(name = "1-wear-list-round", device = ROUND, group = "wear")
    @Composable
    fun Preview1WearListRound() {
        RoundPreview { WearPassListContent(passes = listOf(fixturePass), nowMs = NOW_MS, onOpenPass = {}) }
    }

    @PreviewTest
    @Preview(name = "2-wear-detail-round", device = ROUND, group = "wear")
    @Composable
    fun Preview2WearDetailRound() {
        RoundPreview { WearPassDetailContent(pass = fixturePass, nowMs = NOW_MS) }
    }
}

/** Round-watch framing: clip Layoutlib's rectangular canvas to the watch shape. */
@Composable
private fun RoundPreview(content: @Composable () -> Unit) {
    PreviewStringCapture {
        MaterialTheme {
            Box(Modifier.fillMaxSize().clip(CircleShape).background(MaterialTheme.colors.background)) { content() }
        }
    }
}
