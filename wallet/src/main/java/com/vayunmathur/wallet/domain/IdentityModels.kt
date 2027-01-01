package com.vayunmathur.wallet.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** High-level filter categories for the Identity tab. */
enum class IdentityCategory {
    ALL,
    TRAVEL,
    GOVERNMENT,
    INSURANCE,
    ORG,
}

/** Strictly typed identity document kinds supported in Wallet's Identity tab. */
enum class IdentityDocumentType(
    val category: IdentityCategory,
    val supportsFrontPhoto: Boolean,
    val supportsBackPhoto: Boolean,
) {
    PASSPORT(IdentityCategory.TRAVEL, supportsFrontPhoto = true, supportsBackPhoto = false),
    DRIVERS_LICENSE(IdentityCategory.GOVERNMENT, supportsFrontPhoto = true, supportsBackPhoto = true),
    NATIONAL_ID(IdentityCategory.GOVERNMENT, supportsFrontPhoto = true, supportsBackPhoto = true),
    VISA_RESIDENCE(IdentityCategory.TRAVEL, supportsFrontPhoto = true, supportsBackPhoto = false),
    TRUSTED_TRAVELER(IdentityCategory.TRAVEL, supportsFrontPhoto = false, supportsBackPhoto = false),
    TAX_SOCIAL_ID(IdentityCategory.GOVERNMENT, supportsFrontPhoto = false, supportsBackPhoto = false),
    HEALTH_INSURANCE(IdentityCategory.INSURANCE, supportsFrontPhoto = true, supportsBackPhoto = true),
    VEHICLE_INSURANCE_REG(IdentityCategory.INSURANCE, supportsFrontPhoto = true, supportsBackPhoto = false),
    ORG_ID(IdentityCategory.ORG, supportsFrontPhoto = true, supportsBackPhoto = false),
    ;

    /** Lookup helpers. */
    companion object {
        /** Resolves a stored enum [name] safely, defaulting to [PASSPORT]. */
        fun fromStorage(name: String): IdentityDocumentType = entries.firstOrNull { it.name == name } ?: PASSPORT
    }
}

/** Structured ICAO / international sex field options. */
@Serializable
enum class PersonSex {
    M,
    F,
    X,
    UNSPECIFIED,
}

/** International and regional driver's license categories (EU/Vienna Convention + North American + commercial). */
@Serializable
enum class DriversLicenseClass {
    B_CAR,
    A_MOTORCYCLE,
    A1,
    A2,
    AM,
    BE,
    C_HEAVY,
    CE,
    D_BUS,
    DE,
    CLASS_A,
    CLASS_B,
    CLASS_C,
    CLASS_D,
    COMMERCIAL,
    OTHER,
}

/** Structured kinds of visa or residence documents. */
@Serializable
enum class VisaResidenceKind {
    VISA,
    RESIDENCE_PERMIT,
    PERMANENT_RESIDENT,
    WORK_PERMIT,
}

/** Allowed entry count on a visa or travel permit. */
@Serializable
enum class VisaEntries {
    SINGLE,
    DOUBLE,
    MULTIPLE,
}

/** International trusted traveler and border fast-track programs. */
@Serializable
enum class TrustedTravelerProgram {
    GLOBAL_ENTRY,
    TSA_PRECHECK,
    NEXUS,
    SENTRI,
    FAST,
    ABTC_APEC,
    E_CHANNEL,
    PRIVIUM,
    REGISTERED_TRAVELLER,
    OTHER,
}

/** International tax, social insurance, and civil identifier kinds. */
@Serializable
enum class TaxSocialIdKind {
    NATIONAL_TAX_ID,
    SOCIAL_SECURITY_INSURANCE,
    SSN,
    NI_NUMBER,
    SIN,
    PAN,
    TFN,
    STEUER_ID,
    NIF_FISCAL_CODE,
    TIN,
    OTHER,
}

/** International public and private health coverage card kinds. */
@Serializable
enum class HealthCoverageKind {
    PUBLIC_NATIONAL,
    EHIC_GHIC,
    PRIVATE_INSURANCE,
    DENTAL_VISION,
    PHARMACY,
}

/** Structured kinds of vehicle insurance or registration documents. */
@Serializable
enum class VehicleDocKind {
    AUTO_INSURANCE,
    VEHICLE_REGISTRATION,
}

/** Structured kinds of organizational or institutional ID cards. */
@Serializable
enum class OrgIdKind {
    STUDENT_ID,
    EMPLOYEE_ID,
    MILITARY_ID,
    PRESS_ID,
    LIBRARY_CIVIC_ID,
}

/**
 * Strictly typed sealed hierarchy for all 9 identity document payloads.
 * Zero arbitrary key/value lists — every field has a dedicated typed property.
 */
@Serializable
sealed interface IdentityFields {
    /** Document type corresponding to this typed payload. */
    val documentType: IdentityDocumentType

    /** Passport payload (ICAO-compliant international travel document). */
    @Serializable
    @SerialName("PASSPORT")
    data class Passport(
        val fullName: String = "",
        val issuingCountryCode: String = "",
        val nationalityCode: String = "",
        val passportNumber: String = "",
        val dateOfBirth: String = "",
        val sex: PersonSex = PersonSex.UNSPECIFIED,
        val issueDate: String = "",
        val expiryDate: String = "",
        val placeOfBirth: String = "",
        val issuingAuthority: String = "",
        val mrzLine1: String = "",
        val mrzLine2: String = "",
    ) : IdentityFields {
        override val documentType: IdentityDocumentType get() = IdentityDocumentType.PASSPORT
    }

    /** Driver's license payload (international categories + optional AAMVA PDF417 autofill). */
    @Serializable
    @SerialName("DRIVERS_LICENSE")
    data class DriversLicense(
        val fullName: String = "",
        val issuingCountryCode: String = "",
        val regionOrState: String = "",
        val licenseNumber: String = "",
        val dateOfBirth: String = "",
        val sex: PersonSex = PersonSex.UNSPECIFIED,
        val address: String = "",
        val licenseClass: DriversLicenseClass = DriversLicenseClass.B_CAR,
        val endorsements: String = "",
        val restrictions: String = "",
        val issueDate: String = "",
        val expiryDate: String = "",
    ) : IdentityFields {
        override val documentType: IdentityDocumentType get() = IdentityDocumentType.DRIVERS_LICENSE
    }

    /** National or government ID card (EU eID, Emirates ID, Aadhaar, NRIC, DNI, etc.). */
    @Serializable
    @SerialName("NATIONAL_ID")
    data class NationalId(
        val fullName: String = "",
        val issuingCountryCode: String = "",
        val idNumber: String = "",
        val dateOfBirth: String = "",
        val sex: PersonSex = PersonSex.UNSPECIFIED,
        val issueDate: String = "",
        val expiryDate: String = "",
        val issuingAuthority: String = "",
        val mrzLine1: String = "",
        val mrzLine2: String = "",
        val mrzLine3: String = "",
    ) : IdentityFields {
        override val documentType: IdentityDocumentType get() = IdentityDocumentType.NATIONAL_ID
    }

    /** Visa, residence permit, permanent resident card, or work permit. */
    @Serializable
    @SerialName("VISA_RESIDENCE")
    data class VisaResidence(
        val kind: VisaResidenceKind = VisaResidenceKind.VISA,
        val fullName: String = "",
        val issuingCountryCode: String = "",
        val documentNumber: String = "",
        val entries: VisaEntries = VisaEntries.MULTIPLE,
        val validFrom: String = "",
        val expiryDate: String = "",
    ) : IdentityFields {
        override val documentType: IdentityDocumentType get() = IdentityDocumentType.VISA_RESIDENCE
    }

    /** Trusted traveler or border fast-track program card. */
    @Serializable
    @SerialName("TRUSTED_TRAVELER")
    data class TrustedTraveler(
        val program: TrustedTravelerProgram = TrustedTravelerProgram.GLOBAL_ENTRY,
        val fullName: String = "",
        val travelerNumber: String = "",
        val issuingCountryCode: String = "",
        val expiryDate: String = "",
    ) : IdentityFields {
        override val documentType: IdentityDocumentType get() = IdentityDocumentType.TRUSTED_TRAVELER
    }

    /** International tax, social insurance, or civil ID number. */
    @Serializable
    @SerialName("TAX_SOCIAL_ID")
    data class TaxSocialId(
        val countryCode: String = "",
        val kind: TaxSocialIdKind = TaxSocialIdKind.NATIONAL_TAX_ID,
        val fullName: String = "",
        val idNumber: String = "",
    ) : IdentityFields {
        override val documentType: IdentityDocumentType get() = IdentityDocumentType.TAX_SOCIAL_ID
    }

    /** Public or private health coverage, EHIC/GHIC, dental/vision, or pharmacy card. */
    @Serializable
    @SerialName("HEALTH_INSURANCE")
    data class HealthInsurance(
        val coverageKind: HealthCoverageKind = HealthCoverageKind.PUBLIC_NATIONAL,
        val insurerName: String = "",
        val planName: String = "",
        val policyholderName: String = "",
        val memberId: String = "",
        val groupNumber: String = "",
        val rxBin: String = "",
        val rxPcn: String = "",
        val rxGroup: String = "",
        val supportPhone: String = "",
        val effectiveDate: String = "",
        val expiryDate: String = "",
    ) : IdentityFields {
        override val documentType: IdentityDocumentType get() = IdentityDocumentType.HEALTH_INSURANCE
    }

    /** Auto insurance policy or vehicle registration document. */
    @Serializable
    @SerialName("VEHICLE_INSURANCE_REG")
    data class VehicleInsuranceReg(
        val kind: VehicleDocKind = VehicleDocKind.AUTO_INSURANCE,
        val insurerOrAgency: String = "",
        val policyOrRegNumber: String = "",
        val vinOrChassis: String = "",
        val licensePlate: String = "",
        val vehicleYear: String = "",
        val vehicleMakeModel: String = "",
        val effectiveDate: String = "",
        val expiryDate: String = "",
    ) : IdentityFields {
        override val documentType: IdentityDocumentType get() = IdentityDocumentType.VEHICLE_INSURANCE_REG
    }

    /** Student, employee, military, press, or library/civic organization ID. */
    @Serializable
    @SerialName("ORG_ID")
    data class OrgId(
        val kind: OrgIdKind = OrgIdKind.EMPLOYEE_ID,
        val organizationName: String = "",
        val fullName: String = "",
        val idNumber: String = "",
        val departmentOrRole: String = "",
        val issueDate: String = "",
        val expiryDate: String = "",
        val barcodeFormat: String = "",
        val barcodeValue: String = "",
    ) : IdentityFields {
        override val documentType: IdentityDocumentType get() = IdentityDocumentType.ORG_ID
    }
}
