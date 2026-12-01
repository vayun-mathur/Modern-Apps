package com.vayunmathur.library.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
