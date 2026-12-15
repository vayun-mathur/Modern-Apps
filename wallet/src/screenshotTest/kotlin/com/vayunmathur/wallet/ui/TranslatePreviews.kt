package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.domain.PassField
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val FIXED_NOW_MS = 1_786_500_000_000L

private fun translatePass(
    id: String,
    kind: String,
    organizationName: String,
    description: String,
    expired: Boolean = false,
    trust: String = "VERIFIED_MANIFEST",
    barcodeFormat: String = "PKBarcodeFormatQR",
    barcodeMessage: String = "WALLET-FIXTURE",
) = Pass(
    id = id,
    serialNumber = id.substringAfter(':'),
    passTypeIdentifier = id.substringBefore(':'),
    kind = kind,
    organizationName = organizationName,
    description = description,
    logoText = description,
    fileName = "fixture.pkpass",
    importedAt = FIXED_NOW_MS,
    trust = trust,
    relevantDate = if (expired) "2026-01-01T08:00:00Z" else "2027-01-01T08:00:00Z",
    expirationDate = if (expired) "2026-01-02T08:00:00Z" else "2027-01-02T08:00:00Z",
    backgroundColor = "rgb(20, 80, 160)",
    foregroundColor = "rgb(255, 255, 255)",
    primaryFieldsJson = "[]",
    secondaryFieldsJson = "[]",
    auxiliaryFieldsJson = "[]",
    backFieldsJson = "[]",
    barcodeFormat = barcodeFormat,
    barcodeMessage = barcodeMessage,
)

/**
 * Translation-context screenshots for `:wallet` (`group = "translate"`).
 *
 * Covers non-store states (empty list, remaining pass categories and expired
 * badge, two-pane detail placeholder, pass-not-found detail, unverified trust
 * badge, Aztec/PDF417/Code 128 barcode formats, and transient snackbars) so
 * every translatable string carries an exact red-box bounding rect in
 * `metadata_data/photos/wallet/strings.json`.
 */
class TranslatePreviews {
    private val json = Json { ignoreUnknownKeys = true }
    private val decode: (String) -> List<PassField> = { text ->
        runCatching {
            json.decodeFromString(ListSerializer(PassField.serializer()), text)
        }.getOrDefault(emptyList())
    }

    private val eventTicket =
        translatePass(
            id = "pass.org.maproj.event:EVT01",
            kind = "EVENT_TICKET",
            organizationName = "City Philharmonic",
            description = "Symphony Night",
            barcodeFormat = "PKBarcodeFormatPDF417",
            barcodeMessage = "EVENT-PDF417-A12",
        )

    private val expiredCoupon =
        translatePass(
            id = "pass.org.maproj.coupon:CPN01",
            kind = "COUPON",
            organizationName = "Roast & Co",
            description = "20% Off Coffee",
            expired = true,
            trust = "UNSIGNED_OR_INVALID",
            barcodeFormat = "PKBarcodeFormatAztec",
            barcodeMessage = "COUPON-AZTEC-2026",
        )

    private val storeCard =
        translatePass(
            id = "pass.org.maproj.store:STR01",
            kind = "STORE_CARD",
            organizationName = "Corner Market",
            description = "Rewards Member",
            barcodeFormat = "PKBarcodeFormatCode128",
            barcodeMessage = "STORE-128-987654",
        )

    private val genericPass =
        translatePass(
            id = "pass.org.maproj.generic:GEN01",
            kind = "GENERIC",
            organizationName = "Central Library",
            description = "Library Card",
        )

    @PreviewTest
    @Preview(name = "90-pass-list-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90PassListEmpty() {
        DynamicTheme(darkTheme = true) {
            PassListScreen(
                passes = emptyList(),
                decodeFields = decode,
                onImport = {},
                onPassClick = {},
                nowMs = FIXED_NOW_MS,
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-pass-list-kinds-expired", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91PassListKindsAndExpired() {
        DynamicTheme(darkTheme = true) {
            PassListScreen(
                passes = listOf(eventTicket, expiredCoupon, storeCard, genericPass),
                decodeFields = decode,
                onImport = {},
                onPassClick = {},
                nowMs = FIXED_NOW_MS,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-detail-placeholder", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92DetailPlaceholder() {
        DynamicTheme(darkTheme = true) {
            Surface(modifier = Modifier.fillMaxSize()) {
                PassDetailPlaceholder(onImport = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-pass-detail-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93PassDetailNotFound() {
        DynamicTheme(darkTheme = true) {
            PassDetailScreen(
                pass = null,
                decodeFields = decode,
                onNavigateBack = {},
                onShare = {},
                onDelete = {},
                nowMs = FIXED_NOW_MS,
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-pass-detail-unverified-aztec", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94PassDetailUnverifiedAztec() {
        DynamicTheme(darkTheme = true) {
            PassDetailScreen(
                pass = expiredCoupon,
                decodeFields = decode,
                onNavigateBack = {},
                onShare = {},
                onDelete = {},
                nowMs = FIXED_NOW_MS,
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-pass-detail-pdf417", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95PassDetailPdf417() {
        DynamicTheme(darkTheme = true) {
            PassDetailScreen(
                pass = eventTicket,
                decodeFields = decode,
                onNavigateBack = {},
                onShare = {},
                onDelete = {},
                nowMs = FIXED_NOW_MS,
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-pass-detail-code128", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96PassDetailCode128() {
        DynamicTheme(darkTheme = true) {
            PassDetailScreen(
                pass = storeCard,
                decodeFields = decode,
                onNavigateBack = {},
                onShare = {},
                onDelete = {},
                nowMs = FIXED_NOW_MS,
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-wallet-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97WalletSnackbars() {
        DynamicTheme(darkTheme = true) {
            Box(modifier = Modifier.fillMaxSize()) {
                PassListScreen(
                    passes = listOf(eventTicket),
                    decodeFields = decode,
                    onImport = {},
                    onPassClick = {},
                    nowMs = FIXED_NOW_MS,
                )
                PreviewSnackbarStack(
                    messages =
                        listOf(
                            stringResource(R.string.pass_added, "Symphony Night"),
                            stringResource(R.string.pass_deleted),
                            stringResource(R.string.pass_import_failed),
                            stringResource(R.string.pass_delete_failed),
                            stringResource(R.string.pass_share_failed),
                            stringResource(R.string.pass_picker_unavailable),
                        ),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp),
                )
            }
        }
    }
}

@Composable
private fun PreviewSnackbarStack(
    messages: List<String>,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        messages.forEach { msg ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(4.dp),
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 6.dp,
            ) {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                )
            }
        }
    }
}
