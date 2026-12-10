// RAW ANIMATION EXCEPTION: AnimatedLetter carries the in-flight Animatable that WordGameScreen
// drives for a letter travelling from the chooser to its grid cell; the type has to name it.
package com.vayunmathur.games.wordmaker.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.em

/** A letter in flight from the chooser to its grid cell. */
data class AnimatedLetter(
    val char: Char,
    val startOffset: Offset,
    val endOffset: Offset,
    val progress: Animatable<Float, AnimationVector1D>,
)

/** A completed word queued for letter-flight animation. */
data class WordToAnimate(val word: String, val letterIds: List<Int>)

/**
 * Line height for a letter drawn on a tile, relative to its glyph. The theme's body line height
 * is in sp and grows with the user's font size on its own, which overflows a dp-sized tile at
 * large font scales even when the glyph itself is dp-sized.
 */
internal val TILE_GLYPH_LINE_HEIGHT = 1.2.em
