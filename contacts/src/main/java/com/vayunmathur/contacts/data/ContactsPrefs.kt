package com.vayunmathur.contacts.data

import android.content.Context
import android.content.SharedPreferences
import com.vayunmathur.contacts.domain.SimIdentity
import com.vayunmathur.contacts.domain.SimRecord

/**
 * The contacts module's single preferences owner. Holds the local favourite-SIM overlay:
 * SIM `EF_ADN` records have no `STARRED` column, so a SIM contact's favourite flag is
 * stored locally, keyed by `(subscriptionId, recordNumber)` when slot-addressed, else by
 * legacy raw ICC `_id`, else by whole-record content.
 */
class ContactsPrefs(
    private val prefs: SharedPreferences,
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE),
    )

    /** Stored favourite SIM keys; a corrupted value reads as no favourites. */
    fun favoriteSimKeys(): Set<String> =
        try {
            prefs.getStringSet(KEY_FAVORITE_SIM_KEYS, emptySet())?.toSet().orEmpty()
        } catch (_: ClassCastException) {
            emptySet()
        }

    fun isFavoriteSimContact(sc: SimContact): Boolean = isFavoriteSimRecord(sc.toSimRecord())

    fun isFavoriteSimRecord(record: SimRecord): Boolean {
        val stored = favoriteSimKeys()
        return SimIdentity.allMatchingFavoriteKeys(record).any { it in stored }
    }

    /** Records [isFavorite] for [sc]; clearing removes both primary and any legacy matching keys. */
    fun setFavoriteSimContact(
        sc: SimContact,
        isFavorite: Boolean,
    ) = setFavoriteSimRecord(sc.toSimRecord(), isFavorite)

    /** Records [isFavorite] for [record]. */
    fun setFavoriteSimRecord(
        record: SimRecord,
        isFavorite: Boolean,
    ) {
        val current = favoriteSimKeys()
        val updated =
            if (isFavorite) {
                current + SimIdentity.favoriteKeyFor(record)
            } else {
                current - SimIdentity.allMatchingFavoriteKeys(record)
            }
        prefs.edit().putStringSet(KEY_FAVORITE_SIM_KEYS, updated).apply()
    }

    /** Migrates a favourite key when an edited legacy SIM record changes its content key. */
    fun migrateFavorite(
        oldRecord: SimRecord,
        newRecord: SimRecord,
        isFavorite: Boolean,
    ) {
        val current = favoriteSimKeys() - SimIdentity.allMatchingFavoriteKeys(oldRecord)
        val updated =
            if (isFavorite) {
                current + SimIdentity.favoriteKeyFor(newRecord)
            } else {
                current - SimIdentity.allMatchingFavoriteKeys(newRecord)
            }
        prefs.edit().putStringSet(KEY_FAVORITE_SIM_KEYS, updated).apply()
    }

    /** Preference file and key constants plus key derivation for SIM favourites. */
    companion object {
        private const val FILE_NAME = "contacts_prefs"
        private const val KEY_FAVORITE_SIM_KEYS = "favorite_sim_keys"

        /** Primary local key for one SIM row. */
        fun favoriteKeyFor(sc: SimContact): String = SimIdentity.favoriteKeyFor(sc.toSimRecord())
    }
}
