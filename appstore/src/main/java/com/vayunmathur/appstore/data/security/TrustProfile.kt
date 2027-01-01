package com.vayunmathur.appstore.data.security

import androidx.annotation.StringRes
import com.vayunmathur.appstore.R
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

    /** F-Droid, from our pre-filtered, verified first-party mirror on `static.maproj.org`. */
    FDROID,

    /** IzzyOnDroid, from our pre-filtered, verified first-party mirror on `static.maproj.org`. */
    IZZY,

    /** Accrescent, from our pre-filtered, verified first-party mirror on `static.maproj.org`. */
    ACCRESCENT,

    /** Unified proprietary source: signed mirror on `static.maproj.org` plus on-demand proxy via `api.maproj.org`. */
    PROPRIETARY,

    /** Watch Faces repo, signed with this store's own key. */
    WATCH_FACES,

    ;

    @get:StringRes
    val title: Int
        get() =
            when (this) {
                MODERN_APPS -> R.string.trust_modern_apps_title
                FDROID -> R.string.source_chip_fdroid
                IZZY -> R.string.source_chip_izzy
                ACCRESCENT -> R.string.source_chip_accrescent
                PROPRIETARY -> R.string.source_chip_proprietary
                WATCH_FACES -> R.string.source_chip_watch_faces
            }

    /** Maps each app source to the profile shown for its apps. */
    companion object {
        fun of(source: AppSource): TrustProfile =
            when (source) {
                AppSource.MODERN_APPS -> MODERN_APPS
                AppSource.FDROID -> FDROID
                AppSource.IZZY -> IZZY
                AppSource.ACCRESCENT -> ACCRESCENT
                AppSource.PROPRIETARY -> PROPRIETARY
                AppSource.WATCH_FACES -> WATCH_FACES
            }

        /** Display label for [source], distinguishing on-demand expanded Proprietary apps. */
        @StringRes
        fun titleRes(
            source: AppSource,
            expandedProprietary: Boolean = false,
        ): Int =
            if (source == AppSource.PROPRIETARY && expandedProprietary) {
                R.string.source_proprietary_expanded
            } else {
                of(source).title
            }
    }
}
