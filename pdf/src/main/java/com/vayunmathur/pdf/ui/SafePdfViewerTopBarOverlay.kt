package com.vayunmathur.pdf.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.FilledTonalIconButton
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconLock
import com.vayunmathur.library.ui.IconMenu
import com.vayunmathur.library.ui.IconRedact
import com.vayunmathur.library.ui.IconRedo
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.IconUndo
import com.vayunmathur.library.ui.IconVisible
import com.vayunmathur.library.ui.OverlayAction
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TopAppBarOverlay
import com.vayunmathur.pdf.R

/**
 * Height reserved below the status bar for [SafePdfViewerTopBarOverlay] so page 1
 * starts below the floating circular controls at scroll 0 and glides cleanly
 * underneath them as the user scrolls.
 */
internal val VIEWER_OVERLAY_TOP_BAR_HEIGHT = 64.dp

/**
 * Minimum viewport width required to fit the inline `/PageLabels` pill between
 * the leading button and 4–5 trailing circular action buttons without
 * truncation; narrower viewports place the pill directly beneath the leading
 * button instead.
 */
private val INLINE_PAGE_LABEL_MIN_WIDTH = 480.dp

/**
 * Transparent floating top app bar over the full-bleed PDF viewer.
 *
 * Uses [TopAppBarOverlay] (the same container-free overlay bar pattern used in
 * `findfamily`): no bar background is drawn so scrolled PDF pages show straight
 * through, while every button renders in an opaque circular tonal pill and any
 * custom `/PageLabels` indicator sits in a matching tonal pill for contrast over
 * white PDF paper in both light and dark themes.
 */
@Composable
internal fun SafePdfViewerTopBarOverlay(
    state: SafePdfViewerState,
    bundle: SafePdfDocumentBundle,
    scroll: SafePdfScrollState,
    outlineState: PdfOutlineState,
    showExpandedOutline: Boolean,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onSaveInPlace: () -> Unit,
    onSaveCopyName: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val document = bundle.document
    val showOutlineDrawerButton = bundle.outline.isNotEmpty() && !showExpandedOutline
    val labels = bundle.pageLabels.ifEmpty { state.pageLabels }
    val hasPageLabels = labels.isNotEmpty() && state.pageCount > 0

    val outlineDesc = stringResource(R.string.outline)
    val searchDesc = stringResource(R.string.search)
    val encryptDesc = stringResource(R.string.encrypt_with_password)
    val applyRedactionsDesc = stringResource(R.string.apply_redactions)
    val editModeDesc =
        stringResource(if (state.editMode) R.string.exit_edit_mode else R.string.enter_edit_mode)
    val saveDesc = stringResource(R.string.pdf_save)
    val sharePdfDesc = stringResource(R.string.share_pdf)

    val overlayActions =
        buildList {
            if (!state.editMode) {
                add(
                    OverlayAction(
                        icon = { IconSearch() },
                        contentDescription = searchDesc,
                        onClick = { state.searching = true },
                    ),
                )
                add(
                    OverlayAction(
                        icon = { IconLock() },
                        contentDescription = encryptDesc,
                        onClick = { state.showEncrypt = true },
                    ),
                )
            } else {
                add(
                    OverlayAction(
                        icon = { IconUndo() },
                        contentDescription = "",
                        onClick = { state.undo(document) },
                        enabled = state.undoStack.isNotEmpty(),
                    ),
                )
                add(
                    OverlayAction(
                        icon = { IconRedo() },
                        contentDescription = "",
                        onClick = { state.redo(document) },
                        enabled = state.redoStack.isNotEmpty(),
                    ),
                )
            }
            if (bundle.hasRedactions) {
                add(
                    OverlayAction(
                        icon = { IconRedact() },
                        contentDescription = applyRedactionsDesc,
                        onClick = { state.applyRedactions(document) },
                    ),
                )
            }
            add(
                OverlayAction(
                    icon = { if (state.editMode) IconVisible() else IconEdit() },
                    contentDescription = editModeDesc,
                    onClick = { state.toggleEditMode(document) },
                ),
            )
            if (state.undoStack.isNotEmpty() || state.nonUndoDirty) {
                add(
                    OverlayAction(
                        icon = {
                            IconSave()
                            DropdownMenu(
                                expanded = state.showSaveMenu,
                                onDismissRequest = { state.showSaveMenu = false },
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(R.string.pdf_save),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    onClick = {
                                        state.showSaveMenu = false
                                        onSaveInPlace()
                                    },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(R.string.save_as_u2026),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    onClick = {
                                        state.showSaveMenu = false
                                        onSaveCopyName("edited.pdf")
                                    },
                                )
                            }
                        },
                        contentDescription = saveDesc,
                        onClick = { state.showSaveMenu = true },
                    ),
                )
            } else {
                add(
                    OverlayAction(
                        icon = { IconShare() },
                        contentDescription = sharePdfDesc,
                        onClick = onShare,
                    ),
                )
            }
        }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val inlinePageLabel = hasPageLabels && maxWidth >= INLINE_PAGE_LABEL_MIN_WIDTH
        Column(modifier = Modifier.fillMaxWidth()) {
            TopAppBarOverlay(
                onNavigateBack = if (showOutlineDrawerButton) null else onBack,
                actions = overlayActions,
                title =
                    if (showOutlineDrawerButton || inlinePageLabel) {
                        {
                            if (showOutlineDrawerButton) {
                                // The only place the drawer opens: explicit user action.
                                FilledTonalIconButton(
                                    onClick = { outlineState.openDrawer() },
                                    modifier =
                                        Modifier
                                            .padding(start = Spacing.lg)
                                            .semantics { contentDescription = outlineDesc },
                                ) {
                                    IconMenu()
                                }
                            }
                            if (inlinePageLabel) {
                                PdfTopBarPageLabel(
                                    scroll = scroll,
                                    pageCount = state.pageCount,
                                    pageLabels = labels,
                                    modifier = Modifier.padding(start = Spacing.sm, end = Spacing.sm),
                                )
                            }
                        }
                    } else {
                        null
                    },
            )
            if (hasPageLabels && !inlinePageLabel) {
                PdfTopBarPageLabel(
                    scroll = scroll,
                    pageCount = state.pageCount,
                    pageLabels = labels,
                    modifier = Modifier.padding(start = Spacing.lg, top = Spacing.xs),
                )
            }
        }
    }
}
