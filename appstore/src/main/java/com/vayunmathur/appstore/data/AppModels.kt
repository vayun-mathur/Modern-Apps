package com.vayunmathur.appstore.data
import com.vayunmathur.appstore.platform.reason

import android.content.Context
import com.vayunmathur.appstore.domain.SearchRanking
import com.vayunmathur.library.network.BundledTrust
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import kotlinx.serialization.Serializable
import javax.net.ssl.SSLSocketFactory

/** The catalog source an app listing came from. */
enum class AppSource {
    /** This monorepo's own repository, signed with the same key as this app. */
    MODERN_APPS,
    FDROID,
    PLAYSTORE,

    /**
     * IzzyOnDroid, consumed from our pre-filtered first-party mirror at
     * `static.maproj.org/mirrors/izzy/repo`. The mirror server filters upstream
     * listings against independent reproducibility logs before signing and
     * publishing. Off by default.
     */
    IZZY,

    /**
     * Accrescent, consumed from our pre-filtered, verified first-party mirror at
     * `static.maproj.org/mirrors/accrescent/repo`. The mirror server verifies
     * Accrescent's upstream allowlist and signing certificates before publishing
     * a signed F-Droid v2 index (with split APKs where applicable) under our
     * first-party release key. Off by default.
     */
    ACCRESCENT,

    /**
     * This store's own Play mirror: a curated allowlist of free-but-proprietary apps
     * (e.g. WhatsApp) fetched from Google Play by the server, stored on R2, and published
     * as a signed F-Droid-format repo. Consumed exactly like the other offline repos —
     * no Google contact at runtime. Per-version signer keys + APK hashes come from the
     * signed index, so installs verify end to end.
     */
    PROPRIETARY,

    /**
     * Watch faces: every Watch Face Format face in this repo, from the
     * server-published Watch Faces repository (a signed F-Droid-format
     * repo like the other first-party ones). The faces install only on a
     * watch, so the source — option and listings alike — is shown only
     * while a watch is connected. On by default like the other
     * first-party sources; the connection gate is separate from this
     * switch (see [com.vayunmathur.appstore.data.WatchFaces.visible]).
     */
    WATCH_FACES;

    /** Provides defaults for a fresh install, including its enabled sources. */
    companion object {
        /**
         * Sources switched on for a fresh install: the first-party repos
         * plus Watch Faces — everything third-party is opt-in via Sources
         * settings. Watch Faces additionally needs a connected watch
         * before anything it offers is shown.
         */
        val DEFAULT_ENABLED: Set<AppSource> = setOf(MODERN_APPS, PROPRIETARY, WATCH_FACES)

        /**
         * Precedence when more than one source offers the same package, most preferred first.
         *
         * Below is a provenance preference rather than a security ranking (see
         * [com.vayunmathur.appstore.data.security.TrustProfile]): catalogue rows carry a
         * publisher key and a hash a download can be checked against, and Modern Apps rows are
         * signed with this store's own key.
         */
        val PRIORITY: List<AppSource> =
            listOf(MODERN_APPS, PROPRIETARY, WATCH_FACES, ACCRESCENT, FDROID, IZZY, PLAYSTORE)

        /**
         * Sources the user may switch off, in [PRIORITY] order (the order the sources screen
         * lists them).
         */
        val TOGGLEABLE: List<AppSource> = PRIORITY
    }
}

/**
 * Rank of this source in [AppSource.PRIORITY]; lower wins. A source missing from the list
 * sorts last rather than first, so forgetting to place a new one cannot silently promote it
 * above every other source.
 */
val AppSource.priority: Int
    get() = AppSource.PRIORITY.indexOf(this).takeIf { it >= 0 } ?: AppSource.PRIORITY.size

/** One app unified across catalog sources for display and install. */
data class UnifiedApp(
    val packageName: String,
    val source: AppSource,
    val name: String,
    val summary: String = "",
    val description: String = "",
    val iconUrl: String? = null,
    val author: String? = null,
    val categories: List<String> = emptyList(),
    val versionName: String? = null,
    val versionCode: Long = 0L,
    val sizeBytes: Long = 0L,
    val apkUrl: String? = null,
    val targetSdk: Int? = null,
    /**
     * True when this exact version (packageName + versionCode) was independently
     * reproduced bit-for-bit. Both the F-Droid and IzzyOnDroid first-party mirrors
     * pre-filter against upstream reproducibility logs before signing and publishing,
     * so every row imported from those mirrors carries this badge.
     */
    val reproducible: Boolean = false,
    val license: String? = null,
    val website: String? = null,
    val sourceCode: String? = null,
    val whatsNew: String? = null,
    val addedTimestamp: Long = 0L,
    val lastUpdated: Long = 0L,
    val antiFeatures: List<String> = emptyList(),
    val repoUrl: String? = null,
    val offerType: Int = 0,
    val containsSplit: Boolean = false,
    /**
     * Sibling APKs that must install in the same session as [apkUrl] (split-set
     * versions: base + config splits sharing one versionCode). Empty for
     * monolithic APKs. URLs are absolute; each carries its own hash/size for
     * per-file verification — see `InstallCoordinator.installFromUrl`.
     */
    val splitFiles: List<SplitFile> = emptyList(),
    val isFree: Boolean = true,
    /** Listing screenshots, in the order the source published them. */
    val screenshots: List<String> = emptyList(),
    /**
     * TV screenshots, where the source publishes a separate set (F-Droid's `tv` set).
     * Shown on TV in place of [screenshots], which are phone-aspect and jump between
     * ratios when mixed. Empty when the source publishes no TV set.
     */
    val tvScreenshots: List<String> = emptyList(),
    /** Wide header image, where the source publishes one. */
    val featureGraphic: String? = null,
    /** Average star rating, 0..5. Null when the source doesn't publish one. */
    val rating: Float? = null,
    /** How many ratings [rating] is an average of, 0 when unknown. */
    val ratingCount: Long = 0L,
    /** Install count as the source reports it, 0 when unknown. */
    val installs: Long = 0L,
    /** Human-readable release date from the source, e.g. "Jul 28, 2026". */
    val updatedOn: String? = null,
    /** Age rating label, e.g. "Everyone" / "PEGI 3". */
    val contentRating: String? = null,
    val privacyPolicyUrl: String? = null,
    val containsAds: Boolean = false,
    /** Permission names the listing declares, before install. */
    val permissions: List<String> = emptyList(),
    /**
     * Static DEX tracker signatures reported by `index-v2.json` for this version:
     * `null` when not scanned, `emptyList()` when scanned with 0 trackers detected,
     * and non-empty when one or more trackers were found.
     */
    val trackers: List<AppTracker>? = null,
    /**
     * Lowercase-hex SHA-256 fingerprints of the certificates the publisher says this
     * APK is signed with, from a source we authenticated (a JAR-signed F-Droid index).
     * Empty when the source can't tell us — notably Play, where Google holds the key.
     */
    val expectedSigners: List<String> = emptyList(),
    /** Lowercase-hex SHA-256 of the APK itself, when the source publishes one. */
    val apkSha256: String? = null,
    /**
     * Hardware/software features the APK declares via `<uses-feature>` (F-Droid's
     * per-version `features` list; Play's `requiresFeature` where the proto exposes it).
     * Empty when the source publishes none. Used for TV-compat filtering — see
     * [com.vayunmathur.appstore.data.AppProvider.filterTvCompatible] — never as a
     * trust signal.
     */
    val requiredFeatures: List<String> = emptyList(),
    /**
     * Whether this listing is usable on Android TV, as far as the catalogue can tell.
     *
     * True when a TV signal is present (leanback `<uses-feature>`, a TV category, a
     * TV screenshot set); false when the listing positively declares itself
     * phone-only; null when the source says nothing either way (such as Play, whose
     * phone-profile spoof means the server never saw a TV, or a mirror index without
     * authoritative TV signals). A null is *not* a verdict — it means unknown,
     * and the filter treats it as compatible rather than hiding an app for lack of
     * metadata. The install gate ([com.vayunmathur.appstore.data.security.InstallVerifier])
     * re-checks the actual APK regardless.
     */
    val tvCompatible: Boolean? = null,
) {
    /** The single best image to head the detail page with. */
    val heroImage: String? get() = featureGraphic ?: screenshots.firstOrNull()
}

/**
 * One static DEX tracker signature detected in an APK during server-side
 * `index-v2.json` generation.
 */
@Serializable
data class AppTracker(
    val name: String,
    val categories: List<String> = emptyList(),
)

/**
 * One sibling APK of a split-set version ([UnifiedApp.splitFiles]): anything
 * sharing the chosen entry's versionCode. Downloaded and installed in the same
 * [PackageInstaller] session as [UnifiedApp.apkUrl].
 */
data class SplitFile(
    val fileName: String,
    val url: String,
    val sha256: String? = null,
    val size: Long = 0L,
)

/** The fields [SearchRanking] looks at, for a listing from any source. */
fun UnifiedApp.searchCandidate(): SearchRanking.Candidate = SearchRanking.Candidate(
    name = name,
    packageName = packageName,
    author = author.orEmpty(),
    summary = summary,
    popularity = installs,
)

/** Information about an app currently installed on the device. */
data class InstalledInfo(
    val packageName: String,
    val name: String,
    val versionName: String?,
    val versionCode: Long,
    val enabled: Boolean = true,
    /** When the package was last updated on this device, ms since epoch. */
    val lastUpdateTime: Long = 0L,
    /**
     * Last installer of record (`installingPackageName`), null for adb installs.
     * Drives "Update all" skipping packages this store has never touched (#885).
     */
    val installerPackage: String? = null,
    /**
     * Update owner on API 34+ (`updateOwnerPackageName`), null below that or when
     * unset. Survives another store touching the package after us.
     */
    val updateOwnerPackage: String? = null,
    /**
     * Archived on API 35+ (`PackageManager.getArchivedPackage`): the APK is
     * gone but user data is kept, and the app restores via unarchive rather
     * than a fresh install. Always false below API 35.
     */
    val isArchived: Boolean = false,
)

/** A fixed, signed F-Droid-format repository consumed by this store. */
data class RepoDescriptor(
    val url: String,
    val displayName: String,
    val pinnedFingerprint: String,
    val source: AppSource,
    val trustBundle: TrustBundle = TrustBundle.FIRST_PARTY,
    val useSystemTrust: Boolean = false,
    val preFilteredReproducible: Boolean = false,
)

/**
 * The only F-Droid-format repositories this store talks to.
 *
 * Every repository here is served from `static.maproj.org` over [TrustBundle.FIRST_PARTY]
 * (`useSystemTrust = false`) and signed with our pinned first-party release key
 * ([FIRST_PARTY_FINGERPRINT]). Arbitrary third-party F-Droid-format repos are not supported
 * and cannot be added.
 *
 * [FDROID], [IZZY], and [ACCRESCENT] point to our pre-filtered, verified first-party mirrors:
 * the mirror server enforces upstream developer-signing, reproducibility-log, and allowlist
 * verification before signing and publishing each index, eliminating client-side connections
 * to third-party F-Droid, IzzyOnDroid, Codeberg, and Accrescent hosts while keeping on-device
 * `entry.jar` signature pinning, `index-v2.json` SHA-256 verification, APK SHA-256 +
 * signing-certificate verification, and `targetSdk` checks as defense-in-depth.
 *
 * [PROPRIETARY] serves an explicit allowlist of free-but-proprietary apps fetched by the
 * server, pinning each version's developer signing key + APK hash in the signed index so
 * installs verify end to end with no Google contact at runtime.
 *
 * Every source can be switched off (see [AppSource.TOGGLEABLE]); none can be replaced.
 */
object DefaultRepos {
    /** SHA-256 fingerprint of our first-party `static.maproj.org` F-Droid repo signing key. */
    const val FIRST_PARTY_FINGERPRINT =
        "176fcb2525573e5be8e1cb3a496dd97b137e81ca5b887a1d32cb894b4e5717b4"

    val FDROID = RepoDescriptor(
        url = "https://static.maproj.org/mirrors/fdroid/repo",
        displayName = "F-Droid",
        pinnedFingerprint = FIRST_PARTY_FINGERPRINT,
        source = AppSource.FDROID,
        trustBundle = TrustBundle.FIRST_PARTY,
        useSystemTrust = false,
        preFilteredReproducible = true,
    )

    val MODERN_APPS = RepoDescriptor(
        url = "https://static.maproj.org/fdroid/repo",
        displayName = "Modern Apps",
        pinnedFingerprint = FIRST_PARTY_FINGERPRINT,
        source = AppSource.MODERN_APPS,
        trustBundle = TrustBundle.FIRST_PARTY,
        useSystemTrust = false,
        preFilteredReproducible = false,
    )

    val PROPRIETARY = RepoDescriptor(
        url = "https://static.maproj.org/proprietary/repo",
        displayName = "Proprietary",
        pinnedFingerprint = FIRST_PARTY_FINGERPRINT,
        source = AppSource.PROPRIETARY,
        trustBundle = TrustBundle.FIRST_PARTY,
        useSystemTrust = false,
        preFilteredReproducible = false,
    )

    val IZZY = RepoDescriptor(
        url = "https://static.maproj.org/mirrors/izzy/repo",
        displayName = "IzzyOnDroid",
        pinnedFingerprint = FIRST_PARTY_FINGERPRINT,
        source = AppSource.IZZY,
        trustBundle = TrustBundle.FIRST_PARTY,
        useSystemTrust = false,
        preFilteredReproducible = true,
    )

    val ACCRESCENT = RepoDescriptor(
        url = "https://static.maproj.org/mirrors/accrescent/repo",
        displayName = "Accrescent",
        pinnedFingerprint = FIRST_PARTY_FINGERPRINT,
        source = AppSource.ACCRESCENT,
        trustBundle = TrustBundle.FIRST_PARTY,
        useSystemTrust = false,
        preFilteredReproducible = false,
    )

    /**
     * The Watch Faces repository: signed with the same key as the other
     * first-party repos (same pinned fingerprint), published by the server
     * from the face APKs committed in `watch-faces/apks/`.
     */
    val WATCH_FACES = RepoDescriptor(
        url = "https://static.maproj.org/watchfaces/repo",
        displayName = "Watch Faces",
        pinnedFingerprint = FIRST_PARTY_FINGERPRINT,
        source = AppSource.WATCH_FACES,
        trustBundle = TrustBundle.FIRST_PARTY,
        useSystemTrust = false,
        preFilteredReproducible = false,
    )

    /**
     * Variant repositories: same packages as [MODERN_APPS], built for a
     * dedicated form factor (`-PformFactor=watch|spatial|tv`) and signed with
     * the same release key.
     *
     * [WATCH_VARIANTS] and [SPATIAL_VARIANTS] are never catalog sources
     * (never in [ALL]); [VariantRepository] looks packages up there for watch
     * sync and Android XR installs. [TV_VARIANTS] supplies [AppSource.MODERN_APPS]
     * directly in [ALL_TV] on Android TV / Google TV so TV catalog sync receives
     * dual-ABI (`arm64-v8a` + `armeabi-v7a`) leanback APKs.
     */
    val WATCH_VARIANTS = RepoDescriptor(
        url = "https://static.maproj.org/fdroid-watch/repo",
        displayName = "Modern Apps (Watch builds)",
        pinnedFingerprint = FIRST_PARTY_FINGERPRINT,
        source = AppSource.MODERN_APPS,
        trustBundle = TrustBundle.FIRST_PARTY,
        useSystemTrust = false,
        preFilteredReproducible = false,
    )

    /** Spatial (Android XR) counterpart of [WATCH_VARIANTS]. */
    val SPATIAL_VARIANTS = RepoDescriptor(
        url = "https://static.maproj.org/fdroid-spatial/repo",
        displayName = "Modern Apps (Spatial builds)",
        pinnedFingerprint = FIRST_PARTY_FINGERPRINT,
        source = AppSource.MODERN_APPS,
        trustBundle = TrustBundle.FIRST_PARTY,
        useSystemTrust = false,
        preFilteredReproducible = false,
    )

    /** TV (leanback) counterpart of [MODERN_APPS], synced directly on TVs via [ALL_TV]. */
    val TV_VARIANTS = RepoDescriptor(
        url = "https://static.maproj.org/fdroid-tv/repo",
        displayName = "Modern Apps (TV builds)",
        pinnedFingerprint = FIRST_PARTY_FINGERPRINT,
        source = AppSource.MODERN_APPS,
        trustBundle = TrustBundle.FIRST_PARTY,
        useSystemTrust = false,
        preFilteredReproducible = false,
    )

    val ALL: List<RepoDescriptor> =
        listOf(FDROID, MODERN_APPS, PROPRIETARY, IZZY, ACCRESCENT, WATCH_FACES)

    /**
     * Offline repositories synced on Android TV / Google TV: [TV_VARIANTS]
     * (`fdroid-tv/repo`) takes the [AppSource.MODERN_APPS] slot and
     * [WATCH_FACES] is excluded.
     */
    val ALL_TV: List<RepoDescriptor> = listOf(FDROID, TV_VARIANTS, PROPRIETARY, IZZY, ACCRESCENT)

    /** Offline catalog repositories for this device form factor. */
    fun forCatalog(isTv: Boolean): List<RepoDescriptor> = if (isTv) ALL_TV else ALL

    /** Cache key written by the retired GitHub releases provider. */
    const val LEGACY_MODERN_APPS_REPO_KEY = "https://github.com/vayun-mathur/Modern-Apps"

    /**
     * Origin repo URLs used before the repos' canonical home moved to the
     * static R2 bucket. The server keeps serving identical signed bytes at
     * these addresses for external F-Droid clients; this store keys its
     * repo records and cached rows by URL, so rows written under an old
     * address are pruned and re-imported under the new one (see
     * [CatalogRepository.ensureDefaultRepos]). The signed indexes still
     * name the legacy address as the repo address — this client pins the
     * signing fingerprint and does not key trust on that field, so the
     * same signed index validates from the new location.
     */
    const val LEGACY_MODERN_APPS_ORIGIN_URL = "https://maproj.org/fdroid/repo"
    const val LEGACY_PROPRIETARY_ORIGIN_URL = "https://maproj.org/proprietary/repo"
}

/** The Modern-Apps monorepo's project page. */
object ModernAppsRepo {
    const val OWNER_REPO = "vayun-mathur/Modern-Apps"
    const val PROJECT_URL = "https://github.com/$OWNER_REPO"
}

/**
 * Resolve the pinned [SSLSocketFactory] for [trustBundle], failing closed if a non-SYSTEM
 * bundle cannot be constructed from bundled CA assets.
 */
internal fun resolveTrustSocketFactory(
    context: Context?,
    trustBundle: TrustBundle,
): SSLSocketFactory? {
    if (trustBundle == TrustBundle.SYSTEM) return null
    if (context != null) {
        val appCtx = context.applicationContext ?: context
        return BundledTrust.createFactory(appCtx, trustBundle)?.first
            ?: throw IllegalStateException(
                "TrustBundle $trustBundle produced no SSLSocketFactory; refusing system-trust fallback",
            )
    }
    return NetworkClient.defaultSslSocketFactory
}
