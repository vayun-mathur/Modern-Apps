package com.vayunmathur.notes.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconKeyboardArrowDown
import com.vayunmathur.library.ui.IconKeyboardArrowUp

@Composable
fun BlockControls(
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
    extra: @Composable () -> Unit = {},
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        extra()
        IconButton(onClick = onMoveUp) {
            IconKeyboardArrowUp()
        }
        IconButton(onClick = onMoveDown) {
            IconKeyboardArrowDown()
        }
        IconButton(onClick = onDelete) { IconDelete() }
    }
}
