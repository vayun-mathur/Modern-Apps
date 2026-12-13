package com.vayunmathur.communicate.data

import android.Manifest
import android.content.Context
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils

private const val MIN_MATCH_DIGITS = 7

private data class ContactPhoneEntry(
    val rawNumber: String,
    val trimmedDigits: String,
    val displayName: String,
)

/**
 * In-memory phone-number to display-name index populated from a single
 * [ContactsContract.CommonDataKinds.Phone.CONTENT_URI] query so thread-list
 * loads avoid N+1 [ContactsContract.PhoneLookup] IPCs per thread/participant.
 *
 * When the batch query itself fails (null cursor or provider error on an
 * unusual OEM), lookups fall back to [CommunicateRepository.findContactName].
 * When the batch query succeeds, misses stay in memory with zero extra IPCs.
 */
internal class ContactNameLookup private constructor(
    private val byDigits: Map<String, String>,
    private val byLast7: Map<String, List<ContactPhoneEntry>>,
    private val byExact: Map<String, String>,
    private val providerFallback: ((String) -> String?)?,
) {
    /** Resolve [number] to a saved contact's display name, or null when unknown. */
    fun resolve(number: String): String? {
        val trimmed = number.trim()
        if (trimmed.isEmpty()) return null
        providerFallback?.let { return it(trimmed) }
        val digits = trimmed.filter { it.isDigit() }
        if (digits.isEmpty()) return byExact[trimmed.lowercase()]
        byDigits[digits]?.let { return it }
        if (digits.length >= MIN_MATCH_DIGITS) {
            val candidates = byLast7[digits.takeLast(MIN_MATCH_DIGITS)]
            if (candidates != null) {
                val queryTrimmed = digits.trimStart('0')
                for (entry in candidates) {
                    if (matchesNumber(queryTrimmed, entry.trimmedDigits, trimmed, entry.rawNumber)) {
                        return entry.displayName
                    }
                }
            }
        }
        return null
    }

    companion object {
        val EMPTY = ContactNameLookup(emptyMap(), emptyMap(), emptyMap(), providerFallback = null)

        /** Build an index directly from `(rawNumber, displayName)` pairs (useful in unit tests). */
        internal fun fromEntries(entries: Iterable<Pair<String, String>>): ContactNameLookup {
            val byDigits = HashMap<String, String>()
            val byLast7 = HashMap<String, MutableList<ContactPhoneEntry>>()
            val byExact = HashMap<String, String>()
            for ((raw, name) in entries) {
                val cleanRaw = raw.trim()
                val cleanName = name.trim()
                if (cleanRaw.isEmpty() || cleanName.isEmpty()) continue
                val digits = cleanRaw.filter { it.isDigit() }
                if (digits.isEmpty()) {
                    byExact.putIfAbsent(cleanRaw.lowercase(), cleanName)
                } else {
                    byDigits.putIfAbsent(digits, cleanName)
                    if (digits.length >= MIN_MATCH_DIGITS) {
                        byLast7
                            .getOrPut(digits.takeLast(MIN_MATCH_DIGITS)) { ArrayList(1) }
                            .add(ContactPhoneEntry(cleanRaw, digits.trimStart('0'), cleanName))
                    }
                }
            }
            return ContactNameLookup(byDigits, byLast7, byExact, providerFallback = null)
        }

        /** Query `ContactsContract.CommonDataKinds.Phone` once, falling back to `findContactName` only on failure. */
        fun load(context: Context): ContactNameLookup {
            if (!context.hasPermission(Manifest.permission.READ_CONTACTS)) return EMPTY
            val projection =
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                )
            val rows =
                runCatching {
                    context.contentResolver
                        .query(
                            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                            projection,
                            null,
                            null,
                            null,
                        )?.use { cursor ->
                            val nameIdx =
                                cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
                            val numberIdx =
                                cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                            if (nameIdx < 0 || numberIdx < 0) return@use null
                            val collected = ArrayList<Pair<String, String>>(cursor.count.coerceAtLeast(0))
                            while (cursor.moveToNext()) {
                                val name = cursor.getString(nameIdx)?.trim().orEmpty()
                                val number = cursor.getString(numberIdx)?.trim().orEmpty()
                                if (name.isNotEmpty() && number.isNotEmpty()) {
                                    collected.add(number to name)
                                }
                            }
                            collected
                        }
                }.getOrNull()
            return if (rows != null) {
                fromEntries(rows)
            } else {
                ContactNameLookup(
                    byDigits = emptyMap(),
                    byLast7 = emptyMap(),
                    byExact = emptyMap(),
                    providerFallback = { CommunicateRepository.findContactName(context, it) },
                )
            }
        }
    }
}

@Suppress("DEPRECATION")
private fun matchesNumber(
    queryTrimmed: String,
    candidateTrimmed: String,
    queryRaw: String,
    candidateRaw: String,
): Boolean {
    if (queryTrimmed.length >= MIN_MATCH_DIGITS && candidateTrimmed.length >= MIN_MATCH_DIGITS) {
        if (queryTrimmed.endsWith(candidateTrimmed) || candidateTrimmed.endsWith(queryTrimmed)) {
            return true
        }
    }
    return runCatching { PhoneNumberUtils.compare(candidateRaw, queryRaw) }.getOrDefault(false)
}

internal fun CommunicateRepository.loadContactNameLookup(context: Context): ContactNameLookup =
    ContactNameLookup.load(context)
