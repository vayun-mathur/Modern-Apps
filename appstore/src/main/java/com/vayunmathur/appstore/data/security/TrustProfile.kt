package com.vayunmathur.appstore.data.security
import com.vayunmathur.appstore.R

import androidx.annotation.StringRes
import com.vayunmathur.appstore.data.AppSource

/**
 * The source an app came from, mapped to the label shown for it.
 *
 * Deliberately carries no ranking and no explanatory text: the UI shows
 * the source name and the per-install verification result, nothing else.
 */
enum class TrustProfile {

    /** Signed with the same key as this store app. */
    MODERN_APPS,

    /** F-Droid, from the one hard-pinned repository. */
    FDROID,

    /** IzzyOnDroid, from the one hard-pinned repository. */
    IZZY,

    /** Google Play, via an anonymous account. */
    PLAY,

    /** Accrescent, from our pre-filtered, verified first-party mirror on `static.maproj.org`. */
    ACCRESCENT,

    /** This store's own Play mirror, published in a signed F-Droid-format index. */
    PROPRIETARY,

    /** Watch Faces repo, signed with this store's own key. */
    WATCH_FACES;

    @get:StringRes
    val title: Int
        get() = when (this) {
            MODERN_APPS -> R.string.trust_modern_apps_title
            FDROID -> R.string.source_chip_fdroid
            IZZY -> R.string.source_chip_izzy
            PLAY -> R.string.trust_play_title
            ACCRESCENT -> R.string.source_chip_accrescent
            PROPRIETARY -> R.string.source_chip_proprietary
            WATCH_FACES -> R.string.source_chip_watch_faces
        }

    /** Maps each app source to the profile shown for its apps. */
    companion object {
        fun of(source: AppSource): TrustProfile = when (source) {
            AppSource.MODERN_APPS -> MODERN_APPS
            // Pre-filtered first-party F-Droid mirror on static.maproj.org:
            // only developer-signed reproducible builds are published.
            AppSource.FDROID -> FDROID
            // Pre-filtered first-party IzzyOnDroid mirror on static.maproj.org:
            // only independently reproduced builds are published.
            AppSource.IZZY -> IZZY
            AppSource.PLAYSTORE -> PLAY
            // Pre-filtered first-party Accrescent mirror on static.maproj.org:
            // apps are signed by their developers and verified against Accrescent's allowlist
            // before publishing per-version signer keys + APK hashes in our signed index.
            AppSource.ACCRESCENT -> ACCRESCENT
            // Mirror apps are signed by their developers too; trust is this store's signed
            // index pinning each version's signing certificate + APK hash.
            AppSource.PROPRIETARY -> PROPRIETARY
            // Face APKs carry this store's signing key and the index pins
            // each version's signer, as for the other first-party repos.
            AppSource.WATCH_FACES -> WATCH_FACES
        }
    }
}
