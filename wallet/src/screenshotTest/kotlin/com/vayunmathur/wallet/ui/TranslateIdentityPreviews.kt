package com.vayunmathur.wallet.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.domain.IdentityDocumentType
import com.vayunmathur.wallet.platform.CardsListActions
import com.vayunmathur.wallet.platform.CardsListUiState
import com.vayunmathur.wallet.platform.IdentityDetailActions
import com.vayunmathur.wallet.platform.IdentityDetailUiState
import com.vayunmathur.wallet.platform.IdentityListActions
import com.vayunmathur.wallet.platform.IdentityListUiState

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val FIXED_NOW_MS = 1_786_500_000_000L

/**
 * Translation-context screenshots (`group = "translate"`) covering the 3-tab
 * navigation labels, Cards tab states, Identity lock gate, all 9 structured
 * Identity document types, and every international enum/field string.
 */
class TranslateIdentityPreviews {
    @PreviewTest
    @Preview(name = "110-identity-lock-gate", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview110IdentityLockGate() {
        DynamicTheme(darkTheme = true) {
            IdentityListScreen(
                state =
                    IdentityListUiState(
                        documents = emptyList(),
                        lockEnabled = true,
                        isUnlocked = false,
                        deviceCanAuthenticate = true,
                        nowMs = FIXED_NOW_MS,
                    ),
                actions = IdentityListActions(onDocumentClick = {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "111-identity-empty-and-cards-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview111IdentityEmpty() {
        DynamicTheme(darkTheme = true) {
            IdentityListScreen(
                state =
                    IdentityListUiState(
                        documents = emptyList(),
                        lockEnabled = false,
                        isUnlocked = true,
                        deviceCanAuthenticate = false,
                        nowMs = FIXED_NOW_MS,
                    ),
                actions = IdentityListActions(onDocumentClick = {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "112-cards-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview112CardsEmpty() {
        DynamicTheme(darkTheme = true) {
            CardsListScreen(
                state = CardsListUiState(cards = emptyList(), nowMs = FIXED_NOW_MS),
                actions = CardsListActions(decodeFields = { emptyList() }, onCardClick = {}),
                initialFabExpanded = true,
            )
        }
    }

    @PreviewTest
    @Preview(name = "113-identity-not-found", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview113IdentityNotFound() {
        DynamicTheme(darkTheme = true) {
            IdentityDetailScreen(
                state = IdentityDetailUiState(document = null, nowMs = FIXED_NOW_MS),
                actions = IdentityDetailActions(onNavigateBack = {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "114-editor-drivers-license", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview114EditorDriversLicense() {
        DynamicTheme(darkTheme = true) {
            IdentityEditorScreen(
                existingDocument = null,
                documentType = IdentityDocumentType.DRIVERS_LICENSE,
                actions = IdentityEditorActions(onNavigateBack = {}, onSave = {}, onScanDriversLicense = {}),
            )
        }
    }

    @PreviewTest
    @Preview(name = "115-tabs-cards-strings-a", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview115TabsCardsStringsA() {
        DynamicTheme(darkTheme = true) {
            PreviewMessageSheet(
                messages =
                    listOf(
                        stringResource(R.string.tab_passes),
                        stringResource(R.string.tab_cards),
                        stringResource(R.string.tab_identity),
                        stringResource(R.string.filter_transit),
                        stringResource(R.string.cards_list_no_matches),
                        stringResource(R.string.card_category_loyalty),
                        stringResource(R.string.card_category_gift),
                        stringResource(R.string.card_category_membership),
                        stringResource(R.string.card_field_currency),
                        stringResource(R.string.card_field_balance_amount),
                        stringResource(R.string.card_error_balance_amount),
                        stringResource(R.string.card_field_pin),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "116-tabs-cards-strings-b", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview116TabsCardsStringsB() {
        DynamicTheme(darkTheme = true) {
            PreviewMessageSheet(
                messages =
                    listOf(
                        stringResource(R.string.card_field_organization),
                        stringResource(R.string.card_field_tier),
                        stringResource(R.string.card_field_tier_custom),
                        stringResource(R.string.card_field_member_since),
                        stringResource(R.string.card_field_expiry_date),
                        stringResource(R.string.wallet_date_not_set),
                        stringResource(R.string.country_not_set),
                        stringResource(R.string.country_picker_no_matches),
                        stringResource(R.string.card_pin_label),
                        stringResource(R.string.card_tier_label),
                        stringResource(R.string.card_member_since_label),
                        stringResource(R.string.sensitive_reveal),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "117-tiers-and-identity-misc", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview117TiersAndIdentityMisc() {
        DynamicTheme(darkTheme = true) {
            PreviewMessageSheet(
                messages =
                    listOf(
                        stringResource(R.string.tier_standard),
                        stringResource(R.string.tier_silver),
                        stringResource(R.string.tier_gold),
                        stringResource(R.string.tier_platinum),
                        stringResource(R.string.tier_vip),
                        stringResource(R.string.tier_annual),
                        stringResource(R.string.tier_student),
                        stringResource(R.string.tier_family),
                        stringResource(R.string.tier_custom),
                        stringResource(R.string.sensitive_hide),
                        stringResource(R.string.identity_list_no_matches),
                        stringResource(R.string.identity_lock_now),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "118-identity-status-and-a11y", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview118IdentityStatusAndA11y() {
        DynamicTheme(darkTheme = true) {
            PreviewMessageSheet(
                messages =
                    listOf(
                        stringResource(R.string.identity_lock_setting_on),
                        stringResource(R.string.identity_lock_setting_off),
                        stringResource(R.string.identity_biometric_title),
                        stringResource(R.string.identity_biometric_subtitle),
                        stringResource(R.string.identity_search_open),
                        stringResource(R.string.cards_search_open),
                        stringResource(R.string.identity_edit),
                        stringResource(R.string.identity_delete),
                        stringResource(R.string.identity_doc_added),
                        stringResource(R.string.identity_doc_updated),
                        stringResource(R.string.identity_doc_deleted),
                        stringResource(R.string.identity_doc_delete_failed),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "119-identity-fields-a", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview119IdentityFieldsA() {
        DynamicTheme(darkTheme = true) {
            PreviewMessageSheet(
                messages =
                    listOf(
                        stringResource(R.string.identity_photo_import_failed),
                        stringResource(R.string.identity_aamva_scanned),
                        stringResource(R.string.id_field_country),
                        stringResource(R.string.id_field_valid_from),
                        stringResource(R.string.id_field_effective_date),
                        stringResource(R.string.id_field_mrz_line1),
                        stringResource(R.string.id_field_mrz_line2),
                        stringResource(R.string.id_field_mrz_line3),
                        stringResource(R.string.id_field_address),
                        stringResource(R.string.id_field_endorsements),
                        stringResource(R.string.id_field_restrictions),
                        stringResource(R.string.id_field_id_number),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "120-identity-fields-b", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview120IdentityFieldsB() {
        DynamicTheme(darkTheme = true) {
            PreviewMessageSheet(
                messages =
                    listOf(
                        stringResource(R.string.id_field_document_kind),
                        stringResource(R.string.id_field_document_number),
                        stringResource(R.string.id_field_entries),
                        stringResource(R.string.id_field_program),
                        stringResource(R.string.id_field_traveler_number),
                        stringResource(R.string.id_field_coverage_kind),
                        stringResource(R.string.id_field_insurer),
                        stringResource(R.string.id_field_plan_name),
                        stringResource(R.string.id_field_policyholder),
                        stringResource(R.string.id_field_member_id),
                        stringResource(R.string.id_field_group_number),
                        stringResource(R.string.id_field_rx_bin),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "121-identity-fields-c", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview121IdentityFieldsC() {
        DynamicTheme(darkTheme = true) {
            PreviewMessageSheet(
                messages =
                    listOf(
                        stringResource(R.string.id_field_rx_pcn),
                        stringResource(R.string.id_field_rx_group),
                        stringResource(R.string.id_field_support_phone),
                        stringResource(R.string.id_field_insurer_agency),
                        stringResource(R.string.id_field_policy_reg_number),
                        stringResource(R.string.id_field_vin_chassis),
                        stringResource(R.string.id_field_license_plate),
                        stringResource(R.string.id_field_vehicle_year),
                        stringResource(R.string.id_field_vehicle_make_model),
                        stringResource(R.string.id_field_organization),
                        stringResource(R.string.id_field_department_role),
                        stringResource(R.string.id_field_barcode_value),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "122-identity-photos-and-errors", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview122IdentityPhotosAndErrors() {
        DynamicTheme(darkTheme = true) {
            PreviewMessageSheet(
                messages =
                    listOf(
                        stringResource(R.string.id_error_vin_iso17),
                        stringResource(R.string.id_hint_vin_nonstandard),
                        stringResource(R.string.id_error_vehicle_year),
                        stringResource(R.string.id_photos_section),
                        stringResource(R.string.id_photo_front),
                        stringResource(R.string.id_photo_back),
                        stringResource(R.string.id_photo_attach_front),
                        stringResource(R.string.id_photo_attach_back),
                        stringResource(R.string.id_photo_remove),
                        stringResource(R.string.sex_m),
                        stringResource(R.string.sex_x),
                        stringResource(R.string.sex_unspecified),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "123-dl-classes-a", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview123DlClassesA() {
        DynamicTheme(darkTheme = true) {
            PreviewMessageSheet(
                messages =
                    listOf(
                        stringResource(R.string.dl_class_b_car),
                        stringResource(R.string.dl_class_a_moto),
                        stringResource(R.string.dl_class_a1),
                        stringResource(R.string.dl_class_a2),
                        stringResource(R.string.dl_class_am),
                        stringResource(R.string.dl_class_be),
                        stringResource(R.string.dl_class_c_heavy),
                        stringResource(R.string.dl_class_ce),
                        stringResource(R.string.dl_class_d_bus),
                        stringResource(R.string.dl_class_de),
                        stringResource(R.string.dl_class_a),
                        stringResource(R.string.dl_class_b),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "124-dl-classes-b-and-visas", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview124DlClassesBAndVisas() {
        DynamicTheme(darkTheme = true) {
            PreviewMessageSheet(
                messages =
                    listOf(
                        stringResource(R.string.dl_class_c),
                        stringResource(R.string.dl_class_d),
                        stringResource(R.string.dl_class_commercial),
                        stringResource(R.string.dl_class_other),
                        stringResource(R.string.visa_kind_visa),
                        stringResource(R.string.visa_kind_residence),
                        stringResource(R.string.visa_kind_pr),
                        stringResource(R.string.visa_kind_work),
                        stringResource(R.string.visa_entries_single),
                        stringResource(R.string.visa_entries_double),
                        stringResource(R.string.visa_entries_multiple),
                        stringResource(R.string.tt_global_entry),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "125-trusted-traveler-and-tax-a", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview125TrustedTravelerAndTaxA() {
        DynamicTheme(darkTheme = true) {
            PreviewMessageSheet(
                messages =
                    listOf(
                        stringResource(R.string.tt_tsa_precheck),
                        stringResource(R.string.tt_nexus),
                        stringResource(R.string.tt_sentri),
                        stringResource(R.string.tt_fast),
                        stringResource(R.string.tt_abtc),
                        stringResource(R.string.tt_echannel),
                        stringResource(R.string.tt_privium),
                        stringResource(R.string.tt_registered_traveller),
                        stringResource(R.string.tt_other),
                        stringResource(R.string.tax_national),
                        stringResource(R.string.tax_social_insurance),
                        stringResource(R.string.tax_ssn),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "126-tax-b-and-health", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview126TaxBAndHealth() {
        DynamicTheme(darkTheme = true) {
            PreviewMessageSheet(
                messages =
                    listOf(
                        stringResource(R.string.tax_ni),
                        stringResource(R.string.tax_sin),
                        stringResource(R.string.tax_pan),
                        stringResource(R.string.tax_tfn),
                        stringResource(R.string.tax_steuer_id),
                        stringResource(R.string.tax_nif),
                        stringResource(R.string.tax_tin),
                        stringResource(R.string.tax_other),
                        stringResource(R.string.health_public_national),
                        stringResource(R.string.health_ehic_ghic),
                        stringResource(R.string.health_private),
                        stringResource(R.string.health_dental_vision),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "127-health-vehicle-org-enums", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview127HealthVehicleOrgEnums() {
        DynamicTheme(darkTheme = true) {
            PreviewMessageSheet(
                messages =
                    listOf(
                        stringResource(R.string.health_pharmacy),
                        stringResource(R.string.vehicle_auto_insurance),
                        stringResource(R.string.vehicle_registration),
                        stringResource(R.string.org_student),
                        stringResource(R.string.org_employee),
                        stringResource(R.string.org_military),
                        stringResource(R.string.org_press),
                        stringResource(R.string.org_library_civic),
                        stringResource(R.string.loyalty_field_balance),
                        stringResource(R.string.loyalty_field_expiry),
                        stringResource(R.string.wallet_add_gift_card),
                        stringResource(R.string.wallet_add_membership),
                    ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "128-identity-doc-types", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview128IdentityDocTypes() {
        DynamicTheme(darkTheme = true) {
            PreviewMessageSheet(
                messages =
                    listOf(
                        stringResource(R.string.id_type_health_insurance),
                        stringResource(R.string.id_type_vehicle),
                        stringResource(R.string.id_type_org),
                    ),
            )
        }
    }
}
