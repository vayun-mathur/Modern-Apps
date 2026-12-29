package com.vayunmathur.pdf.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconFormatColorFill
import com.vayunmathur.library.ui.IconImage
import com.vayunmathur.library.ui.IconRotateRight
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.pdf.R
import com.vayunmathur.pdf.platform.EditablePageObject
import com.vayunmathur.pdf.platform.PageObjectKind

/** Compact floating contextual action bar for the currently selected baked PDF object. */
@Composable
internal fun ContentObjectActionBar(
    obj: EditablePageObject,
    onEditText: () -> Unit,
    onReplaceImage: () -> Unit,
    onRotate90: () -> Unit,
    onRecolorPath: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (obj.kind) {
                PageObjectKind.Text -> {
                    TextButton(onClick = onEditText) {
                        IconEdit()
                        Text(stringResource(R.string.edit_baked_text), modifier = Modifier.padding(start = 4.dp))
                    }
                }
                PageObjectKind.Image -> {
                    TextButton(onClick = onReplaceImage) {
                        IconImage()
                        Text(stringResource(R.string.replace_image), modifier = Modifier.padding(start = 4.dp))
                    }
                    TextButton(onClick = onRotate90) {
                        IconRotateRight()
                        Text(stringResource(R.string.rotate_90), modifier = Modifier.padding(start = 4.dp))
                    }
                }
                PageObjectKind.Path -> {
                    TextButton(onClick = onRecolorPath) {
                        IconFormatColorFill()
                        Text(stringResource(R.string.recolor_shape), modifier = Modifier.padding(start = 4.dp))
                    }
                }
                PageObjectKind.Form -> {
                    TextButton(onClick = onRotate90) {
                        IconRotateRight()
                        Text(stringResource(R.string.rotate_90), modifier = Modifier.padding(start = 4.dp))
                    }
                }
            }
            TextButton(onClick = onDelete) {
                IconDelete()
                Text(stringResource(R.string.delete_object), modifier = Modifier.padding(start = 4.dp))
            }
        }
    }
}
