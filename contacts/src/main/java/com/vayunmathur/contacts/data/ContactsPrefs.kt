package com.vayunmathur.contacts.data

import android.content.Context
import android.content.SharedPreferences

/**
 * The contacts module's single preferences owner (root AGENTS: exactly one
 * `<App>Prefs` in `data/`). Currently it holds only the favourite-SIM overlay
 * (#970): ADN has no STARRED column, so a physical SIM contact's favourite
 * flag lives locally instead of on the card.
 *
 * A favourite is keyed by subscription + raw ICC `_id` when the provider
 * exposes an _id (>= 0), so duplicated entries favourite independently;
 * otherwise it falls back to subscription + whole-record content. Editing a
 * row may change its content key — keys are deliberately not migrated.
 */
class ContactsPrefs(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
    )

    /** Stored favourite SIM keys; a corrupted value reads as no favourites. */
    fun favoriteSimKeys(): Set<String> = try {
        prefs.getStringSet(KEY_FAVORITE_SIM_KEYS, emptySet())?.toSet().orEmpty()
    } catch (_: ClassCastException) {
        emptySet()
    }

    fun isFavoriteSimContact(sc: SimContact): Boolean = favoriteKeyFor(sc) in favoriteSimKeys()

    /** Records [isFavorite] for [sc]'s key; removing is the un-favourite path. */
    fun setFavoriteSimContact(sc: SimContact, isFavorite: Boolean) {
        val key = favoriteKeyFor(sc)
        val updated = if (isFavorite) favoriteSimKeys() + key else favoriteSimKeys() - key
        prefs.edit().putStringSet(KEY_FAVORITE_SIM_KEYS, updated).apply()
    }

    companion object {
        private const val FILE_NAME = "contacts_prefs"
        private const val KEY_FAVORITE_SIM_KEYS = "favorite_sim_keys"

        /** Stable local key for one SIM row (see class doc for the _id/content rule). */
        fun favoriteKeyFor(sc: SimContact): String = if (sc.id >= 0L) {
            "id|${sc.subscriptionId}|${sc.id}"
        } else {
            "content|${sc.subscriptionId}|${sc.name}|${sc.number}|${sc.emails}|${sc.anrs}"
        }
    }
}
