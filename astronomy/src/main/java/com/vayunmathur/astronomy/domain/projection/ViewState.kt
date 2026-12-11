package com.vayunmathur.astronomy.domain.projection

/** The sky view's center direction, field of view, screen size, and rotation. */
data class ViewState(
    val centerAzRad: Double,
    val centerAltRad: Double,
    val fovDeg: Float, // Float to align with slider/gesture Float domain
    val screenW: Float,
    val screenH: Float,
    val rotationRad: Double = 0.0,
) {
    val fovRad get() = Math.toRadians(fovDeg.toDouble())
    val fovDegDouble get() = fovDeg.toDouble()

    /** Shared field-of-view bounds and clamping helper. */
    companion object {
        /**
         * Field-of-view limits shared by the pinch gesture, the settings
         * slider and the ViewModel, so every zoom path clamps identically.
         * At the 10-degree floor the roughly 9,100-star magnitude-6 catalog
         * still leaves a dozen or more stars in a typical field (below that,
         * fields empty out and stereographic scale magnifies sensor noise);
         * past 120 degrees the stereographic edge distortion grows steeply
         * and the view approaches the whole hemisphere, so there is no more
         * sky to reveal.
         */
        const val MIN_FOV_DEG = 10f
        const val MAX_FOV_DEG = 120f
        const val DEFAULT_FOV_DEG = 70f

        /** Clamps [fovDeg] to the shared field-of-view limits, recovering non-finite values to the default. */
        fun clampFov(fovDeg: Float): Float =
            if (fovDeg.isFinite()) fovDeg.coerceIn(MIN_FOV_DEG, MAX_FOV_DEG) else DEFAULT_FOV_DEG
    }
}
