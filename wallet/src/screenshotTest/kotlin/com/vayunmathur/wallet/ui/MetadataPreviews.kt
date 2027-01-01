package com.vayunmathur.wallet.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.wallet.data.IdentityDocument
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.domain.AircraftInfo
import com.vayunmathur.wallet.domain.AirlineInfo
import com.vayunmathur.wallet.domain.AirportInfo
import com.vayunmathur.wallet.domain.AviationCatalog
import com.vayunmathur.wallet.domain.CardCategory
import com.vayunmathur.wallet.domain.DriversLicenseClass
import com.vayunmathur.wallet.domain.FlightPhase
import com.vayunmathur.wallet.domain.IdentityCodec
import com.vayunmathur.wallet.domain.IdentityDocumentType
import com.vayunmathur.wallet.domain.IdentityFields
import com.vayunmathur.wallet.domain.LiveFlightStatus
import com.vayunmathur.wallet.domain.PassField
import com.vayunmathur.wallet.domain.PassSource
import com.vayunmathur.wallet.domain.PersonSex
import com.vayunmathur.wallet.platform.CardsListActions
import com.vayunmathur.wallet.platform.CardsListUiState
import com.vayunmathur.wallet.platform.IdentityDetailActions
import com.vayunmathur.wallet.platform.IdentityDetailUiState
import com.vayunmathur.wallet.platform.IdentityListActions
import com.vayunmathur.wallet.platform.IdentityListUiState
import com.vayunmathur.wallet.platform.PassDetailActions
import com.vayunmathur.wallet.platform.PassDetailUiState
import com.vayunmathur.wallet.platform.PassListActions
import com.vayunmathur.wallet.platform.PassListUiState
import com.vayunmathur.wallet.ui.dialogs.BarcodeZoomDialog
import com.vayunmathur.wallet.ui.dialogs.ChooseIdentityTypeDialog
import com.vayunmathur.wallet.ui.dialogs.CountryPickerDialog
import com.vayunmathur.wallet.ui.dialogs.DeleteIdentityDialog
import com.vayunmathur.wallet.ui.dialogs.EditPassNotesDialog
import com.vayunmathur.wallet.ui.dialogs.PasteBarcodeDialog
import com.vayunmathur.wallet.ui.dialogs.WalletDatePickerDialog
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
        notes = "Fast track lane at Terminal 3",
    )

private val loyaltyFixture =
    Pass(
        id = "local.wallet.loyalty:MEM42",
        serialNumber = "MEM42",
        passTypeIdentifier = "local.wallet.loyalty",
        kind = "STORE_CARD",
        organizationName = "Corner Market",
        description = "Corner Market · EUR 45.00",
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
        balance = "EUR 45.00",
        cardCategory = CardCategory.GIFT_CARD.name,
        balanceCurrency = "EUR",
        cardPin = "4829",
    )

private val membershipFixture =
    Pass(
        id = "local.wallet.loyalty:CLUB7",
        serialNumber = "CLUB7",
        passTypeIdentifier = "local.wallet.loyalty",
        kind = "STORE_CARD",
        organizationName = "Nordic Fitness",
        description = "Nordic Fitness · Gold",
        logoText = "Nordic Fitness",
        fileName = "",
        importedAt = FIXED_NOW_MS,
        trust = "LOCAL_CARD",
        relevantDate = "",
        expirationDate = "2027-06-01T23:59:59Z",
        backgroundColor = "rgb(120, 48, 160)",
        foregroundColor = "rgb(255, 255, 255)",
        primaryFieldsJson = """[{"key":"tier","label":"Tier","value":"Gold"}]""",
        secondaryFieldsJson = "[]",
        auxiliaryFieldsJson = "[]",
        backFieldsJson = "[]",
        barcodeFormat = "PKBarcodeFormatQR",
        barcodeMessage = "NORDIC-GOLD-77",
        source = PassSource.LOYALTY_CARD.name,
        cardCategory = CardCategory.MEMBERSHIP.name,
        membershipTier = "Gold",
        memberSinceDate = "2023-05-01",
    )

private val passportFixture =
    IdentityDocument(
        id = "id-passport-1",
        type = IdentityDocumentType.PASSPORT.name,
        title = "Ada Lovelace",
        subtitle = "United Kingdom (GB)",
        fieldsJson =
            IdentityCodec.encode(
                IdentityFields.Passport(
                    fullName = "Ada Lovelace",
                    issuingCountryCode = "GB",
                    nationalityCode = "GB",
                    passportNumber = "533401299",
                    dateOfBirth = "1990-12-10",
                    sex = PersonSex.F,
                    issueDate = "2017-01-15",
                    expiryDate = "2026-12-01",
                    placeOfBirth = "London",
                    issuingAuthority = "HMPO",
                ),
            ),
        isPinned = true,
        notes = "Keep copy for hotel check-in",
        createdAt = FIXED_NOW_MS,
        updatedAt = FIXED_NOW_MS,
    )

private val driversLicenseFixture =
    IdentityDocument(
        id = "id-dl-1",
        type = IdentityDocumentType.DRIVERS_LICENSE.name,
        title = "Lukas Weber",
        subtitle = "Bavaria · Germany (DE)",
        fieldsJson =
            IdentityCodec.encode(
                IdentityFields.DriversLicense(
                    fullName = "Lukas Weber",
                    issuingCountryCode = "DE",
                    regionOrState = "Bavaria",
                    licenseNumber = "B072RRE2I55",
                    dateOfBirth = "1988-03-20",
                    sex = PersonSex.M,
                    licenseClass = DriversLicenseClass.B_CAR,
                    issueDate = "2021-06-01",
                    expiryDate = "2036-06-01",
                ),
            ),
        createdAt = FIXED_NOW_MS,
        updatedAt = FIXED_NOW_MS,
    )

/** Deterministic store-listing previews, covering every Route leaf in `:wallet`. */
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
                state = PassListUiState(passes = listOf(boardingFixture), nowMs = FIXED_NOW_MS),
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

    @PreviewTest
    @Preview(name = "10-cards-list", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview10CardsList() {
        DynamicTheme(darkTheme = true) {
            CardsListScreen(
                state = CardsListUiState(cards = listOf(loyaltyFixture, membershipFixture), nowMs = FIXED_NOW_MS),
                actions = CardsListActions(decodeFields = decode, onCardClick = {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "11-identity-list", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview11IdentityList() {
        DynamicTheme(darkTheme = true) {
            IdentityListScreen(
                state =
                    IdentityListUiState(
                        documents = listOf(passportFixture, driversLicenseFixture),
                        lockEnabled = true,
                        isUnlocked = true,
                        deviceCanAuthenticate = true,
                        nowMs = FIXED_NOW_MS,
                    ),
                actions = IdentityListActions(onDocumentClick = {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "12-identity-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview12IdentityDetail() {
        DynamicTheme(darkTheme = true) {
            IdentityDetailScreen(
                state = IdentityDetailUiState(document = passportFixture, nowMs = FIXED_NOW_MS),
                actions = IdentityDetailActions(onNavigateBack = {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "13-edit-identity-document", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview13EditIdentityDocument() {
        DynamicTheme(darkTheme = true) {
            IdentityEditorScreen(
                existingDocument = passportFixture,
                documentType = IdentityDocumentType.PASSPORT,
                actions = IdentityEditorActions(onNavigateBack = {}, onSave = {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "14-delete-identity-document", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview14DeleteIdentityDocument() {
        DynamicTheme(darkTheme = true) {
            DeleteIdentityDialog(document = passportFixture, onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "15-choose-identity-type-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview15ChooseIdentityTypeDialog() {
        DynamicTheme(darkTheme = true) {
            ChooseIdentityTypeDialog(onSelectType = {}, onScanDriversLicense = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "16-wallet-date-picker-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview16WalletDatePickerDialog() {
        DynamicTheme(darkTheme = true) {
            WalletDatePickerDialog(
                initialIsoDate = "2026-08-15",
                allowClear = true,
                onSelectIsoDate = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "17-country-picker-dialog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview17CountryPickerDialog() {
        DynamicTheme(darkTheme = true) {
            CountryPickerDialog(selectedCode = "GB", onSelectCode = {}, onDismiss = {})
        }
    }
}
