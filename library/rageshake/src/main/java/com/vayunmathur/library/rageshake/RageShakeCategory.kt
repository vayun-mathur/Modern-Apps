package com.vayunmathur.library.rageshake

import androidx.annotation.StringRes

/** Triage category selected by the user in [RageShakeDialog]. */
enum class RageShakeCategory(
    val wireValue: String,
    @StringRes val labelRes: Int,
) {
    CRASH("crash", R.string.rageshake_cat_crash),
    FREEZE("freeze", R.string.rageshake_cat_freeze),
    UI("ui", R.string.rageshake_cat_ui),
    SYNC("sync", R.string.rageshake_cat_sync),
    OTHER("other", R.string.rageshake_cat_other),
}
