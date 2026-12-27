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
import com.vayunmathur.wallet.domain.PassSource
import com.vayunmathur.wallet.platform.PassDetailActions
import com.vayunmathur.wallet.platform.PassDetailUiState
import com.vayunmathur.wallet.platform.PassListActions
import com.vayunmathur.wallet.platform.PassListUiState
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
    source: String = PassSource.PKPASS.name,
    relevantDate: String? = null,
) = Pass(
    id = id,
    serialNumber = id.substringAfter(':'),
    passTypeIdentifier = id.substringBefore(':'),
    kind = kind,
    organizationName = organizationName,
    description = description,
    logoText = description,
    fileName = if (source == PassSource.PKPASS.name) "fixture.pkpass" else "",
    importedAt = FIXED_NOW_MS,
    trust = trust,
    relevantDate = relevantDate ?: if (expired) "2026-01-01T08:00:00Z" else "2027-01-01T08:00:00Z",
    expirationDate = if (expired) "2026-01-02T08:00:00Z" else "2027-01-02T08:00:00Z",
    backgroundColor = "rgb(20, 80, 160)",
    foregroundColor = "rgb(255, 255, 255)",
    primaryFieldsJson = "[]",
    secondaryFieldsJson = "[]",
    auxiliaryFieldsJson = "[]",
    backFieldsJson = "[]",
    barcodeFormat = barcodeFormat,
    barcodeMessage = barcodeMessage,
    source = source,
)

/**
 * Translation-context screenshots for `:wallet` (`group = "translate"`).
 * Ensures every translatable string in `strings.xml` carries an exact red-box
 * bounding rect in `metadata_data/photos/wallet/strings.json`.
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
            relevantDate = "2026-08-12T19:00:00Z",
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
            source = PassSource.LOYALTY_CARD.name,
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
                PassDetailPlaceholder(onImport = {}, onScanBarcode = {}, onAddLoyaltyCard = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-pass-detail-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93PassDetailNotFound() {
        DynamicTheme(darkTheme = true) {
            PassDetailScreen(pass = null, decodeFields = decode, onNavigateBack = {
            }, onShare = {}, onDelete = {}, nowMs = FIXED_NOW_MS)
        }
    }

    @PreviewTest
    @Preview(name = "94-pass-detail-unverified-aztec", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94PassDetailUnverifiedAztec() {
        DynamicTheme(darkTheme = true) {
            PassDetailScreen(pass = expiredCoupon, decodeFields = decode, onNavigateBack = {
            }, onShare = {}, onDelete = {}, nowMs = FIXED_NOW_MS)
        }
    }

    @PreviewTest
    @Preview(name = "95-pass-detail-verified-pdf417", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95PassDetailPdf417() {
        DynamicTheme(darkTheme = true) {
            PassDetailScreen(pass = eventTicket, decodeFields = decode, onNavigateBack = {
            }, onShare = {}, onDelete = {}, nowMs = FIXED_NOW_MS)
        }
    }

    @PreviewTest
    @Preview(name = "96-pass-detail-local-code128", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96PassDetailCode128() {
        DynamicTheme(darkTheme = true) {
            PassDetailScreen(
                state = PassDetailUiState(pass = storeCard.copy(balance = "$45.00"), nowMs = FIXED_NOW_MS),
                actions = PassDetailActions(decodeFields = decode, onNavigateBack = {}, onShare = {}, onDelete = {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "97-pass-list-search-no-match", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97PassListSearchNoMatch() {
        DynamicTheme(darkTheme = true) {
            PassListScreen(
                state = PassListUiState(passes = listOf(eventTicket), searchQuery = "zzzz", nowMs = FIXED_NOW_MS),
                actions = PassListActions(decodeFields = decode, onImport = {}, onPassClick = {}),
                initialSearchOpen = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-pass-list-fab-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98PassListFabMenu() {
        DynamicTheme(darkTheme = true) {
            PassListScreen(
                state = PassListUiState(passes = listOf(eventTicket), nowMs = FIXED_NOW_MS),
                actions = PassListActions(decodeFields = decode, onImport = {}, onPassClick = {}),
                initialFabExpanded = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-delete-local-card", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99DeleteLocalCard() {
        DynamicTheme(darkTheme = true) {
            DeletePassDialog(pass = storeCard, onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "100-wallet-snackbars-a", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100WalletSnackbarsA() {
        DynamicTheme(darkTheme = true) {
            PreviewMessageSheet(
                messages =
                    listOf(
                        stringResource(R.string.pass_added, "Symphony Night"),
                        stringResource(R.string.boarding_pass_added, "UA 402 · SFO → JFK"),
                        stringResource(R.string.loyalty_card_added, "Corner Market"),
                        stringResource(R.string.loyalty_card_updated, "Corner Market"),
                        stringResource(R.string.pass_pinned),
                        stringResource(R.string.pass_unpinned),
                        stringResource(R.string.pass_notes_saved),
                        stringResource(R.string.pass_duplicated),
                        stringResource(R.string.pass_copied_value, "PNR"),
                        stringResource(R.string.flight_status_updated),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "101-wallet-snackbars-b", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101WalletSnackbarsB() {
        DynamicTheme(darkTheme = true) {
            PreviewMessageSheet(
                messages =
                    listOf(
                        stringResource(R.string.pass_deleted),
                        stringResource(R.string.pass_import_failed),
                        stringResource(R.string.pass_delete_failed),
                        stringResource(R.string.pass_share_failed),
                        stringResource(R.string.pass_picker_unavailable),
                        stringResource(R.string.pass_edit_card),
                        stringResource(R.string.pass_duplicate),
                        stringResource(R.string.pass_copy_suffix),
                        stringResource(R.string.pass_brightness_on),
                        stringResource(R.string.pass_brightness_off),
                    ),
            )
        }
    }
}

@Composable
internal fun PreviewMessageSheet(messages: List<String>) {
    Surface(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Column(
                modifier = Modifier.fillMaxWidth().align(Alignment.Center),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                messages.forEach { msg ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(4.dp),
                        color = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        shadowElevation = 4.dp,
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        }
    }
}
