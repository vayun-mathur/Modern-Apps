package com.vayunmathur.watch.wear.service

import androidx.annotation.StringRes
import com.vayunmathur.watch.wear.R

/** Drawing family for a face; the renderer switches on this. */
enum class WatchFaceStyle {
    ANALOG,
    PILOT,
    CONCENTRIC,
    DIGITAL_BOLD,
    MODULAR,
    ANALOG_ARCS,
    ANALOG_BOLD,
    PILOT_BOLD,
    ADVENTURE,
    FIELD,
    EXPEDITION,
    PACIFIC,
    CHRONOGRAPH,
    VISTA,
    LARGE_SCALE,
    BOLD_UTILITY,
    REVEAL,
    PRIME,
    CORSA,
    ROTATION,
    CREATE_FACE,
    ACTIVE,
    BEDTIME,
    DOWNTIME,
    SCHOOL,
    TRACK,
    TIME_IN_TIME,
    ABSTRACT,
    ARTS_CULTURE,
    COLORFORM,
    SHAPES,
    INK,
    WEAVE,
    CURRY,
}

/**
 * The Watch app's own watch-face catalogue.
 *
 * Each entry becomes one `WatchFaceService` in the manifest, so the
 * system face picker offers these faces from the Watch app itself.
 * The faces are original redraws (own Canvas drawing, system fonts,
 * own preview vectors) inspired by common stock layout ideas; no
 * Google face assets or code are copied. See
 * `analysis/rwf/INVENTORY.md` for the full stock-face inventory.
 * Arts & Culture, Create and Stephen Curry are visual-only redraws:
 * they reproduce the visual form with static/parametric drawing and
 * no live Google feed, generative service, branding or likeness.
 */
enum class WatchFaceSpec(
    @StringRes val labelRes: Int,
    val isDigital: Boolean,
    val style: WatchFaceStyle,
    val accent: Int,
) {
    ANALOG(R.string.face_analog, false, WatchFaceStyle.ANALOG, 0xFF8AB4F8.toInt()),
    PILOT(R.string.face_pilot, false, WatchFaceStyle.PILOT, 0xFF8AB4F8.toInt()),
    CONCENTRIC(R.string.face_concentric, false, WatchFaceStyle.CONCENTRIC, 0xFF8AB4F8.toInt()),
    DIGITAL_BOLD(R.string.face_digital_bold, true, WatchFaceStyle.DIGITAL_BOLD, 0xFF8AB4F8.toInt()),
    MODULAR(R.string.face_modular, true, WatchFaceStyle.MODULAR, 0xFF8AB4F8.toInt()),
    ANALOG_ARCS(R.string.face_analog_arcs, false, WatchFaceStyle.ANALOG_ARCS, 0xFFF9AB78.toInt()),
    ANALOG_BOLD(R.string.face_analog_bold, false, WatchFaceStyle.ANALOG_BOLD, 0xFFFFFFFF.toInt()),
    PILOT_BOLD(R.string.face_pilot_bold, false, WatchFaceStyle.PILOT_BOLD, 0xFFFFD54F.toInt()),
    ADVENTURE(R.string.face_adventure, false, WatchFaceStyle.ADVENTURE, 0xFF81C995.toInt()),
    FIELD(R.string.face_field, false, WatchFaceStyle.FIELD, 0xFFA8C7FA.toInt()),
    EXPEDITION(R.string.face_expedition, false, WatchFaceStyle.EXPEDITION, 0xFFF28B82.toInt()),
    PACIFIC(R.string.face_pacific, false, WatchFaceStyle.PACIFIC, 0xFF78D9EC.toInt()),
    CHRONOGRAPH(R.string.face_chronograph, false, WatchFaceStyle.CHRONOGRAPH, 0xFFE8EAED.toInt()),
    VISTA(R.string.face_vista, false, WatchFaceStyle.VISTA, 0xFFF6AEA9.toInt()),
    LARGE_SCALE(R.string.face_large_scale, false, WatchFaceStyle.LARGE_SCALE, 0xFFFFFFFF.toInt()),
    BOLD_UTILITY(R.string.face_bold_utility, true, WatchFaceStyle.BOLD_UTILITY, 0xFFAECBFA.toInt()),
    REVEAL(R.string.face_reveal, true, WatchFaceStyle.REVEAL, 0xFFD7AEFB.toInt()),
    PRIME(R.string.face_prime, true, WatchFaceStyle.PRIME, 0xFFFDE293.toInt()),
    CORSA(R.string.face_corsa, true, WatchFaceStyle.CORSA, 0xFFF28B82.toInt()),
    ROTATION(R.string.face_rotation, true, WatchFaceStyle.ROTATION, 0xFFA8DAB5.toInt()),
    CREATE_FACE(R.string.face_create, true, WatchFaceStyle.CREATE_FACE, 0xFFF9AB78.toInt()),
    ACTIVE(R.string.face_active, false, WatchFaceStyle.ACTIVE, 0xFF7EE787.toInt()),
    BEDTIME(R.string.face_bedtime, false, WatchFaceStyle.BEDTIME, 0xFF8E9AAF.toInt()),
    DOWNTIME(R.string.face_downtime, false, WatchFaceStyle.DOWNTIME, 0xFFBDC1C6.toInt()),
    SCHOOL(R.string.face_school, false, WatchFaceStyle.SCHOOL, 0xFFFDE293.toInt()),
    TRACK(R.string.face_track, false, WatchFaceStyle.TRACK, 0xFFF28B82.toInt()),
    TIME_IN_TIME(R.string.face_time_in_time, false, WatchFaceStyle.TIME_IN_TIME, 0xFFAECBFA.toInt()),
    ABSTRACT(R.string.face_abstract, false, WatchFaceStyle.ABSTRACT, 0xFFD7AEFB.toInt()),
    ARTS_CULTURE(R.string.face_arts_culture, false, WatchFaceStyle.ARTS_CULTURE, 0xFFF6AEA9.toInt()),
    COLORFORM(R.string.face_colorform, false, WatchFaceStyle.COLORFORM, 0xFFF28B82.toInt()),
    SHAPES(R.string.face_shapes, false, WatchFaceStyle.SHAPES, 0xFFA8DAB5.toInt()),
    INK(R.string.face_ink, false, WatchFaceStyle.INK, 0xFF78D9EC.toInt()),
    WEAVE(R.string.face_weave, false, WatchFaceStyle.WEAVE, 0xFFF9AB78.toInt()),
    CURRY(R.string.face_curry, false, WatchFaceStyle.CURRY, 0xFFFF9800.toInt()),
}
