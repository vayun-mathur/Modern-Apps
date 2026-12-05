package com.vayunmathur.camera.domain

/**
 * Inputs for the Motion Photo diversion, snapshotted at capture time.
 *
 * @property enabled the user's Motion Photo on/off setting. Off means a
 *   plain still always, regardless of every other input.
 * @property plainPhoto a plain PHOTO capture (not another mode, and not
 *   capturing for a caller).
 * @property noBake no warmth/shadows bake is applied to the shot.
 * @property nativeFourThree the capture is at the native 4:3 ratio: the
 *   motion still is saved as raw JPEG bytes, which cannot carry a crop, so
 *   other ratios take the single-shot path that saves a cropped JPEG.
 *
 * The still format is not an input: JPEG motion photos append the clip
 * to the JPEG, AVIF motion photos mux it into the AVIF (XMP item + MP4
 * trailer), and an AVIF selection with no native encoder falls back to
 * a JPEG motion photo — every format can carry the clip.
 */
data class MotionPhotoInputs(
    val enabled: Boolean,
    val plainPhoto: Boolean,
    val noBake: Boolean,
    val nativeFourThree: Boolean,
)

/** Pure eligibility for diverting a still to the Motion Photo path. */
object MotionPhotoEligibility {
    fun isEligible(inputs: MotionPhotoInputs): Boolean =
        inputs.enabled && inputs.plainPhoto && inputs.noBake && inputs.nativeFourThree
}
