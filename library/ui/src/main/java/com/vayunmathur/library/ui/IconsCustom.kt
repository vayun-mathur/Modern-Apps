package com.vayunmathur.library.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import kotlin.math.sqrt

// Hand-authored ImageVectors for the wrappers in icons.tsv whose source is
// `vector:<name>`. The generated wrappers (build/generated) reference these
// by name; a manifest entry naming a vector that does not exist here is a
// compile error in the generated source, never a runtime fallback.

/**
 * Material Symbols "book_2" (outlined), bundled as a vector so apps need no drawable
 * of their own. The word games use it for their bonus-words button.
 */
private const val BOOK_2_PATH =
    "M300,880Q242,880 201,839Q160,798 160,740L160,220Q160,162 201,121Q242,80 " +
    "300,80L800,80L800,680Q775,680 757.5,697.5Q740,715 740,740Q740,765 " +
    "757.5,782.5Q775,800 800,800L800,880L300,880Z" +
    "M240,613Q254,606 269,603Q284,600 300,600L320,600L320,160L300,160Q275,160 " +
    "257.5,177.5Q240,195 240,220L240,613Z" +
    "M400,600L720,600L720,160L400,160L400,600Z" +
    "M240,613Q240,613 240,613Q240,613 240,613L240,613L240,160L240,160Q240,160 " +
    "240,160Q240,160 240,160L240,613Z" +
    "M300,800L673,800Q667,786 663.5,771.5Q660,757 660,740Q660,724 663,709Q666,694 " +
    "673,680L300,680Q274,680 257,697.5Q240,715 240,740Q240,766 257,783Q274,800 " +
    "300,800Z"

internal val Book2 by lazy {
    ImageVector.Builder(
        name = "Book2",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 960f,
        viewportHeight = 960f,
    ).addPath(pathData = addPathNodes(BOOK_2_PATH), fill = SolidColor(Color.Black)).build()
}

// --- Lane guidance ---
// A real OSM `turn:lanes` lane can permit several movements at once. Road
// signage draws that as one shaft carrying one head per permitted direction,
// so these are built here rather than composed from the single-turn glyphs
// above: stacking two full-size arrows in the same cell reads as a smudge.
// Material has no combined-lane glyphs, so the paths are authored directly.

private const val LANE_SHAFT_X = 12f
private const val LANE_STROKE_WIDTH = 2.2f

/** Where the branches leave the shaft. Every branch starts here so they fan out together. */
private const val LANE_FORK_Y = 15f

/** Where the shaft stops on a through lane, leaving room for its head above. */
private const val LANE_THROUGH_TOP = 7f

// One size for every head, through and branch alike.
private const val LANE_HEAD_LENGTH = 4.6f
private const val LANE_HEAD_HALF_WIDTH = 3.1f

private enum class LaneBranch { LEFT, SLIGHT_LEFT, RIGHT, SLIGHT_RIGHT }

private fun ImageVector.Builder.laneStroke(pathBuilder: PathBuilder.() -> Unit) =
    path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = LANE_STROKE_WIDTH,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = pathBuilder,
    )

/**
 * Arrowhead at ([baseX], [baseY]) pointing along the unit vector
 * ([dirX], [dirY]). Every head is built from the one size pair, so the through
 * head and the branch heads cannot drift apart — an oversized through head
 * reads as "straight on is the important one" when the movements are equal.
 */
private fun ImageVector.Builder.laneHead(
    baseX: Float,
    baseY: Float,
    dirX: Float,
    dirY: Float,
) = path(fill = SolidColor(Color.Black)) {
    // Base corners are the base point offset along the normal, so the head is
    // square to its own direction whatever angle the branch leaves at.
    val normalX = -dirY * LANE_HEAD_HALF_WIDTH
    val normalY = dirX * LANE_HEAD_HALF_WIDTH
    moveTo(baseX + dirX * LANE_HEAD_LENGTH, baseY + dirY * LANE_HEAD_LENGTH)
    lineTo(baseX + normalX, baseY + normalY)
    lineTo(baseX - normalX, baseY - normalY)
    close()
}

/**
 * One branch: a quadratic leaving the shaft at the fork for ([endX], [endY])
 * via ([controlX], [controlY]), plus its head. The head direction is the
 * curve's exit tangent — control-to-end for a quadratic — so it is aligned by
 * construction rather than by hand-solved coordinates.
 */
private fun ImageVector.Builder.laneBranch(
    controlX: Float,
    controlY: Float,
    endX: Float,
    endY: Float,
) {
    laneStroke {
        moveTo(LANE_SHAFT_X, LANE_FORK_Y)
        quadTo(controlX, controlY, endX, endY)
    }
    val runX = endX - controlX
    val runY = endY - controlY
    val length = sqrt(runX * runX + runY * runY)
    laneHead(endX, endY, runX / length, runY / length)
}

private fun laneVector(
    name: String,
    through: Boolean,
    branches: List<LaneBranch>,
): ImageVector {
    val builder = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    )
    // A through lane runs the shaft up to its own head; otherwise it stops at
    // the fork so the branches are the only thing carrying a head.
    builder.laneStroke {
        moveTo(LANE_SHAFT_X, 21f)
        verticalLineTo(if (through) LANE_THROUGH_TOP else LANE_FORK_Y)
    }
    if (through) builder.laneHead(LANE_SHAFT_X, LANE_THROUGH_TOP, 0f, -1f)
    branches.forEach { branch ->
        when (branch) {
            LaneBranch.RIGHT -> builder.laneBranch(LANE_SHAFT_X, 9.5f, 18f, 9.5f)
            LaneBranch.LEFT -> builder.laneBranch(LANE_SHAFT_X, 9.5f, 6f, 9.5f)
            LaneBranch.SLIGHT_RIGHT -> builder.laneBranch(LANE_SHAFT_X, 10.5f, 16.5f, 7.5f)
            LaneBranch.SLIGHT_LEFT -> builder.laneBranch(LANE_SHAFT_X, 10.5f, 7.5f, 7.5f)
        }
    }
    return builder.build()
}

internal val LaneThroughLeft by lazy {
    laneVector("LaneThroughLeft", through = true, branches = listOf(LaneBranch.LEFT))
}
internal val LaneThroughRight by lazy {
    laneVector("LaneThroughRight", through = true, branches = listOf(LaneBranch.RIGHT))
}
internal val LaneThroughSlightLeft by lazy {
    laneVector("LaneThroughSlightLeft", through = true, branches = listOf(LaneBranch.SLIGHT_LEFT))
}
internal val LaneThroughSlightRight by lazy {
    laneVector("LaneThroughSlightRight", through = true, branches = listOf(LaneBranch.SLIGHT_RIGHT))
}
internal val LaneLeftRight by lazy {
    laneVector("LaneLeftRight", through = false, branches = listOf(LaneBranch.LEFT, LaneBranch.RIGHT))
}
internal val LaneThroughLeftRight by lazy {
    laneVector(
        "LaneThroughLeftRight",
        through = true,
        branches = listOf(LaneBranch.LEFT, LaneBranch.RIGHT),
    )
}


/** Material help_outline, built from its path data (auto-mirrored, like the extended set's). */
internal val HelpOutlineVector: ImageVector by lazy {
    ImageVector.Builder(
        name = "HelpOutline",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
        autoMirror = true,
    ).addPath(
        pathData = addPathNodes(
            "M11,18h2v-2h-2v2zM12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2z" +
                "M12,20c-4.41,0 -8,-3.59 -8,-8s3.59,-8 8,-8 8,3.59 8,8 -3.59,8 -8,8z" +
                "M12,6c-2.21,0 -4,1.79 -4,4h2c0,-1.1 0.9,-2 2,-2s2,0.9 2,2c0,2 -3,1.75 -3,5h2" +
                "c0,-2.25 3,-2.5 3,-5 0,-2.21 -1.79,-4 -4,-4z"
        ),
        fill = SolidColor(Color.Black),
    ).build()
}
