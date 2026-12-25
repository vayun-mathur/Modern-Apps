package com.vayunmathur.contacts.domain

/**
 * Pure SIM/eSIM field normalization, record deduplication, stable synthetic ID
 * assignment, and local favourite-key policies.
 */
object SimIdentity {
    /** Base for legacy content-hashed synthetic SIM contact IDs (negative, below -1e9). */
    const val LEGACY_SYNTHETIC_ID_BASE: Long = -1_000_000_000L

    /** Base for collision-free slot-addressed SIM contact IDs (strictly below legacy range). */
    const val SLOT_SYNTHETIC_ID_BASE: Long = -6_000_000_000L

    private const val HASH_MASK: Long = 0xFFFFFFFFL
    private const val SLOT_FALLBACK_ID_BASE: Long = -100_000_000_000L
    private const val MAX_INLINE_SUB_ID: Int = 0xFFFF
    private const val MAX_INLINE_RECORD_NUMBER: Int = 0xFFFFF
    private const val SUB_ID_SHIFT: Int = 20

    /**
     * Normalises one delimited ICC ADN field (`,` for emails, `:` for ANRs):
     * strips whitespace and EF fixed-length record padding (`0x00` / `0xFF` / `0xFFFF`)
     * from every segment, drops empty segments caused by trailing separators, and
     * re-joins non-empty segments without a trailing separator.
     */
    fun normalizeDelimited(
        raw: String?,
        separator: Char,
    ): String? =
        raw
            ?.split(separator)
            ?.map { it.trimEfPadding() }
            ?.filter { it.isNotEmpty() }
            ?.joinToString(separator.toString())
            ?.takeIf { it.isNotEmpty() }

    /** First clean email address from a delimited SIM email string, or null when empty. */
    fun normalizeEmail(raw: String?): String? = normalizeDelimited(raw, ',')?.substringBefore(',')

    /** All non-empty clean email addresses from a delimited SIM email string. */
    fun splitDelimitedEmails(raw: String?): List<String> =
        normalizeDelimited(raw, ',')?.split(',')?.filter { it.isNotEmpty() }.orEmpty()

    /** Trims whitespace and SIM EF padding bytes surfaced as U+0000, U+00FF, or U+FFFF. */
    fun String.trimEfPadding(): String =
        trim { it.isWhitespace() || it == '\u0000' || it == '\u00FF' || it == '\uFFFF' }

    /** Normalizes a phone string to dialable digits and leading `+` for loose comparisons. */
    fun normalizePhoneDigits(raw: String): String = raw.filter { it.isDigit() || it == '+' }.trim()

    /** Sanitizes a phone number for SIM `EF_ADN` storage and equality comparisons. */
    fun sanitizeSimPhoneNumber(raw: String): String = SimAdnPolicy.sanitizePhoneNumber(raw)

    /** True when [id] lies in the slot-addressed synthetic SIM ID range (strictly below [SLOT_SYNTHETIC_ID_BASE]). */
    fun isSlotSyntheticId(id: Long): Boolean = id < SLOT_SYNTHETIC_ID_BASE

    /**
     * Deduplicates re-reads of the same SIM row while preserving distinct content-identical
     * entries that occupy different slots or legacy raw `_id`s.
     */
    fun deduplicateRecords(records: List<SimRecord>): List<SimRecord> =
        records.distinctBy { record ->
            when {
                record.hasSlotAddress -> "slot|${record.subscriptionId}|${record.recordNumber}"
                record.rawId >= 0L -> "id|${record.subscriptionId}|${record.rawId}"
                else -> contentKey(record)
            }
        }

    /**
     * Deterministic negative contact ID for [record].
     *
     * Slot-addressed records (`recordNumber > 0`) receive an injective ID keyed purely on
     * `(subscriptionId, recordNumber)` so edits never change the contact ID. Legacy
     * records without a slot number use an occurrence-distinct content hash.
     */
    fun syntheticIdFor(
        record: SimRecord,
        occurrence: Int = 0,
    ): Long {
        if (record.hasSlotAddress) {
            val subId = record.subscriptionId ?: 0
            val slot = record.recordNumber ?: 1
            if (subId in 0..MAX_INLINE_SUB_ID && slot in 1..MAX_INLINE_RECORD_NUMBER) {
                val packed = (subId.toLong() shl SUB_ID_SHIFT) or slot.toLong()
                return SLOT_SYNTHETIC_ID_BASE - packed
            }
            val hash = "slot|$subId|$slot".hashCode().toLong() and HASH_MASK
            return SLOT_FALLBACK_ID_BASE - hash
        }
        val base = contentKey(record)
        val key = if (occurrence <= 0) base else "$base|occ=$occurrence"
        return LEGACY_SYNTHETIC_ID_BASE - (key.hashCode().toLong() and HASH_MASK)
    }

    /**
     * Assigns distinct synthetic IDs for [records] in cursor order. Slot-addressed rows keep
     * their stable slot ID; content-identical legacy rows receive occurrence-distinct IDs.
     */
    fun syntheticIdsFor(records: List<SimRecord>): List<Long> {
        val seenLegacy = mutableMapOf<Long, Int>()
        return records.map { record ->
            if (record.hasSlotAddress) {
                syntheticIdFor(record)
            } else {
                val base = syntheticIdFor(record)
                val occurrence = seenLegacy.getOrDefault(base, 0)
                seenLegacy[base] = occurrence + 1
                syntheticIdFor(record, occurrence)
            }
        }
    }

    /** Index of the record in [records] whose synthetic ID equals [id], or -1 if absent. */
    fun findRecordIndexForId(
        records: List<SimRecord>,
        id: Long,
    ): Int = syntheticIdsFor(records).indexOf(id)

    /** Primary local favourite-overlay key for [record]. */
    fun favoriteKeyFor(record: SimRecord): String =
        when {
            record.hasSlotAddress -> "slot|${record.subscriptionId}|${record.recordNumber}"
            record.rawId >= 0L -> "id|${record.subscriptionId}|${record.rawId}"
            else -> contentKey(record)
        }

    /**
     * All favourite-overlay keys that match [record], including legacy `id|` and `content|`
     * keys so favourites saved before slot addressing remain recognised and removable.
     */
    fun allMatchingFavoriteKeys(record: SimRecord): Set<String> =
        buildSet {
            add(favoriteKeyFor(record))
            if (record.hasSlotAddress) {
                if (record.rawId >= 0L) add("id|${record.subscriptionId}|${record.rawId}")
                add(contentKey(record))
            }
        }

    private fun contentKey(record: SimRecord): String =
        "content|${record.subscriptionId}|${record.name}|${record.number}|${record.emails}|${record.anrs}"
}
