package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.domain.AviationCatalog
import com.vayunmathur.wallet.domain.BcbpParser
import com.vayunmathur.wallet.domain.FlightPhase
import com.vayunmathur.wallet.domain.LiveFlightStatus
import com.vayunmathur.wallet.domain.PassField
import com.vayunmathur.wallet.platform.FlightRefreshUiState
import com.vayunmathur.wallet.platform.FlightStatusNote
import com.vayunmathur.wallet.platform.PassDetailActions
import com.vayunmathur.wallet.platform.PassDetailUiState
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.time.LocalDate

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val FIXED_NOW_MS = 1_786_500_000_000L
private val FIXED_DATE = LocalDate.of(2026, 8, 12)

private const val MULTI_LEG_BCBP =
    "M2SMITH/JANE          EABC123 SFOORDUA 0402 225Y014A0025 100" +
        "ABC123 ORDJFKUA 0888 225F002A0012 100"

/**
 * Additional translation-context screenshots (`group = "translate"`) covering
 * scanner error/permission states, loyalty editor validation errors, all extra
 * 1D barcode accessibility labels, multi-leg BCBP hero, and live flight phases.
 */
class TranslateExtraPreviews {
    private val json = Json { ignoreUnknownKeys = true }
    private val decode: (String) -> List<PassField> = { text ->
        runCatching {
            json.decodeFromString(ListSerializer(PassField.serializer()), text)
        }.getOrDefault(emptyList())
    }

    @PreviewTest
    @Preview(name = "102-scanner-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102ScannerError() {
        DynamicTheme(darkTheme = true) {
            BarcodeScannerPreviewBody(showCameraError = true)
        }
    }

    @PreviewTest
    @Preview(name = "103-scanner-permission", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103ScannerPermission() {
        DynamicTheme(darkTheme = true) {
            BarcodeScannerPreviewBody(showPermissionDenied = true)
        }
    }

    @PreviewTest
    @Preview(name = "104-loyalty-new-errors", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview104LoyaltyNewAndErrors() {
        DynamicTheme(darkTheme = true) {
            LoyaltyCardEditorScreen(
                existingPass = null,
                initialBarcode = "123",
                initialFormat = "EAN13",
                onNavigateBack = {},
                onSave = {},
                onScanBarcode = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "105-barcode-formats", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview105BarcodeFormats() {
        DynamicTheme(darkTheme = true) {
            Surface(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PassBarcode("PKBarcodeFormatQR", "QR-1")
                    PassBarcode("Code39", "MEMBER42")
                    PassBarcode("EAN8", "96385074")
                    PassBarcode("UPCA", "036000291452")
                    PassBarcode("Codabar", "A123456B")
                    PassBarcode("ITF", "12345678")
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "106-flight-multileg-and-live-states", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview106FlightMultiLegAndLiveStates() {
        val parsed = requireNotNull(BcbpParser.parse(MULTI_LEG_BCBP, FIXED_DATE))
        DynamicTheme(darkTheme = true) {
            Surface(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    BoardingPassHero(
                        boardingPass = parsed,
                        selectedLegIndex = 0,
                        catalog = AviationCatalog.EMPTY,
                        onSelectLeg = {},
                        onCopyValue = { _, _ -> },
                    )
                    LiveFlightStatusCard(
                        status = null,
                        refreshState = FlightRefreshUiState(statusNote = FlightStatusNote.OFFLINE),
                        catalog = AviationCatalog.EMPTY,
                        onRefresh = {},
                    )
                    LiveFlightStatusCard(
                        status =
                            LiveFlightStatus(
                                flightCode = "UA 402",
                                phase = FlightPhase.DELAYED,
                                scheduledDeparture = "08:30",
                                estimatedDeparture = "08:55",
                                departureGate = "B22",
                                delayMinutes = 25,
                                altitudeFeet = 36_000,
                                updatedAtEpochMs = FIXED_NOW_MS,
                            ),
                        refreshState = FlightRefreshUiState(statusNote = FlightStatusNote.UNAVAILABLE),
                        catalog = AviationCatalog.EMPTY,
                        onRefresh = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "107-flight-phases", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview107FlightPhases() {
        DynamicTheme(darkTheme = true) {
            PreviewMessageSheet(
                messages =
                    listOf(
                        stringResource(R.string.flight_phase_scheduled),
                        stringResource(R.string.flight_phase_on_time),
                        stringResource(R.string.flight_phase_boarding),
                        stringResource(R.string.flight_phase_delayed),
                        stringResource(R.string.flight_phase_departed),
                        stringResource(R.string.flight_phase_landed),
                        stringResource(R.string.flight_phase_cancelled),
                        stringResource(R.string.flight_phase_unknown),
                        stringResource(R.string.pass_notes_add),
                        stringResource(R.string.wallet_add_import_pkpass),
                        stringResource(R.string.filter_hide_expired),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "108-validation-and-a11y", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview108ValidationAndA11y() {
        DynamicTheme(darkTheme = true) {
            PreviewMessageSheet(
                messages =
                    listOf(
                        stringResource(R.string.loyalty_error_expiry),
                        stringResource(R.string.loyalty_error_barcode_digits),
                        stringResource(R.string.loyalty_error_barcode_checksum),
                        stringResource(R.string.loyalty_error_barcode_even),
                        stringResource(R.string.loyalty_error_barcode_chars),
                        stringResource(R.string.scanner_viewfinder_desc),
                        stringResource(R.string.scanner_torch_toggle),
                        stringResource(R.string.pass_notes_placeholder),
                        stringResource(R.string.pass_pin),
                        stringResource(R.string.pass_unpin),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "109-detail-fields-and-notes", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview109DetailFieldsAndNotes() {
        val simplePass =
            Pass(
                id = "pass.org.maproj.generic:FIELDS1",
                serialNumber = "FIELDS1",
                passTypeIdentifier = "pass.org.maproj.generic",
                kind = "GENERIC",
                organizationName = "Central Library",
                description = "Library Card",
                logoText = "Library Card",
                fileName = "fixture.pkpass",
                importedAt = FIXED_NOW_MS,
                trust = "VERIFIED_MANIFEST",
                relevantDate = "",
                expirationDate = "",
                backgroundColor = "rgb(20, 80, 160)",
                foregroundColor = "rgb(255, 255, 255)",
                primaryFieldsJson = """[{"key":"id","label":"Member","value":"LIB-100"}]""",
                secondaryFieldsJson = "[]",
                auxiliaryFieldsJson = "[]",
                backFieldsJson = """[{"key":"terms","label":"Terms","value":"Return in 14 days"}]""",
                barcodeFormat = "",
                barcodeMessage = "",
                notes = "Main branch pickup",
            )
        DynamicTheme(darkTheme = true) {
            PassDetailScreen(
                state = PassDetailUiState(pass = simplePass, nowMs = FIXED_NOW_MS),
                actions = PassDetailActions(decodeFields = decode, onNavigateBack = {}, onShare = {}, onDelete = {}),
            )
        }
    }
}
