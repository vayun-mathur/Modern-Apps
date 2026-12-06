package com.vayunmathur.watch.wear.service

import androidx.annotation.StringRes
import com.vayunmathur.watch.wear.R

/**
 * The Watch app's own watch-face catalogue.
 *
 * Each entry becomes one `WatchFaceService` in the manifest, so the
 * system face picker offers these faces from the Watch app itself.
 * The faces are original redraws (own Canvas drawing, system fonts,
 * own preview vectors) inspired by common stock layout ideas; no
 * Google face assets or code are copied. See
 * `analysis/rwf/INVENTORY.md` for the full stock-face inventory and
 * the backlog beyond this first subset.
 */
enum class WatchFaceSpec(
    @StringRes val labelRes: Int,
    val isDigital: Boolean,
) {
    ANALOG(R.string.face_analog, isDigital = false),
    PILOT(R.string.face_pilot, isDigital = false),
    CONCENTRIC(R.string.face_concentric, isDigital = false),
    DIGITAL_BOLD(R.string.face_digital_bold, isDigital = true),
    MODULAR(R.string.face_modular, isDigital = true),
}
