package com.vayunmathur.maps.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.library.ui.IconStyle
import com.vayunmathur.library.ui.SmallFloatingActionButton
import com.vayunmathur.maps.R

/**
 * Minimal map-layers entry point in the browse FAB stack. For P2 this is just
 * the button surface; the full layer-toggle sheet (satellite / traffic /
 * transit) lands in P6, which wires [onClick] to open it.
 */
@Composable
fun LayersButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.layers_title)
    SmallFloatingActionButton(
        onClick = onClick,
        modifier = modifier.semantics { contentDescription = label },
    ) {
        IconStyle()
    }
}
