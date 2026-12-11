package com.vayunmathur.appstore.domain

/**
 * A system request to restore one archived app, parsed without Android types
 * so the parsing and the provenance decision are unit-tested directly.
 *
 * Platform contract (all of it API 35+, verified against the local SDK stubs
 * in `~/Android/Sdk/platforms/android-37.1` — `android.jar`,
 * `android-stubs-src.jar` and `data/api-versions.xml`, which mark every API
 * below `since="35"`):
 *
 *  - When the user taps an archived app, the system sends the broadcast
 *    [ACTION_UNARCHIVE_PACKAGE] (`android.intent.action.UNARCHIVE_PACKAGE`,
 *    `Intent.ACTION_UNARCHIVE_PACKAGE` since 35) to the package's
 *    responsible installer — the update owner, or the installing package
 *    when there is no update owner (`PackageInstaller.requestUnarchive`).
 *  - That broadcast carries the package in
 *    `PackageInstaller.EXTRA_UNARCHIVE_PACKAGE_NAME`
 *    ("android.content.pm.extra.UNARCHIVE_PACKAGE_NAME"), the unarchive id
 *    in `PackageInstaller.EXTRA_UNARCHIVE_ID`
 *    ("android.content.pm.extra.UNARCHIVE_ID") and, when set,
 *    `PackageInstaller.EXTRA_UNARCHIVE_ALL_USERS`.
 *  - The installer must answer with
 *    `PackageInstaller.reportUnarchivalStatus` (or the equivalent
 *    `reportUnarchivalState`): `UNARCHIVAL_OK` before any longer
 *    asynchronous work such as a download, otherwise one of the
 *    `UNARCHIVAL_ERROR_*` / `UNARCHIVAL_GENERIC_ERROR` codes.
 *  - The installer then supplies the APK itself: it re-downloads the app
 *    and commits a normal install session whose `SessionParams` carry
 *    `setUnarchiveId(id)` (since 35), which is what makes the system
 *    restore the archived user data instead of treating the install as
 *    fresh. The platform does not re-download anything on its own.
 *  - Archived state is queryable via `PackageManager.getArchivedPackage`
 *    (since 35, null when not archived) and packages are listed with
 *    `PackageManager.MATCH_ARCHIVED_PACKAGES`; a caller asks an installer
 *    to restore via `PackageInstaller.requestUnarchive`, whose status
 *    arrives through `PackageInstaller.EXTRA_UNARCHIVE_STATUS`.
 */
data class UnarchiveRequest(
    val packageName: String,
    val unarchiveId: Int,
    val allUsers: Boolean,
) {
    /** Holds API-35 unarchive action/extra constants and pure parsing/provenance helpers. */
    companion object {
        /** `Intent.ACTION_UNARCHIVE_PACKAGE` (API 35+), pinned as a literal. */
        const val ACTION_UNARCHIVE_PACKAGE: String = "android.intent.action.UNARCHIVE_PACKAGE"

        /** `PackageInstaller.EXTRA_UNARCHIVE_PACKAGE_NAME` (API 35+). */
        const val EXTRA_PACKAGE_NAME: String = "android.content.pm.extra.UNARCHIVE_PACKAGE_NAME"

        /** `PackageInstaller.EXTRA_UNARCHIVE_ID` (API 35+). */
        const val EXTRA_UNARCHIVE_ID: String = "android.content.pm.extra.UNARCHIVE_ID"

        /** `PackageInstaller.EXTRA_UNARCHIVE_ALL_USERS` (API 35+). */
        const val EXTRA_ALL_USERS: String = "android.content.pm.extra.UNARCHIVE_ALL_USERS"

        /**
         * Parse one broadcast, or null when it is not a well-formed
         * unarchive request: wrong action, no package, or no unarchive id
         * (the system always sends a non-negative id, and a request
         * without one cannot be answered or installed against).
         */
        fun parse(
            action: String?,
            packageName: String?,
            unarchiveId: Int,
            allUsers: Boolean,
        ): UnarchiveRequest? {
            if (action != ACTION_UNARCHIVE_PACKAGE) return null
            val pkg = packageName?.takeIf { it.isNotBlank() } ?: return null
            if (unarchiveId < 0) return null
            return UnarchiveRequest(pkg, unarchiveId, allUsers)
        }

        /**
         * Whether this store may act on [request]: the package must still
         * be archived and the OS installer record must name this store
         * (installer of record or update owner, the same comparison
         * [UpdateEligibility] makes for bulk updates). The system only
         * addresses the broadcast to the responsible installer, so this is
         * a defence-in-depth check against a spoofed broadcast to the
         * exported receiver — a package we never installed is never
         * re-downloaded by us.
         */
        fun shouldRestore(
            isArchived: Boolean,
            installerPackage: String?,
            updateOwnerPackage: String?,
            ownPackage: String,
        ): Boolean = isArchived &&
            UpdateEligibility.installedByStore(installerPackage, updateOwnerPackage, ownPackage)
    }
}
