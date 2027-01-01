package com.vayunmathur.library.ink

/**
 * Built-in brush families supported by the pure-Kotlin ink engine.
 *
 * Each family maps cleanly to its on-disk [SerializedStroke.brushFamily] name so
 * previously saved drawings deserialize identically.
 */
enum class InkBrushFamily {
    PRESSURE_PEN,
    MARKER,
    HIGHLIGHTER,
    DASHED_LINE,
}

/**
 * Immutable brush configuration describing stroke family, ARGB color, base diameter in
 * canvas pixels, and geometric smoothing tolerance ([epsilon]).
 */
data class InkBrush(
    val family: InkBrushFamily,
    val colorIntArgb: Int,
    val size: Float,
    val epsilon: Float = DEFAULT_EPSILON,
) {
    init {
        require(size.isFinite() && size > 0f) {
            "InkBrush size must be finite and positive, was $size"
        }
        require(epsilon.isFinite() && epsilon > 0f) {
            "InkBrush epsilon must be finite and positive, was $epsilon"
        }
    }

    /** Constants and convenience factory for [InkBrush]. */
    companion object {
        const val DEFAULT_EPSILON: Float = 0.1f

        fun create(
            family: InkBrushFamily,
            colorIntArgb: Int,
            size: Float,
            epsilon: Float = DEFAULT_EPSILON,
        ): InkBrush = InkBrush(family, colorIntArgb, size, epsilon)
    }
}

/**
 * One sampled pointer or stylus input along a stroke, with coordinates in canvas pixels,
 * elapsed time since stroke start, and optional stylus pressure, tilt, and orientation.
 */
data class InkStrokeInput(
    val x: Float,
    val y: Float,
    val elapsedTimeMillis: Long,
    val pressure: Float = 1f,
    val tiltRadians: Float = 0f,
    val orientationRadians: Float = 0f,
) {
    init {
        require(x.isFinite() && y.isFinite()) {
            "InkStrokeInput coordinates must be finite, was ($x, $y)"
        }
    }
}

/** Axis-aligned bounding box of a rendered [InkStroke] in canvas coordinates. */
data class InkBoundingBox(
    val xMin: Float,
    val yMin: Float,
    val xMax: Float,
    val yMax: Float,
) {
    val width: Float get() = xMax - xMin
    val height: Float get() = yMax - yMin

    fun contains(
        x: Float,
        y: Float,
        padding: Float = 0f,
    ): Boolean = x in (xMin - padding)..(xMax + padding) && y in (yMin - padding)..(yMax + padding)
}

/**
 * Immutable ink stroke pairing a [brush] with its ordered pointer [inputs].
 *
 * Smoothed geometry and bounding boxes are computed lazily on first access and cached for
 * the lifetime of the stroke instance.
 */
data class InkStroke(
    val brush: InkBrush,
    val inputs: List<InkStrokeInput>,
) {
    internal val geometry: StrokeGeometry by lazy(LazyThreadSafetyMode.PUBLICATION) {
        StrokeGeometryBuilder.build(brush, inputs)
    }

    val boundingBox: InkBoundingBox? get() = geometry.boundingBox

    fun computeBoundingBox(): InkBoundingBox? = geometry.boundingBox

    fun isEmpty(): Boolean = inputs.isEmpty()
}

/** Text element drawn on the ink canvas at a position with rotation and styling. */
data class CanvasTextElement(
    val text: String,
    val x: Float,
    val y: Float,
    val rotation: Float,
    val color: Int,
    val fontSize: Float,
    val fontFamily: String = "sans-serif",
    val bold: Boolean = false,
    val italic: Boolean = false,
    val align: Int = 0,
)
