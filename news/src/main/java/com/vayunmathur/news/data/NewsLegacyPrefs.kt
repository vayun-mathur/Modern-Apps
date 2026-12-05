package com.vayunmathur.news.data

import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey

/**
 * Retired preference keys from removed features. These are not
 * preferences: no code reads their values or writes new ones. They
 * exist only so [NewsPrefs.clearLegacySourcePrefs] — the app's sole
 * DataStore opener — can delete any value an old install left behind
 * under these names on upgrade. Keeping them here, outside the
 * current-preferences owner, means [NewsPrefs] exposes no state for
 * features that no longer exist.
 */
internal object NewsLegacyPrefs {
    val DISABLED_SOURCES = stringSetPreferencesKey("disabled_sources")
    val FEED_SORT = stringPreferencesKey("feed_sort")
}
