package com.vayunmathur.library.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.ForkLeft
import androidx.compose.material.icons.filled.ForkRight
import androidx.compose.material.icons.filled.Merge
import androidx.compose.material.icons.filled.RampLeft
import androidx.compose.material.icons.filled.RampRight
import androidx.compose.material.icons.filled.RoundaboutLeft
import androidx.compose.material.icons.filled.RoundaboutRight
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Straight
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.TurnSharpLeft
import androidx.compose.material.icons.filled.TurnSharpRight
import androidx.compose.material.icons.filled.TurnSlightLeft
import androidx.compose.material.icons.filled.TurnSlightRight
import androidx.compose.material.icons.filled.UTurnLeft
import androidx.compose.material.icons.filled.UTurnRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.NavKey

/**
 * App-facing icon set. Every shared icon is rendered from `material-icons-extended`
 * (the single source of truth) and exposed only through the `IconXxx()` composables
 * generated from `library/ui/icons.tsv` (see `GenerateIconsTask` in build-logic),
 * so apps never reference `androidx.compose.material.icons.*` directly. This file
 * keeps only the hand-written pieces: [AppIcon] and the two [IconNavigation]
 * back-button overloads. Add an icon by adding one line to `icons.tsv` and
 * rebuilding — never hand-edit the generated wrappers.
 */
@Composable
fun AppIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
) {
    Icon(imageVector, contentDescription, modifier = modifier, tint = tint)
}

/**
 * Non-Compose access to the same Material vectors behind the generated
 * `IconXxx()` wrappers, for surfaces that cannot compose (notification
 * icons rasterised to bitmaps). Same single source of truth
 * (`material-icons-extended`); add a val here only beside its `icons.tsv` row.
 */
val IconTurnSlightLeftVector: ImageVector = Icons.Filled.TurnSlightLeft
val IconTurnSharpLeftVector: ImageVector = Icons.Filled.TurnSharpLeft
val IconUTurnLeftVector: ImageVector = Icons.Filled.UTurnLeft
val IconTurnLeftVector: ImageVector = Icons.Filled.TurnLeft
val IconTurnSlightRightVector: ImageVector = Icons.Filled.TurnSlightRight
val IconTurnSharpRightVector: ImageVector = Icons.Filled.TurnSharpRight
val IconUTurnRightVector: ImageVector = Icons.Filled.UTurnRight
val IconTurnRightVector: ImageVector = Icons.Filled.TurnRight
val IconStraightVector: ImageVector = Icons.Filled.Straight
val IconRampLeftVector: ImageVector = Icons.Filled.RampLeft
val IconRampRightVector: ImageVector = Icons.Filled.RampRight
val IconMergeVector: ImageVector = Icons.Filled.Merge
val IconForkLeftVector: ImageVector = Icons.Filled.ForkLeft
val IconForkRightVector: ImageVector = Icons.Filled.ForkRight
val IconRoundaboutLeftVector: ImageVector = Icons.Filled.RoundaboutLeft
val IconRoundaboutRightVector: ImageVector = Icons.Filled.RoundaboutRight
val IconScheduleVector: ImageVector = Icons.Filled.Schedule
val IconMenuBookVector: ImageVector = Icons.AutoMirrored.Filled.MenuBook

@Composable
fun IconNavigation(navBack: () -> Unit) {
    IconButton({ navBack() }) {
        AppIcon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
    }
}

@Composable
fun IconNavigation(backStack: NavBackStack<out NavKey>, modifier: Modifier = Modifier) {
    IconButton({ backStack.pop() }, modifier = modifier) {
        AppIcon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
    }
}
