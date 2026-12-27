package com.vayunmathur.photos.domain

/**
 * Curated one-tap filter presets for Simple Photo Edit mode.
 * Values feed directly into `:photos`'s non-destructive `ImageAdjustments` pipeline.
 */
enum class SimplePhotoFilterPreset(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val warmth: Float = 0f,
    val fade: Float = 0f,
    val grain: Float = 0f,
    val tint: Float = 0f,
) {
    Original,
    Vivid(contrast = 25f, saturation = 40f),
    Warm(brightness = 5f, saturation = 15f, warmth = 40f),
    Cool(saturation = 10f, warmth = -40f, tint = -15f),
    BW(contrast = 15f, saturation = -100f),
    Film(contrast = 10f, warmth = 15f, fade = 15f, grain = 25f),
    Matte(brightness = 10f, contrast = -15f, fade = 35f),
    Dramatic(brightness = -15f, contrast = 50f, saturation = -10f),
}

/** Core adjustment sliders directly exposed in Simple Photo Edit mode. */
enum class SimplePhotoSlider {
    Brightness,
    Contrast,
    Saturation,
    Warmth,
}

/**
 * Immutable pure state for Simple Photo Edit mode: filter preset, core sliders,
 * 90-degree rotation, horizontal flip, and normalized axis-aligned crop bounds.
 */
data class SimplePhotoEditState(
    val preset: SimplePhotoFilterPreset = SimplePhotoFilterPreset.Original,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val warmth: Float = 0f,
    val rotationDegrees: Int = 0,
    val flipHorizontal: Boolean = false,
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 1f,
    val cropBottom: Float = 1f,
    val isCropping: Boolean = false,
) {
    val hasCrop: Boolean
        get() = cropLeft > CROP_EPSILON || cropTop > CROP_EPSILON ||
            cropRight < 1f - CROP_EPSILON || cropBottom < 1f - CROP_EPSILON

    val hasEdits: Boolean
        get() = preset != SimplePhotoFilterPreset.Original ||
            brightness != 0f || contrast != 0f || saturation != 0f || warmth != 0f ||
            rotationDegrees != 0 || flipHorizontal || hasCrop

    fun sliderValue(slider: SimplePhotoSlider): Float = when (slider) {
        SimplePhotoSlider.Brightness -> brightness
        SimplePhotoSlider.Contrast -> contrast
        SimplePhotoSlider.Saturation -> saturation
        SimplePhotoSlider.Warmth -> warmth
    }

    fun withPreset(next: SimplePhotoFilterPreset): SimplePhotoEditState = copy(
        preset = next,
        brightness = next.brightness,
        contrast = next.contrast,
        saturation = next.saturation,
        warmth = next.warmth,
    )

    fun withSlider(slider: SimplePhotoSlider, value: Float): SimplePhotoEditState {
        val clamped = value.coerceIn(SLIDER_MIN, SLIDER_MAX)
        return when (slider) {
            SimplePhotoSlider.Brightness -> copy(brightness = clamped)
            SimplePhotoSlider.Contrast -> copy(contrast = clamped)
            SimplePhotoSlider.Saturation -> copy(saturation = clamped)
            SimplePhotoSlider.Warmth -> copy(warmth = clamped)
        }
    }

    fun rotate90(): SimplePhotoEditState = copy(
        rotationDegrees = (rotationDegrees + QUARTER_TURN) % FULL_TURN,
    )

    fun toggleFlip(): SimplePhotoEditState = copy(flipHorizontal = !flipHorizontal)

    fun toggleCrop(): SimplePhotoEditState = copy(isCropping = !isCropping)

    fun withCrop(left: Float, top: Float, right: Float, bottom: Float): SimplePhotoEditState {
        val l = left.coerceIn(0f, 1f - MIN_CROP_SPAN)
        val t = top.coerceIn(0f, 1f - MIN_CROP_SPAN)
        val r = right.coerceIn(l + MIN_CROP_SPAN, 1f)
        val b = bottom.coerceIn(t + MIN_CROP_SPAN, 1f)
        return copy(cropLeft = l, cropTop = t, cropRight = r, cropBottom = b)
    }

    fun reset(): SimplePhotoEditState = SimplePhotoEditState()

    /** Bounds and precision constants for simple photo editing. */
    companion object {
        const val SLIDER_MIN: Float = -100f
        const val SLIDER_MAX: Float = 100f
        const val MIN_CROP_SPAN: Float = 0.15f
        private const val CROP_EPSILON: Float = 0.001f
        private const val QUARTER_TURN: Int = 90
        private const val FULL_TURN: Int = 360
    }
}
