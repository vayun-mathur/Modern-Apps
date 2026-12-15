package com.vayunmathur.calculator.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.calculator.R
import com.vayunmathur.calculator.domain.AngleMode
import com.vayunmathur.calculator.platform.GraphActions
import com.vayunmathur.calculator.platform.GraphUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.AssistChip
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.VerticalDivider
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth

/** Maximum side-panel width for function editors on wide windows so the graph canvas dominates. */
private val ExpandedEditorMaxWidth = 420.dp

/**
 * The graph screen, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 */
@Composable
fun GraphScreen(
    state: GraphUiState,
    actions: GraphActions,
    initialExpanded: Boolean = true,
) {
    val angleDescription =
        stringResource(
            if (state.angleMode == AngleMode.DEGREES) {
                R.string.key_desc_angle_degrees
            } else {
                R.string.key_desc_angle_radians
            },
        )
    AppScaffold(
        title = {},
        actions = {
            AssistChip(
                onClick = { actions.toggleAngleMode() },
                label = { Text(if (state.angleMode == AngleMode.DEGREES) "DEG" else "RAD") },
                modifier = Modifier.padding(end = 12.dp).semantics { contentDescription = angleDescription },
            )
        },
    ) { padding ->
        // Sibling tools, never list-detail: side-by-side on wide or short windows.
        if (isExpandedWidth() || isCompactHeight()) {
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                val editorWidth = (maxWidth * 0.42f).coerceAtMost(ExpandedEditorMaxWidth)
                Row(Modifier.fillMaxSize()) {
                    GraphCanvas(state, actions, Modifier.weight(1f).fillMaxHeight())
                    VerticalDivider()
                    Box(Modifier.width(editorWidth).fillMaxHeight()) {
                        FunctionEditors(state, actions, fillListHeight = true, initialExpanded = initialExpanded)
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(padding)) {
                GraphCanvas(state, actions, Modifier.fillMaxWidth().weight(1f))
                HorizontalDivider()
                FunctionEditors(state, actions, initialExpanded = initialExpanded)
            }
        }
    }
}
