package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.invisibleClickable

@Composable
fun GreenCircle(
    size: Dp,
    char: Char? = null,
    grayscale: Boolean = false,
    contentDescription: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val containerColor = if (grayscale) {
        MaterialTheme.colorScheme.surfaceVariant
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val textColor = if (grayscale) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    val baseModifier = Modifier
        .clip(CircleShape)
        .size(size)
        .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
        .background(containerColor)
    val interactiveModifier = if (onClick != null) {
        baseModifier
            .semantics(mergeDescendants = true) {
                if (contentDescription != null) this.contentDescription = contentDescription
                role = Role.Button
            }
            .invisibleClickable(onClick)
    } else if (contentDescription != null) {
        baseModifier.semantics(mergeDescendants = true) {
            this.contentDescription = contentDescription
        }
    } else {
        baseModifier
    }
    Box(interactiveModifier) {
        char?.let {
            Text(it.toString(), Modifier.align(Alignment.Center), color = textColor)
        }
    }
}
