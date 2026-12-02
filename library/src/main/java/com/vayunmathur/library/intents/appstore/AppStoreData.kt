package com.vayunmathur.library.intents.appstore

import kotlinx.serialization.Serializable

/**
 * Shared wire DTOs for appstore's cross-app assistant intents
 * ([com.vayunmathur.library.util.AssistantIntent]): `SearchAppsIntent` and
 * `GetUpdatesIntent` in `com.vayunmathur.appstore.intents`, answered only for
 * a co-signed caller behind
 * `com.vayunmathur.appstore.permissions.ACCESS_APPSTORE`.
 *
 * Read-only by design: these DTOs can search the local catalogue and report
 * which installed apps have updates. They carry no install, update,
 * uninstall, download or purchase action — installs stay signature-verified,
 * user-reviewed acts in the AppStore app itself.
 *
 * Every field has a default so older/newer callers can omit fields without
 * breaking decode (library DTO-compat rule). Caps (search limit, summary
 * length, update names) are enforced provider-side in the appstore intents,
 * not just in the tool catalogue text.
 */

/** Search the catalogue for [query]; the provider clamps [limit] to 1..10. */
@Serializable
data class AppStoreSearchQuery(
    val query: String = "",
    val limit: Int = 5,
)

/**
 * One catalogue hit: the app [name] plus a short [summary] (provider-capped
 * at 120 chars). [packageName] is the stable id of the listing.
 */
@Serializable
data class AppHitData(
    val packageName: String = "",
    val name: String = "",
    val summary: String = "",
)

/**
 * Available-updates summary: [count] is the total number of installed apps
 * with an update available; [names] holds at most the first 10 of their
 * names, so a large update list never floods the model.
 */
@Serializable
data class AppUpdatesData(
    val count: Int = 0,
    val names: List<String> = emptyList(),
)
