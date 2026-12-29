package com.vayunmathur.pdf.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.BottomAppBar
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCallout
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconDraw
import com.vayunmathur.library.ui.IconImage
import com.vayunmathur.library.ui.IconNote
import com.vayunmathur.library.ui.IconRedact
import com.vayunmathur.library.ui.IconSelect
import com.vayunmathur.library.ui.IconStyle
import com.vayunmathur.library.ui.IconTextTool
import com.vayunmathur.library.ui.IconTune
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.VerticalDivider
import com.vayunmathur.pdf.R
import com.vayunmathur.pdf.platform.SafePdfDocument

/** Edit toolbar wired to [SafePdfViewerState]; shared by bottom bar and wide side panel. */
@Composable
internal fun SafePdfEditToolbarPane(
    state: SafePdfViewerState,
    document: SafePdfDocument?,
    vertical: Boolean = false,
    topPadding: Dp = 0.dp,
) {
    EditToolbar(
        tool = state.tool,
        onTool = {
            if (it != EditTool.POLYLINE && it != EditTool.BEZIER) state.commitPoly(document)
            state.tool = it
            state.selected = null
            state.selectedContentObject = null
        },
        shape = state.shape,
        onShape = {
            state.shape = it
            state.tool = EditTool.SHAPE
            state.selected = null
            state.selectedContentObject = null
            state.commitPoly(document)
        },
        markup = state.markup,
        onMarkup = {
            state.markup = it
            state.tool = EditTool.MARKUP
            state.selected = null
            state.selectedContentObject = null
            state.commitPoly(document)
        },
        color = state.color,
        onColor = { state.color = it },
        onStyle = { state.showStyle = true },
        canDelete = state.selected != null,
        onDelete = { state.deleteSelected(document) },
        onDuplicate = { state.duplicateSelected(document) },
        vertical = vertical,
        topPadding = topPadding,
    )
}

/** Edit toolbar: compact bottom bar or expanded side panel with tools, colors, style, and selection actions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditToolbar(
    tool: EditTool,
    onTool: (EditTool) -> Unit,
    shape: ShapeKind,
    onShape: (ShapeKind) -> Unit,
    markup: MarkupKind,
    onMarkup: (MarkupKind) -> Unit,
    color: Color,
    onColor: (Color) -> Unit,
    onStyle: () -> Unit,
    canDelete: Boolean,
    onDelete: () -> Unit,
    onDuplicate: () -> Unit,
    vertical: Boolean = false,
    topPadding: Dp = 0.dp,
) {
    val quickColors =
        listOf(
            Color.Red to R.string.red,
            Color.Yellow to R.string.color_yellow,
            Color.Blue to R.string.blue,
            Color.Black to R.string.color_black,
        )

    val editContentDesc = stringResource(R.string.tool_edit_content)

    @Composable
    fun ToolButtons() {
        ToolButton({ IconSelect(tint = it) }, tool == EditTool.SELECT) { onTool(EditTool.SELECT) }
        ToolButton(
            icon = { IconTune(tint = it) },
            selected = tool == EditTool.CONTENT,
            contentDesc = editContentDesc,
        ) { onTool(EditTool.CONTENT) }
        ToolButton({ IconTextTool(tint = it) }, tool == EditTool.TEXT) { onTool(EditTool.TEXT) }
        MarkupMenuButton(markup = markup, active = tool == EditTool.MARKUP, onMarkup = onMarkup)
        ToolButton({ IconDraw(tint = it) }, tool == EditTool.DRAW) { onTool(EditTool.DRAW) }
        ShapeMenuButton(shape = shape, active = tool == EditTool.SHAPE, onShape = onShape)
        LinesMenuButton(tool = tool, onTool = onTool)
        ToolButton({ IconNote(tint = it) }, tool == EditTool.NOTE) { onTool(EditTool.NOTE) }
        ToolButton({ IconCallout(tint = it) }, tool == EditTool.CALLOUT) { onTool(EditTool.CALLOUT) }
        ToolButton({ IconRedact(tint = it) }, tool == EditTool.REDACT) { onTool(EditTool.REDACT) }
        ToolButton({ IconImage(tint = it) }, tool == EditTool.IMAGE) { onTool(EditTool.IMAGE) }
    }

    @Composable
    fun ColorSwatches() {
        for ((c, labelRes) in quickColors) {
            val isSelected = c.copy(alpha = 1f) == color.copy(alpha = 1f)
            val colorName = stringResource(labelRes)
            Box(
                modifier =
                    Modifier
                        .size(48.dp)
                        .selectable(
                            selected = isSelected,
                            role = Role.RadioButton,
                            onClick = { onColor(c) },
                        ).semantics { contentDescription = colorName },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(c)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(Color.White))
                    }
                }
            }
        }
    }

    @Composable
    fun StyleAndSelectionButtons() {
        IconButton(onStyle) { IconStyle() }
        if (canDelete) {
            IconButton(onDuplicate) { IconCopy() }
            IconButton(onDelete) { IconDelete() }
        }
    }

    if (vertical) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            tonalElevation = 1.dp,
        ) {
            Row(Modifier.fillMaxSize()) {
                VerticalDivider(Modifier.fillMaxHeight())
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(top = topPadding)
                            .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.enter_edit_mode),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ToolButtons()
                    }
                    HorizontalDivider()
                    Text(
                        text = stringResource(R.string.color),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.semantics { heading() },
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ColorSwatches()
                        StyleAndSelectionButtons()
                    }
                }
            }
        }
    } else {
        BottomAppBar {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolButtons()
                ColorSwatches()
                StyleAndSelectionButtons()
            }
        }
    }
}
