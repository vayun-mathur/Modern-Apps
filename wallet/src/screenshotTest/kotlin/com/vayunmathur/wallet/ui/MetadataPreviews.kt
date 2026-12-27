package com.vayunmathur.wallet.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.domain.AircraftInfo
import com.vayunmathur.wallet.domain.AirlineInfo
import com.vayunmathur.wallet.domain.AirportInfo
import com.vayunmathur.wallet.domain.AviationCatalog
import com.vayunmathur.wallet.domain.FlightPhase
import com.vayunmathur.wallet.domain.LiveFlightStatus
import com.vayunmathur.wallet.domain.PassField
import com.vayunmathur.wallet.domain.PassSource
import com.vayunmathur.wallet.platform.PassDetailActions
import com.vayunmathur.wallet.platform.PassDetailUiState
import com.vayunmathur.wallet.platform.PassListActions
import com.vayunmathur.wallet.platform.PassListUiState
import com.vayunmathur.wallet.ui.dialogs.BarcodeZoomDialog
import com.vayunmathur.wallet.ui.dialogs.EditPassNotesDialog
import com.vayunmathur.wallet.ui.dialogs.PasteBarcodeDialog
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val FIXED_NOW_MS = 1_786_500_000_000L

// Standard IATA BCBP M1 sample: SMITH/JANE, PNR ABC123, SFO->JFK, UA 0402, day 225, Economy Y, seat 14A, seq 0025
private const val SAMPLE_BCBP =
    "M1SMITH/JANE          EABC123 SFOJFKUA 0402 225Y014A0025 100"

private val sampleCatalog =
    AviationCatalog(
        airports =
            mapOf(
                "SFO" to
                    AirportInfo("SFO", "San Francisco International Airport", "San Francisco", "US", 37.619, -122.375),
                "JFK" to AirportInfo("JFK", "John F. Kennedy International Airport", "New York", "US", 40.640, -73.779),
            ),
        airlines = mapOf("UA" to AirlineInfo("UA", "United Airlines")),
        aircraft = mapOf("77W" to AircraftInfo("77W", "Boeing 777-300ER")),
    )

private val sampleFlightStatus =
    LiveFlightStatus(
        flightCode = "UA 402",
        phase = FlightPhase.ON_TIME,
        scheduledDeparture = "08:30",
        estimatedDeparture = "08:30",
        scheduledArrival = "17:05",
        estimatedArrival = "16:58",
        departureTerminal = "3",
        departureGate = "F14",
        arrivalTerminal = "7",
        arrivalGate = "B22",
        aircraft = "77W",
        updatedAtEpochMs = FIXED_NOW_MS,
    )

private val boardingFixture =
    Pass(
        id = "local.wallet.bcbp:ABC123",
        serialNumber = "ABC123",
        passTypeIdentifier = "local.wallet.bcbp",
        kind = "BOARDING_PASS",
        organizationName = "United Airlines",
        description = "Flight to New York",
        logoText = "UA 402 · SFO → JFK",
        fileName = "",
        importedAt = FIXED_NOW_MS,
        trust = "SCANNED_BCBP",
        relevantDate = "2026-08-13T08:30:00Z",
        expirationDate = "2026-08-14T23:59:59Z",
        backgroundColor = "rgb(20, 80, 160)",
        foregroundColor = "rgb(255, 255, 255)",
        primaryFieldsJson =
            """[{"key":"route","label":"Route","value":"SFO → JFK"},""" +
                """{"key":"seat","label":"Seat","value":"14A"}]""",
        secondaryFieldsJson = """[{"key":"pnr","label":"PNR","value":"ABC123"}]""",
        auxiliaryFieldsJson = "[]",
        backFieldsJson = """[{"key":"terms","label":"Terms","value":"Carry-on included"}]""",
        barcodeFormat = "PKBarcodeFormatAztec",
        barcodeMessage = SAMPLE_BCBP,
        source = PassSource.BCBP_BOARDING_PASS.name,
        isPinned = true,
        notes = "TSA PreCheck lane at Terminal 3",
    )

private val loyaltyFixture =
    Pass(
        id = "local.wallet.loyalty:MEM42",
        serialNumber = "MEM42",
        passTypeIdentifier = "local.wallet.loyalty",
        kind = "STORE_CARD",
        organizationName = "Corner Market",
        description = "Corner Market · $45.00",
        logoText = "Corner Market",
        fileName = "",
        importedAt = FIXED_NOW_MS,
        trust = "LOCAL_CARD",
        relevantDate = "",
        expirationDate = "2026-08-15T23:59:59Z",
        backgroundColor = "rgb(16, 128, 72)",
        foregroundColor = "rgb(255, 255, 255)",
        primaryFieldsJson = """[{"key":"card_number","label":"Card number","value":"4006381333931"}]""",
        secondaryFieldsJson = "[]",
        auxiliaryFieldsJson = "[]",
        backFieldsJson = "[]",
        barcodeFormat = "EAN13",
        barcodeMessage = "4006381333931",
        source = PassSource.LOYALTY_CARD.name,
        balance = "$45.00",
    )

/** Deterministic store-listing previews, one per Route leaf. */
class MetadataPreviews {
    private val json = Json { ignoreUnknownKeys = true }
    private val decode: (String) -> List<PassField> = { text ->
        runCatching {
            json.decodeFromString(ListSerializer(PassField.serializer()), text)
        }.getOrDefault(emptyList())
    }

    @PreviewTest
    @Preview(name = "1-pass-list", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1PassList() {
        DynamicTheme(darkTheme = true) {
            PassListScreen(
                state = PassListUiState(passes = listOf(boardingFixture, loyaltyFixture), nowMs = FIXED_NOW_MS),
                actions = PassListActions(decodeFields = decode, onImport = {}, onPassClick = {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-pass-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2PassDetail() {
        DynamicTheme(darkTheme = true) {
            PassDetailScreen(
                state =
                    PassDetailUiState(
                        pass = boardingFixture,
                        catalog = sampleCatalog,
                        cachedFlightStatus = sampleFlightStatus,
                        nowMs = FIXED_NOW_MS,
                    ),
                actions = PassDetailActions(decodeFields = decode, onNavigateBack = {}, onShare = {}, onDelete = {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-delete-pass", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3DeletePass() {
        DynamicTheme(darkTheme = true) {
            DeletePassDialog(
                pass = boardingFixture.copy(fileName = "fixture.pkpass"),
                onConfirm = {},
                onDismiss = {},
            )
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

    @PreviewTest
    @Preview(name = "5-scan-barcode", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5ScanBarcode() {
        DynamicTheme(darkTheme = true) {
            BarcodeScannerPreviewBody()
        }
    }

    @PreviewTest
    @Preview(name = "6-edit-loyalty-card", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6EditLoyaltyCard() {
        DynamicTheme(darkTheme = true) {
            LoyaltyCardEditorScreen(
                existingPass = loyaltyFixture,
                initialBarcode = "",
                initialFormat = "",
                onNavigateBack = {},
                onSave = {},
                onScanBarcode = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "7-barcode-zoom", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview7BarcodeZoom() {
        DynamicTheme(darkTheme = true) {
            BarcodeZoomDialog(pass = loyaltyFixture, onCopyCode = { _, _ -> }, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "8-edit-pass-notes", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview8EditPassNotes() {
        DynamicTheme(darkTheme = true) {
            EditPassNotesDialog(pass = boardingFixture, onSave = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "9-paste-barcode-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview9PasteBarcodeDialog() {
        DynamicTheme(darkTheme = true) {
            PasteBarcodeDialog(onSubmit = {}, onDismiss = {})
        }
    }
}
