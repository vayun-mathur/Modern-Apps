package com.vayunmathur.library.ui

import com.vayunmathur.library.util.BackupFormat

/**
 * A value plus the way to change it, handed to a settings row.
 *
 * This is the only persistence seam the settings system knows. An app's
 * `<App>Prefs` owner (the one class in that app allowed to open its
 * DataStore) reads its flows into [value] and turns [onValueChange] into
 * its suspending setter, usually from the hosting screen or ViewModel.
 * `library/ui` never opens a DataStore, reads a file, or names a
 * preference key, so the same rows work over DataStore, SharedPreferences,
 * a Room column, or plain in-memory state in a preview.
 */
class SettingsBinding<T>(
    val value: T,
    val onValueChange: (T) -> Unit,
)

/** Builds a [SettingsBinding] without naming the class at the call site. */
fun <T> settingsBinding(
    value: T,
    onValueChange: (T) -> Unit,
): SettingsBinding<T> = SettingsBinding(value, onValueChange)

/**
 * The `ds` argument of [SettingsPage]: what an app hands the page so the
 * page can offer backup/restore without knowing the app's storage.
 *
 * An app's prefs owner implements this beside its keys. Only
 * [backupFormat] is required by the page today: when
 * [SettingsPage]'s `importExport` flag is on and this returns non-null,
 * the page renders its backup section from that format (the same
 * [BackupFormat] the in-app [BackupButtons] consume, so platform backup
 * and in-app export cannot drift into different file sets). Return null
 * (the default) for an app whose data must never leave through this
 * page, and the section is simply absent.
 */
interface SettingsDataStore {
    /** Format for the import/export section, or null to offer none. */
    val backupFormat: BackupFormat?
        get() = null
}
