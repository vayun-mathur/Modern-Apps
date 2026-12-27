package com.vayunmathur.shop.domain

import java.util.Locale

/** Supported parcel carriers for user-tracked shipments, plus custom-URL fallback. */
enum class ShipmentCarrier(
    val id: String,
    val brandName: String?,
) {
    UPS("ups", "UPS"),
    USPS("usps", "USPS"),
    FEDEX("fedex", "FedEx"),
    DHL_EXPRESS("dhl_express", "DHL Express"),
    DHL_ECOMMERCE("dhl_ecommerce", "DHL eCommerce"),
    AMAZON_LOGISTICS("amazon_logistics", "Amazon Logistics"),
    ONTRAC("ontrac", "OnTrac / LaserShip"),
    ROYAL_MAIL("royal_mail", "Royal Mail"),
    CANADA_POST("canada_post", "Canada Post"),
    DPD("dpd", "DPD"),
    GLS("gls", "GLS"),
    OTHER("other", null),
    ;

    companion object {
        private val WHITESPACE_OR_DASH = Regex("[\\s-]+")
        private val UPS_PATTERN = Regex("^1Z[0-9A-Z]{16}$")
        private val AMAZON_PATTERN = Regex("^TB[AMC]\\d{12,15}$")
        private val LASERSHIP_PATTERN = Regex("^(1LS\\d{12,15}|L[XS]\\d{8,10})$")
        private val ONTRAC_PATTERN = Regex("^[CD]\\d{14}$")
        private val UPU_US_PATTERN = Regex("^[A-Z]{2}\\d{9}US$")
        private val UPU_GB_PATTERN = Regex("^[A-Z]{2}\\d{9}GB$")
        private val ROYAL_MAIL_16_PATTERN = Regex("^[A-Z]{2}\\d{14}$")
        private val UPU_CA_PATTERN = Regex("^[A-Z]{2}\\d{9}CA$")
        private val DHL_ECOMMERCE_PATTERN =
            Regex("^(GM\\d{16,20}|JJD\\d{18}|(420\\d{5})?(927489|936128)\\d{16})$")
        private val USPS_NUMERIC_PATTERN =
            Regex("^((420\\d{5})?9[2345]\\d{18,20}|70\\d{18})$")
        private val DHL_EXPRESS_PATTERN = Regex("^(\\d{10}|JD\\d{18})$")
        private val GLS_PATTERN = Regex("^(\\d{11}|Z[0-9A-Z]{7})$")
        private val DPD_PATTERN = Regex("^\\d{14}$")
        private val CANADA_POST_NUMERIC_PATTERN = Regex("^\\d{16}$")
        private val FEDEX_PATTERN = Regex("^(\\d{12}|\\d{15}|\\d{20}|\\d{22})$")

        fun fromId(id: String?): ShipmentCarrier = entries.firstOrNull { it.id == id } ?: OTHER

        /** Strips whitespace and hyphens and uppercases for carrier matching and URL parameters. */
        fun normalizeTrackingNumber(raw: String): String =
            raw.trim().replace(WHITESPACE_OR_DASH, "").uppercase(Locale.US)

        /** Detects the most likely carrier from a raw tracking number; falls back to [OTHER]. */
        fun detect(raw: String): ShipmentCarrier {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.contains("://")) return OTHER
            val normalized = normalizeTrackingNumber(trimmed)
            if (normalized.isEmpty()) return OTHER
            return when {
                UPS_PATTERN.matches(normalized) -> UPS
                AMAZON_PATTERN.matches(normalized) -> AMAZON_LOGISTICS
                LASERSHIP_PATTERN.matches(normalized) || ONTRAC_PATTERN.matches(normalized) -> ONTRAC
                UPU_US_PATTERN.matches(normalized) -> USPS
                UPU_GB_PATTERN.matches(normalized) || ROYAL_MAIL_16_PATTERN.matches(normalized) -> ROYAL_MAIL
                UPU_CA_PATTERN.matches(normalized) -> CANADA_POST
                DHL_ECOMMERCE_PATTERN.matches(normalized) -> DHL_ECOMMERCE
                USPS_NUMERIC_PATTERN.matches(normalized) -> USPS
                DHL_EXPRESS_PATTERN.matches(normalized) -> DHL_EXPRESS
                GLS_PATTERN.matches(normalized) -> GLS
                DPD_PATTERN.matches(normalized) -> DPD
                CANADA_POST_NUMERIC_PATTERN.matches(normalized) -> CANADA_POST
                FEDEX_PATTERN.matches(normalized) -> FEDEX
                else -> OTHER
            }
        }

        /**
         * Builds a strictly validated public `https://` tracking URL for [carrier] and [trackingNumber].
         * For [OTHER], validates [customUrl] (or [trackingNumber] itself if it is an `https://` URL).
         */
        fun trackingUrl(
            carrier: ShipmentCarrier,
            trackingNumber: String,
            customUrl: String = "",
        ): String? {
            if (carrier == OTHER) {
                val explicit = customUrl.trim()
                if (explicit.isNotEmpty()) return MerchantUrls.httpsUrl(explicit)
                val direct = trackingNumber.trim()
                return if (direct.startsWith("https://", ignoreCase = true)) {
                    MerchantUrls.httpsUrl(direct)
                } else {
                    null
                }
            }
            val normalized = normalizeTrackingNumber(trackingNumber)
            if (normalized.isEmpty()) return null
            val encoded = percentEncode(normalized)
            val candidate =
                when (carrier) {
                    UPS -> "https://www.ups.com/track?tracknum=$encoded"
                    USPS -> "https://tools.usps.com/go/TrackConfirmAction?tLabels=$encoded"
                    FEDEX -> "https://www.fedex.com/fedextrack/?trknbr=$encoded"
                    DHL_EXPRESS -> "https://www.dhl.com/en/express/tracking.html?AWB=$encoded"
                    DHL_ECOMMERCE -> "https://webtrack.dhlglobalmail.com/?trackingnumber=$encoded"
                    AMAZON_LOGISTICS -> "https://track.amazon.com/tracking/$encoded"
                    ONTRAC -> "https://www.ontrac.com/tracking/?number=$encoded"
                    ROYAL_MAIL -> "https://www.royalmail.com/track-your-item#/tracking-results/$encoded"
                    CANADA_POST ->
                        "https://www.canadapost-postescanada.ca/track-reperage/en#/search?searchFor=$encoded"
                    DPD -> "https://tracking.dpd.de/status/en_US/parcel/$encoded"
                    GLS -> "https://gls-group.com/GROUP/en/parcel-tracking?match=$encoded"
                    OTHER -> return null
                }
            return MerchantUrls.httpsUrl(candidate)
        }

        /** True when [raw] is blank or a valid public `https://` URL. */
        fun isValidOptionalCustomUrl(raw: String): Boolean {
            val trimmed = raw.trim()
            return trimmed.isEmpty() || MerchantUrls.httpsUrl(trimmed) != null
        }

        private fun percentEncode(value: String): String {
            val out = StringBuilder(value.length)
            for (byte in value.toByteArray(Charsets.UTF_8)) {
                val c = byte.toInt() and 0xFF
                val unreserved =
                    (c in 'A'.code..'Z'.code) ||
                        (c in 'a'.code..'z'.code) ||
                        (c in '0'.code..'9'.code) ||
                        c == '-'.code ||
                        c == '_'.code ||
                        c == '.'.code ||
                        c == '~'.code
                if (unreserved) {
                    out.append(c.toChar())
                } else {
                    out.append('%')
                    out.append("0123456789ABCDEF"[c ushr 4])
                    out.append("0123456789ABCDEF"[c and 0x0F])
                }
            }
            return out.toString()
        }
    }
}

/** User-selectable delivery status for a manual tracked shipment. */
enum class ManualShipmentStatus(
    val wireValue: String,
) {
    PENDING("pending"),
    IN_TRANSIT("in_transit"),
    OUT_FOR_DELIVERY("out_for_delivery"),
    DELIVERED("delivered"),
    ;

    companion object {
        fun fromWire(value: String?): ManualShipmentStatus = entries.firstOrNull { it.wireValue == value } ?: IN_TRANSIT
    }
}
