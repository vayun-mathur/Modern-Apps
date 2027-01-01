package com.vayunmathur.wallet.ui

import androidx.annotation.StringRes
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.domain.CardCategory
import com.vayunmathur.wallet.domain.DriversLicenseClass
import com.vayunmathur.wallet.domain.HealthCoverageKind
import com.vayunmathur.wallet.domain.IdentityCategory
import com.vayunmathur.wallet.domain.IdentityDocumentType
import com.vayunmathur.wallet.domain.MembershipTierPreset
import com.vayunmathur.wallet.domain.OrgIdKind
import com.vayunmathur.wallet.domain.PersonSex
import com.vayunmathur.wallet.domain.TaxSocialIdKind
import com.vayunmathur.wallet.domain.TrustedTravelerProgram
import com.vayunmathur.wallet.domain.VehicleDocKind
import com.vayunmathur.wallet.domain.VisaEntries
import com.vayunmathur.wallet.domain.VisaResidenceKind

/** Pure string-resource ID mappings for strictly typed Identity & Card enums. */
object IdentityTypeLabels {
    @StringRes
    fun documentTypeRes(type: IdentityDocumentType): Int =
        when (type) {
            IdentityDocumentType.PASSPORT -> R.string.id_type_passport
            IdentityDocumentType.DRIVERS_LICENSE -> R.string.id_type_drivers_license
            IdentityDocumentType.NATIONAL_ID -> R.string.id_type_national_id
            IdentityDocumentType.VISA_RESIDENCE -> R.string.id_type_visa_residence
            IdentityDocumentType.TRUSTED_TRAVELER -> R.string.id_type_trusted_traveler
            IdentityDocumentType.TAX_SOCIAL_ID -> R.string.id_type_tax_social
            IdentityDocumentType.HEALTH_INSURANCE -> R.string.id_type_health_insurance
            IdentityDocumentType.VEHICLE_INSURANCE_REG -> R.string.id_type_vehicle
            IdentityDocumentType.ORG_ID -> R.string.id_type_org
        }

    @StringRes
    fun categoryRes(category: IdentityCategory): Int =
        when (category) {
            IdentityCategory.ALL -> R.string.filter_all
            IdentityCategory.TRAVEL -> R.string.identity_filter_travel
            IdentityCategory.GOVERNMENT -> R.string.identity_filter_government
            IdentityCategory.INSURANCE -> R.string.identity_filter_insurance
            IdentityCategory.ORG -> R.string.identity_filter_org
        }

    @StringRes
    fun cardCategoryRes(category: CardCategory): Int =
        when (category) {
            CardCategory.LOYALTY -> R.string.card_category_loyalty
            CardCategory.GIFT_CARD -> R.string.card_category_gift
            CardCategory.MEMBERSHIP -> R.string.card_category_membership
        }

    @StringRes
    fun membershipTierRes(tier: MembershipTierPreset): Int =
        when (tier) {
            MembershipTierPreset.STANDARD -> R.string.tier_standard
            MembershipTierPreset.SILVER -> R.string.tier_silver
            MembershipTierPreset.GOLD -> R.string.tier_gold
            MembershipTierPreset.PLATINUM -> R.string.tier_platinum
            MembershipTierPreset.VIP -> R.string.tier_vip
            MembershipTierPreset.ANNUAL -> R.string.tier_annual
            MembershipTierPreset.STUDENT -> R.string.tier_student
            MembershipTierPreset.FAMILY -> R.string.tier_family
            MembershipTierPreset.CUSTOM -> R.string.tier_custom
        }

    @StringRes
    fun sexRes(sex: PersonSex): Int =
        when (sex) {
            PersonSex.M -> R.string.sex_m
            PersonSex.F -> R.string.sex_f
            PersonSex.X -> R.string.sex_x
            PersonSex.UNSPECIFIED -> R.string.sex_unspecified
        }

    @StringRes
    fun driversLicenseClassRes(value: DriversLicenseClass): Int =
        when (value) {
            DriversLicenseClass.B_CAR -> R.string.dl_class_b_car
            DriversLicenseClass.A_MOTORCYCLE -> R.string.dl_class_a_moto
            DriversLicenseClass.A1 -> R.string.dl_class_a1
            DriversLicenseClass.A2 -> R.string.dl_class_a2
            DriversLicenseClass.AM -> R.string.dl_class_am
            DriversLicenseClass.BE -> R.string.dl_class_be
            DriversLicenseClass.C_HEAVY -> R.string.dl_class_c_heavy
            DriversLicenseClass.CE -> R.string.dl_class_ce
            DriversLicenseClass.D_BUS -> R.string.dl_class_d_bus
            DriversLicenseClass.DE -> R.string.dl_class_de
            DriversLicenseClass.CLASS_A -> R.string.dl_class_a
            DriversLicenseClass.CLASS_B -> R.string.dl_class_b
            DriversLicenseClass.CLASS_C -> R.string.dl_class_c
            DriversLicenseClass.CLASS_D -> R.string.dl_class_d
            DriversLicenseClass.COMMERCIAL -> R.string.dl_class_commercial
            DriversLicenseClass.OTHER -> R.string.dl_class_other
        }

    @StringRes
    fun visaKindRes(kind: VisaResidenceKind): Int =
        when (kind) {
            VisaResidenceKind.VISA -> R.string.visa_kind_visa
            VisaResidenceKind.RESIDENCE_PERMIT -> R.string.visa_kind_residence
            VisaResidenceKind.PERMANENT_RESIDENT -> R.string.visa_kind_pr
            VisaResidenceKind.WORK_PERMIT -> R.string.visa_kind_work
        }

    @StringRes
    fun visaEntriesRes(entries: VisaEntries): Int =
        when (entries) {
            VisaEntries.SINGLE -> R.string.visa_entries_single
            VisaEntries.DOUBLE -> R.string.visa_entries_double
            VisaEntries.MULTIPLE -> R.string.visa_entries_multiple
        }

    @StringRes
    fun trustedTravelerRes(program: TrustedTravelerProgram): Int =
        when (program) {
            TrustedTravelerProgram.GLOBAL_ENTRY -> R.string.tt_global_entry
            TrustedTravelerProgram.TSA_PRECHECK -> R.string.tt_tsa_precheck
            TrustedTravelerProgram.NEXUS -> R.string.tt_nexus
            TrustedTravelerProgram.SENTRI -> R.string.tt_sentri
            TrustedTravelerProgram.FAST -> R.string.tt_fast
            TrustedTravelerProgram.ABTC_APEC -> R.string.tt_abtc
            TrustedTravelerProgram.E_CHANNEL -> R.string.tt_echannel
            TrustedTravelerProgram.PRIVIUM -> R.string.tt_privium
            TrustedTravelerProgram.REGISTERED_TRAVELLER -> R.string.tt_registered_traveller
            TrustedTravelerProgram.OTHER -> R.string.tt_other
        }

    @StringRes
    fun taxSocialKindRes(kind: TaxSocialIdKind): Int =
        when (kind) {
            TaxSocialIdKind.NATIONAL_TAX_ID -> R.string.tax_national
            TaxSocialIdKind.SOCIAL_SECURITY_INSURANCE -> R.string.tax_social_insurance
            TaxSocialIdKind.SSN -> R.string.tax_ssn
            TaxSocialIdKind.NI_NUMBER -> R.string.tax_ni
            TaxSocialIdKind.SIN -> R.string.tax_sin
            TaxSocialIdKind.PAN -> R.string.tax_pan
            TaxSocialIdKind.TFN -> R.string.tax_tfn
            TaxSocialIdKind.STEUER_ID -> R.string.tax_steuer_id
            TaxSocialIdKind.NIF_FISCAL_CODE -> R.string.tax_nif
            TaxSocialIdKind.TIN -> R.string.tax_tin
            TaxSocialIdKind.OTHER -> R.string.tax_other
        }

    @StringRes
    fun healthCoverageRes(kind: HealthCoverageKind): Int =
        when (kind) {
            HealthCoverageKind.PUBLIC_NATIONAL -> R.string.health_public_national
            HealthCoverageKind.EHIC_GHIC -> R.string.health_ehic_ghic
            HealthCoverageKind.PRIVATE_INSURANCE -> R.string.health_private
            HealthCoverageKind.DENTAL_VISION -> R.string.health_dental_vision
            HealthCoverageKind.PHARMACY -> R.string.health_pharmacy
        }

    @StringRes
    fun vehicleDocKindRes(kind: VehicleDocKind): Int =
        when (kind) {
            VehicleDocKind.AUTO_INSURANCE -> R.string.vehicle_auto_insurance
            VehicleDocKind.VEHICLE_REGISTRATION -> R.string.vehicle_registration
        }

    @StringRes
    fun orgIdKindRes(kind: OrgIdKind): Int =
        when (kind) {
            OrgIdKind.STUDENT_ID -> R.string.org_student
            OrgIdKind.EMPLOYEE_ID -> R.string.org_employee
            OrgIdKind.MILITARY_ID -> R.string.org_military
            OrgIdKind.PRESS_ID -> R.string.org_press
            OrgIdKind.LIBRARY_CIVIC_ID -> R.string.org_library_civic
        }
}
