package com.vayunmathur.photos.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.staticCompositionLocalOf
import com.vayunmathur.library.ui.WindowWidthClass
import com.vayunmathur.library.ui.currentWindowWidthClass
import com.vayunmathur.photos.data.PhotosPrefs
import kotlin.math.roundToInt

internal const val COLUMN_COUNT_KEY = PhotosPrefs.KEY_COLUMN_COUNT
internal const val MIN_COLUMN_COUNT = PhotosPrefs.MIN_COLUMN_COUNT
internal const val MAX_COLUMN_COUNT = PhotosPrefs.MAX_COLUMN_COUNT

val LocalColumnCount = staticCompositionLocalOf<MutableFloatState> {
    error("No LocalColumnCount provided")
}

/**
 * Scales the user's pinch-to-zoom [baseColumnCount] for wider windows so tablets
 * and foldables show denser photo grids by default while phones keep the exact
 * user-chosen column count.
 */
@Composable
internal fun adaptivePhotoGridColumns(baseColumnCount: Float): Int {
    val base = baseColumnCount.roundToInt().coerceIn(MIN_COLUMN_COUNT, MAX_COLUMN_COUNT)
    return when (currentWindowWidthClass()) {
        WindowWidthClass.Compact -> base
        WindowWidthClass.Medium -> (base + 2).coerceIn(MIN_COLUMN_COUNT + 1, MAX_COLUMN_COUNT + 2)
        WindowWidthClass.Expanded -> (base + 3).coerceIn(MIN_COLUMN_COUNT + 2, MAX_COLUMN_COUNT + 4)
    }
}
