package com.vayunmathur.library.wearlink.wallet

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Phone <-> watch sync protocol for the Wallet watch experience.
 *
 * Shared by both sides of the single merged `:wallet` APK through
 * `:library:wearlink`; the golden-JSON tests in `:wallet` pin this wire
 * format. Passes belong on the watch (gate/day-of use), so the watch is
 * read-only: it renders passes and barcodes fully offline and never
 * originates a pass change.
 *
 * Transport (Watch conduit client, `WearLinkClientNode`, appId `wallet`):
 * - Data items: [SNAPSHOT_PATH] phone -> watch (bounded pass snapshot).
 * - Messages: [REQUEST_SYNC_PATH] watch -> phone (ask for a fresh
 *   snapshot) and `/wallet/open-on-phone` watch -> phone (pass id payload,
 *   handled by the phone sync listener or the manifest open receiver).
 * This app holds no Bluetooth permission; with the Watch app absent the
 * node reports NotInstalled/Unavailable and sync idles.
 *
 * Caps (enforced by [buildWalletSnapshot]): at most [MAX_PASSES] passes,
 * at most [MAX_JSON_BYTES] of JSON, per pass at most
 * [MAX_PRIMARY_FIELDS]/[MAX_SECONDARY_FIELDS]/[MAX_OTHER_FIELDS] fields
 * per group with label/value capped at [MAX_FIELD_LABEL_CHARS]/
 * [MAX_FIELD_VALUE_CHARS], org/description/logo capped at
 * [MAX_ORG_CHARS]/[MAX_TEXT_CHARS], barcode message at
 * [MAX_BARCODE_MESSAGE_CHARS]. The phone orders passes upcoming-first
 * (expired last) before building; the builder preserves that order and
 * drops from the end when caps bite, so day-of passes survive longest.
 */
object WalletWearProtocol {
    /** Data-item path (phone -> watch): the [WalletWearSnapshot] JSON. */
    const val SNAPSHOT_PATH = "/wallet/passes"

    /** Message path (watch -> phone): ask the phone to publish a fresh snapshot. */
    const val REQUEST_SYNC_PATH = "/wallet/request-sync"

    /** Most passes in one snapshot; a watch renders a short day-of list. */
    const val MAX_PASSES = 30

    /** Largest snapshot JSON in UTF-8 bytes. */
    const val MAX_JSON_BYTES = 90_000

    const val MAX_PRIMARY_FIELDS = 4
    const val MAX_SECONDARY_FIELDS = 4
    const val MAX_OTHER_FIELDS = 8
    const val MAX_FIELD_LABEL_CHARS = 60
    const val MAX_FIELD_VALUE_CHARS = 200
    const val MAX_ORG_CHARS = 80
    const val MAX_TEXT_CHARS = 120
    const val MAX_BARCODE_MESSAGE_CHARS = 1_024
    const val MAX_BARCODE_FORMAT_CHARS = 40
    const val MAX_DATE_CHARS = 40

    /** Wire JSON: unknown keys ignored so a newer side never breaks an older one. */
    val json: Json = Json { ignoreUnknownKeys = true }
}

/** One pass field (label/value), capped for the watch. */
@Serializable
data class WearPassField(
    val label: String = "",
    val value: String = "",
)

/** One pass trimmed to watch size. [id] is the phone pass row id (`passTypeIdentifier:serialNumber`). */
@Serializable
data class WearPass(
    val id: String,
    val kind: String = "",
    val organizationName: String = "",
    val description: String = "",
    val logoText: String = "",
    val primaryFields: List<WearPassField> = emptyList(),
    val secondaryFields: List<WearPassField> = emptyList(),
    /** Auxiliary + back fields, for the watch detail screen. */
    val otherFields: List<WearPassField> = emptyList(),
    val relevantDate: String = "",
    val expirationDate: String = "",
    /** Epoch millis of [expirationDate], or null when unset/unparseable; drives expired dimming. */
    val expirationAtMillis: Long? = null,
    val backgroundColor: String = "",
    val foregroundColor: String = "",
    val barcodeFormat: String = "",
    val barcodeMessage: String = "",
)

/** The phone's bounded pass snapshot for the watch ([WalletWearProtocol.SNAPSHOT_PATH]). */
@Serializable
data class WalletWearSnapshot(
    val generatedAtMillis: Long = 0L,
    /** Passes in phone order: upcoming first, expired last. */
    val passes: List<WearPass> = emptyList(),
    /** True when the count/byte caps dropped passes. */
    val truncated: Boolean = false,
)

/** True when this pass is expired at [nowMs] (no expiration date means never expired). */
fun WearPass.isExpiredAt(nowMs: Long): Boolean {
    val expiry = expirationAtMillis ?: return false
    return expiry < nowMs
}

private fun WearPass.capped(): WearPass =
    copy(
        organizationName = organizationName.take(WalletWearProtocol.MAX_ORG_CHARS),
        description = description.take(WalletWearProtocol.MAX_TEXT_CHARS),
        logoText = logoText.take(WalletWearProtocol.MAX_TEXT_CHARS),
        primaryFields = primaryFields.take(WalletWearProtocol.MAX_PRIMARY_FIELDS).map { it.capped() },
        secondaryFields = secondaryFields.take(WalletWearProtocol.MAX_SECONDARY_FIELDS).map { it.capped() },
        otherFields = otherFields.take(WalletWearProtocol.MAX_OTHER_FIELDS).map { it.capped() },
        relevantDate = relevantDate.take(WalletWearProtocol.MAX_DATE_CHARS),
        expirationDate = expirationDate.take(WalletWearProtocol.MAX_DATE_CHARS),
        barcodeFormat = barcodeFormat.take(WalletWearProtocol.MAX_BARCODE_FORMAT_CHARS),
        barcodeMessage = barcodeMessage.take(WalletWearProtocol.MAX_BARCODE_MESSAGE_CHARS),
    )

private fun WearPassField.capped(): WearPassField =
    copy(
        label = label.take(WalletWearProtocol.MAX_FIELD_LABEL_CHARS),
        value = value.take(WalletWearProtocol.MAX_FIELD_VALUE_CHARS),
    )

/**
 * Builds a bounded snapshot from [candidates] in caller order (the phone
 * passes upcoming-first, expired last): field/text caps applied, then
 * [WalletWearProtocol.MAX_PASSES] and [WalletWearProtocol.MAX_JSON_BYTES]
 * enforced by dropping from the end.
 */
fun buildWalletSnapshot(
    candidates: List<WearPass>,
    generatedAtMillis: Long,
): WalletWearSnapshot {
    val capped = candidates.filter { it.id.isNotBlank() }.map { it.capped() }
    var kept = capped.take(WalletWearProtocol.MAX_PASSES)
    var truncated = kept.size < capped.size
    var snapshot = WalletWearSnapshot(generatedAtMillis = generatedAtMillis, passes = kept, truncated = truncated)
    while (kept.isNotEmpty() &&
        WalletWearProtocol.json.encodeToString(snapshot).encodeToByteArray().size > WalletWearProtocol.MAX_JSON_BYTES
    ) {
        kept = kept.dropLast(1)
        truncated = true
        snapshot = snapshot.copy(passes = kept, truncated = truncated)
    }
    return snapshot
}

/** Orders passes for the watch: non-expired first (snapshot order kept), expired last and dimmed. */
fun orderWearPasses(
    passes: List<WearPass>,
    nowMs: Long,
): List<WearPass> =
    passes.sortedWith(compareBy { if (it.isExpiredAt(nowMs)) 1 else 0 })
