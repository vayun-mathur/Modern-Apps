
package com.vayunmathur.wallet.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.domain.PassField
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

private fun fixturePass(
    id: String,
    kind: String,
    description: String,
    expired: Boolean,
) = Pass(
    id = id,
    serialNumber = id.substringAfter(':'),
    passTypeIdentifier = "pass.org.maproj.boarding",
    kind = kind,
    organizationName = "Maproj Air",
    description = description,
    logoText = "Maproj Air",
    fileName = "fixture.pkpass",
    importedAt = 1_786_500_000_000L,
    trust = "VERIFIED_MANIFEST",
    relevantDate = if (expired) "2026-01-01T08:00:00Z" else "2027-01-01T08:00:00Z",
    expirationDate = if (expired) "2026-01-02T08:00:00Z" else "2027-01-02T08:00:00Z",
    backgroundColor = "rgb(20, 80, 160)",
    foregroundColor = "rgb(255, 255, 255)",
    primaryFieldsJson = """[{"key":"from","label":"From","value":"SFO"},{"key":"to","label":"To","value":"JFK"}]""",
    secondaryFieldsJson = """[{"key":"seat","label":"Seat","value":"14A"}]""",
    auxiliaryFieldsJson = "[]",
    backFieldsJson = """[{"key":"terms","label":"Terms","value":"Non-refundable"}]""",
    barcodeFormat = "PKBarcodeFormatQR",
    barcodeMessage = "M1FIXTURE/SFOJFK",
)

/** Deterministic store-listing previews, one per Route leaf. */
class MetadataPreviews {
    private val json = Json { ignoreUnknownKeys = true }
    private val decode: (String) -> List<PassField> = { text ->
        runCatching {
            json.decodeFromString(ListSerializer(PassField.serializer()), text)
        }.getOrDefault(emptyList())
    }
    private val boarding = fixturePass("pass.org.maproj.boarding:ABC123", "BOARDING_PASS", "Flight to New York", false)

    @PreviewTest
    @Preview(name = "1-pass-list", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1PassList() {
        DynamicTheme(darkTheme = true) {
            PassListScreen(passes = listOf(boarding), decodeFields = decode, onImport = {}, onPassClick = {})
        }
    }

    @PreviewTest
    @Preview(name = "2-pass-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2PassDetail() {
        DynamicTheme(darkTheme = true) {
            PassDetailScreen(pass = boarding, decodeFields = decode, onNavigateBack = {}, onShare = {}, onDelete = {})
        }
    }

    @PreviewTest
    @Preview(name = "3-delete-pass", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3DeletePass() {
        DynamicTheme(darkTheme = true) {
            DeletePassDialog(pass = boarding, onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "4-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4Loading() {
        DynamicTheme(darkTheme = true) {
            WalletLoadingScreen(onImport = {})
        }
    }
}
