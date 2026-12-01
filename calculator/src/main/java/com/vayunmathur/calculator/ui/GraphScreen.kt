package com.vayunmathur.calculator.ui
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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

/**
 * The graph screen, with no dependency on the ViewModel so it can be rendered from a
 * `@Preview` — see `src/screenshotTest`, which is where the store listing images come from.
 */
@Composable
fun GraphScreen(
    state: GraphUiState,
    actions: GraphActions,
) {
    AppScaffold(
        title = {},
        actions = {
            AssistChip(
                onClick = { actions.toggleAngleMode() },
                label = { Text(if (state.angleMode == AngleMode.DEGREES) "DEG" else "RAD") },
                modifier = Modifier.padding(end = 12.dp),
            )
        },
    ) { padding ->
        // Sibling tools, never list-detail: side-by-side on wide or short windows.
        if (isExpandedWidth() || isCompactHeight()) {
            Row(Modifier.fillMaxSize().padding(padding)) {
                GraphCanvas(state, actions, Modifier.weight(1.4f).fillMaxSize())
                VerticalDivider()
                Box(Modifier.weight(1f).fillMaxSize()) { FunctionEditors(state, actions) }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(padding)) {
                GraphCanvas(state, actions, Modifier.fillMaxWidth().weight(1f))
                HorizontalDivider()
                FunctionEditors(state, actions)
            }
        }
    }
}
