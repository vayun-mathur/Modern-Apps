package com.vayunmathur.contacts.ui

internal enum class DragHandle {
    TopLeft, Top, TopRight, Right, BottomRight, Bottom, BottomLeft, Left, Move, None
}

internal fun Float.safeCoerceIn(min: Float, max: Float): Float =
    if (max <= min) max.coerceAtLeast(1f) else coerceIn(min, max)
