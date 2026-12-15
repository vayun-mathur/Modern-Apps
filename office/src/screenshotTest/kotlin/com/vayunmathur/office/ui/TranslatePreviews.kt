package com.vayunmathur.office.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DrawerValue
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconFormatAlignCenter
import com.vayunmathur.library.ui.IconFormatAlignJustify
import com.vayunmathur.library.ui.IconFormatAlignLeft
import com.vayunmathur.library.ui.IconFormatAlignRight
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TextField
import com.vayunmathur.library.ui.rememberDrawerState
import com.vayunmathur.library.ui.odf.ChartType
import com.vayunmathur.library.ui.odf.OdfBookmark
import com.vayunmathur.library.ui.odf.OdfCell
import com.vayunmathur.library.ui.odf.OdfChart
import com.vayunmathur.library.ui.odf.OdfChartSeries
import com.vayunmathur.library.ui.odf.OdfDocument
import com.vayunmathur.library.ui.odf.OdfFrame
import com.vayunmathur.library.ui.odf.OdfImage
import com.vayunmathur.library.ui.odf.OdfMetadata
import com.vayunmathur.library.ui.odf.OdfParagraph
import com.vayunmathur.library.ui.odf.OdfRow
import com.vayunmathur.library.ui.odf.OdfSheet
import com.vayunmathur.library.ui.odf.OdfSlide
import com.vayunmathur.library.ui.odf.OdfSlideElement
import com.vayunmathur.library.ui.odf.OdfSpan
import com.vayunmathur.library.ui.odf.OdfTable
import com.vayunmathur.library.ui.odf.ParagraphStyle
import com.vayunmathur.office.R
import com.vayunmathur.office.platform.OfficeMember
import com.vayunmathur.office.platform.OfficePresence
import com.vayunmathur.office.platform.OfficeRoles
import com.vayunmathur.office.platform.OfficeViewModel
import com.vayunmathur.office.ui.dialogs.DeleteOnlineDocumentDialogContent

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

private val SampleChart = OdfChart(
    type = ChartType.BAR,
    categories = listOf("Q1", "Q2", "Q3"),
    series = listOf(OdfChartSeries("Revenue", listOf(12f, 18f, 24f))),
)

private val SamplePlaceholderImage = OdfImage(
    path = "Pictures/photo.png",
    imageData = ByteArray(0),
)

private val SampleMetadata = OdfMetadata(
    title = "Annual Report",
    author = "Alex Rivera",
    subject = "Finance",
    description = "Q3 budget summary",
    keywords = listOf("budget", "q3"),
    creationDate = "2026-01-15",
    modifiedDate = "2026-10-01",
    pageCount = 12,
    wordCount = 3400,
    fileSize = 42_000L,
)

private val SampleMembers = listOf(
    OfficeMember(id = "dev-9f3a81c4", name = "Jordan", role = OfficeRoles.OWNER),
    OfficeMember(id = "dev-2b7e11aa", name = "Alex", role = OfficeRoles.EDITOR),
)

private val SampleSlideWithNotes = OdfSlide(
    name = "Summary",
    elements = listOf(
        OdfSlideElement.Frame(
            OdfFrame(
                x = 80f,
                y = 90f,
                width = 900f,
                height = 120f,
                paragraphs = listOf(OdfParagraph(listOf(OdfSpan("Season Overview", fontSize = 36f)), ParagraphStyle.HEADING1)),
            ),
        ),
    ),
    notes = listOf(OdfParagraph(listOf(OdfSpan("Remind the team about Q4 milestones.")))),
)

private val SamplePresentationWithNotes = OdfDocument.Presentation(
    title = "Review.odp",
    slides = listOf(
        SampleSlideWithNotes,
        OdfSlide(name = "Next Steps", elements = SampleSlideWithNotes.elements),
    ),
)

private val SampleDrawing = OdfDocument.Drawing(
    title = "Diagram.odg",
    pages = listOf(
        OdfSlide(name = "Page 1", elements = SampleSlideWithNotes.elements),
        OdfSlide(name = "Page 2", elements = SampleSlideWithNotes.elements),
    ),
)

private val SampleTwoSheets = OdfDocument.Spreadsheet(
    title = "Budget.ods",
    sheets = listOf(
        OdfSheet(
            name = "Q3",
            rows = listOf(
                OdfRow(listOf(OdfCell("Item"), OdfCell("Amount"))),
                OdfRow(listOf(OdfCell("Travel"), OdfCell("1200"))),
            ),
        ),
        OdfSheet(
            name = "Q4",
            rows = listOf(OdfRow(listOf(OdfCell("Item"), OdfCell("Amount")))),
            freezeRows = 1,
        ),
    ),
)

private object EmptySpreadsheetValues : SpreadsheetValues {
    override fun display(sheet: Int, row: Int, col: Int): String = ""
    override fun isNumeric(sheet: Int, row: Int, col: Int): Boolean = false
}

@Composable
private fun TranslateSurface(content: @Composable () -> Unit) {
    DynamicTheme(darkTheme = true) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.fillMaxSize().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
private fun MenuCard(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(4.dp),
        tonalElevation = 3.dp,
        shadowElevation = 3.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth()) {
            content()
        }
    }
}

/**
 * Non-store screenshot previews (`group = "translate"`) providing red-box
 * context in `metadata_data/photos/office/strings.json` for every translatable
 * string in `:office`.
 */
class TranslatePreviews {

    @PreviewTest
    @Preview(name = "90-metadata-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90MetadataDialog() {
        DynamicTheme(darkTheme = true) {
            MetadataDialog(metadata = SampleMetadata, onSave = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "91-settings-dialog-on", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91SettingsDialogOn() {
        DynamicTheme(darkTheme = true) {
            SettingsDialog(
                autoSave = true,
                autoSaveInterval = 60,
                defaultFontSize = 14f,
                documentThemeMode = OfficeViewModel.DocumentThemeMode.UNCHANGED,
                onSave = { _, _, _, _ -> },
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-settings-dialog-off", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92SettingsDialogOff() {
        DynamicTheme(darkTheme = true) {
            SettingsDialog(
                autoSave = false,
                autoSaveInterval = 60,
                defaultFontSize = 14f,
                documentThemeMode = OfficeViewModel.DocumentThemeMode.FOLLOW_SYSTEM,
                onSave = { _, _, _, _ -> },
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-add-bookmark-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93AddBookmarkDialog() {
        DynamicTheme(darkTheme = true) {
            AddBookmarkDialog(onAdd = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "94-insert-chart-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94InsertChartDialog() {
        DynamicTheme(darkTheme = true) {
            ChartEditorDialog(initial = null, onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "95-edit-chart-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95EditChartDialog() {
        DynamicTheme(darkTheme = true) {
            ChartEditorDialog(initial = SampleChart, onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "96-comment-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96CommentDialog() {
        DynamicTheme(darkTheme = true) {
            CommentDialog(onAdd = { _, _ -> }, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "97-font-size-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97FontSizeDialog() {
        DynamicTheme(darkTheme = true) {
            FontSizePickerDialog(onSizeSelected = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "98-footnote-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98FootnoteDialog() {
        DynamicTheme(darkTheme = true) {
            FootnoteDialog(onAdd = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "99-header-footer-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99HeaderFooterDialog() {
        DynamicTheme(darkTheme = true) {
            HeaderFooterDialog(
                initialHeader = "Confidential",
                initialFooter = "Page 1",
                onSave = { _, _ -> },
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "100-insert-hyperlink-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100InsertHyperlinkDialog() {
        DynamicTheme(darkTheme = true) {
            InsertHyperlinkDialog(onInsert = { _, _ -> }, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "101-insert-table-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101InsertTableDialog() {
        DynamicTheme(darkTheme = true) {
            InsertTableDialog(onInsert = { _, _ -> }, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "102-sort-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102SortDialog() {
        DynamicTheme(darkTheme = true) {
            SortDialog(maxCols = 5, onSort = { _, _ -> }, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "103-special-chars-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103SpecialCharsDialog() {
        DynamicTheme(darkTheme = true) {
            SpecialCharsDialog(onPick = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "104-image-crop-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview104ImageCropDialog() {
        DynamicTheme(darkTheme = true) {
            ImageCropDialog(
                image = SamplePlaceholderImage,
                onApply = { _, _, _, _ -> },
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "105-full-screen-image", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview105FullScreenImage() {
        DynamicTheme(darkTheme = true) {
            FullScreenImage(image = SamplePlaceholderImage, onCrop = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "106-enable-online-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview106EnableOnlineDialog() {
        DynamicTheme(darkTheme = true) {
            EnableOnlineDialog(onEnable = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "107-remove-online-doc-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview107RemoveOnlineDocDialog() {
        DynamicTheme(darkTheme = true) {
            DeleteOnlineDocumentDialogContent(title = "Q3 Report", owner = false, onConfirm = {}, onDismiss = {})
        }
    }

    @PreviewTest
    @Preview(name = "108-share-online-owner", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview108ShareOnlineOwner() {
        DynamicTheme(darkTheme = true) {
            ShareOnlineDialog(
                deviceId = "dev-9f3a81c4",
                isOwner = true,
                isOnline = true,
                initialName = "Q3 Report",
                myRole = OfficeRoles.OWNER,
                members = SampleMembers,
                shareLink = "https://api.maproj.org/office/join/doc1",
                onShare = { _, _, _, _ -> },
                onSetRole = { _, _ -> },
                onTransferOwner = {},
                onRename = {},
                onComputeCode = { _, _ -> },
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "109-share-online-viewer", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview109ShareOnlineViewer() {
        DynamicTheme(darkTheme = true) {
            ShareOnlineDialog(
                deviceId = "dev-2b7e11aa",
                isOwner = false,
                isOnline = true,
                initialName = "Q3 Report",
                myRole = OfficeRoles.EDITOR,
                members = SampleMembers,
                onShare = { _, _, _, _ -> },
                onSetRole = { _, _ -> },
                onTransferOwner = {},
                onRename = {},
                onComputeCode = { _, _ -> },
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "110-share-states-and-menus", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview110ShareStatesAndMenus() {
        TranslateSurface {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.share_online), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.compare_with_the_recipient_out_of_band_i), style = MaterialTheme.typography.bodySmall)
                    Text("4829 1037 5920", style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = {}, enabled = false) { Text(stringResource(R.string.computing)) }
                        TextButton(onClick = {}, enabled = false) { Text(stringResource(R.string.adding)) }
                    }
                }
            }
            MenuCard {
                DropdownMenuItem(text = { Text(stringResource(R.string.editor)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.viewer)) }, onClick = {})
            }
            MenuCard {
                DropdownMenuItem(text = { Text(stringResource(R.string.make_viewer)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.make_editor)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.make_owner)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.remove)) }, onClick = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "111-online-docs-and-requests", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview111OnlineDocsAndRequests() {
        TranslateSurface {
            val scope = rememberCoroutineScope()
            val clipboard = LocalClipboard.current
            OnlineDeviceHeader(deviceId = "dev-9f3a81c4", scope = scope, clipboard = clipboard)
            Text(
                stringResource(R.string.requests_header),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Card(Modifier.fillMaxWidth()) {
                ListItem(
                    content = {
                        Text(
                            stringResource(R.string.request_wants_to_join, "Alex", "Q3 Report"),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailingContent = {
                        Row {
                            TextButton(onClick = {}) { Text(stringResource(R.string.approve)) }
                            TextButton(onClick = {}) { Text(stringResource(R.string.deny)) }
                        }
                    },
                )
            }
            Card(Modifier.fillMaxWidth()) {
                ListItem(
                    content = { Text("Q3 Report", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(stringResource(R.string.shared_by_you)) },
                    trailingContent = {
                        Row {
                            IconShare()
                            Spacer(Modifier.width(8.dp))
                            IconDelete()
                        }
                    },
                )
            }
            Card(Modifier.fillMaxWidth()) {
                ListItem(
                    content = { Text("Team Roadmap", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(stringResource(R.string.shared_with_you)) },
                    trailingContent = { IconDelete() },
                )
            }
            Text(
                stringResource(R.string.no_online_documents_yet_open_a_document),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    @PreviewTest
    @Preview(name = "112-unsaved-changes-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview112UnsavedChangesDialog() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.unsaved_changes)) },
                text = { Text(stringResource(R.string.unsaved_changes_message)) },
                confirmButton = {
                    TextButton(onClick = {}) {
                        Text(stringResource(R.string.discard), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = {}) { Text(stringResource(R.string.cancel)) }
                        TextButton(onClick = {}) { Text(stringResource(R.string.save), fontWeight = FontWeight.Bold) }
                    }
                },
            )
        }
    }

    @PreviewTest
    @Preview(name = "113-export-warning-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview113ExportWarningDialog() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.export_to_non_odf_format)) },
                text = { Text(stringResource(R.string.some_formatting_and_features_may_be_lost)) },
                confirmButton = {
                    TextButton(onClick = {}) {
                        Text(stringResource(R.string.export_1), fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = { TextButton(onClick = {}) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }

    @PreviewTest
    @Preview(name = "114-comments-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview114CommentsDialog() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.comments_1, 1)) },
                text = {
                    Column(Modifier.fillMaxWidth()) {
                        Text(
                            stringResource(R.string.anonymous),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text("Please double-check this figure.", style = MaterialTheme.typography.bodySmall)
                        Row {
                            TextButton(onClick = {}) { Text(stringResource(R.string.go_to)) }
                            TextButton(onClick = {}) { Text(stringResource(R.string.resolve)) }
                        }
                        HorizontalDivider()
                    }
                },
                confirmButton = { TextButton(onClick = {}) { Text(stringResource(R.string.close_search)) } },
            )
        }
    }

    @PreviewTest
    @Preview(name = "115-comments-empty-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview115CommentsEmptyDialog() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.comments_1, 0)) },
                text = { Text(stringResource(R.string.no_comments_yet_use_insert_comment_to_ad)) },
                confirmButton = { TextButton(onClick = {}) { Text(stringResource(R.string.close_search)) } },
            )
        }
    }

    @PreviewTest
    @Preview(name = "116-tracked-changes-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview116TrackedChangesDialog() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.tracked_changes, 1)) },
                text = {
                    Column(Modifier.fillMaxWidth()) {
                        Text(
                            stringResource(R.string.tracked_change_author_date, "Insertion", "Alex", " · 2026-10-01"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Row {
                            TextButton(onClick = {}) { Text(stringResource(R.string.accept)) }
                            TextButton(onClick = {}) { Text(stringResource(R.string.reject)) }
                        }
                        HorizontalDivider()
                    }
                },
                confirmButton = {
                    Row {
                        TextButton(onClick = {}) { Text(stringResource(R.string.accept_all)) }
                        TextButton(onClick = {}) { Text(stringResource(R.string.reject_all)) }
                    }
                },
                dismissButton = { TextButton(onClick = {}) { Text(stringResource(R.string.close_search)) } },
            )
        }
    }

    @PreviewTest
    @Preview(name = "117-tracked-changes-empty-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview117TrackedChangesEmptyDialog() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.tracked_changes, 0)) },
                text = { Text(stringResource(R.string.no_tracked_changes_in_this_document)) },
                confirmButton = { TextButton(onClick = {}) { Text(stringResource(R.string.close_search)) } },
            )
        }
    }

    @PreviewTest
    @Preview(name = "118-page-setup-portrait", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview118PageSetupPortrait() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.page_setup_1)) },
                text = {
                    Column {
                        Text(stringResource(R.string.paper_size), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Row {
                            TextButton(onClick = {}) { Text("● A4") }
                            TextButton(onClick = {}) { Text("Letter") }
                        }
                        Text(stringResource(R.string.orientation), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Row {
                            TextButton(onClick = {}) { Text(stringResource(R.string.portrait)) }
                            TextButton(onClick = {}) { Text(stringResource(R.string.landscape_1)) }
                        }
                        Text(stringResource(R.string.margins), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Row {
                            TextButton(onClick = {}) { Text(stringResource(R.string.narrow)) }
                            TextButton(onClick = {}) { Text(stringResource(R.string.normal)) }
                            TextButton(onClick = {}) { Text(stringResource(R.string.wide_1)) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = {}) { Text(stringResource(R.string.apply)) } },
                dismissButton = { TextButton(onClick = {}) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }

    @PreviewTest
    @Preview(name = "119-page-setup-landscape", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview119PageSetupLandscape() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.page_setup_1)) },
                text = {
                    Column {
                        Text(stringResource(R.string.orientation), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Row {
                            TextButton(onClick = {}) { Text(stringResource(R.string.portrait_1)) }
                            TextButton(onClick = {}) { Text(stringResource(R.string.landscape)) }
                        }
                        Text(stringResource(R.string.margins), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Row {
                            TextButton(onClick = {}) { Text(stringResource(R.string.narrow_1)) }
                            TextButton(onClick = {}) { Text(stringResource(R.string.normal_1)) }
                            TextButton(onClick = {}) { Text(stringResource(R.string.wide)) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = {}) { Text(stringResource(R.string.apply)) } },
                dismissButton = { TextButton(onClick = {}) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }

    @PreviewTest
    @Preview(name = "120-cell-comment-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview120CellCommentDialog() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.cell_comment)) },
                text = {
                    TextField(
                        value = "",
                        onValueChange = {},
                        placeholder = { Text(stringResource(R.string.comment)) },
                        modifier = Modifier.fillMaxWidth().height(120.dp),
                    )
                },
                confirmButton = { TextButton(onClick = {}) { Text(stringResource(R.string.save)) } },
                dismissButton = { TextButton(onClick = {}) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }

    @PreviewTest
    @Preview(name = "121-cell-resize-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview121CellResizeDialog() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.row_column_size_1)) },
                text = {
                    Column {
                        TextField(
                            value = "120",
                            onValueChange = {},
                            label = { Text(stringResource(R.string.column_width_px)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        TextField(
                            value = "32",
                            onValueChange = {},
                            label = { Text(stringResource(R.string.row_height_px)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                confirmButton = { TextButton(onClick = {}) { Text(stringResource(R.string.apply)) } },
                dismissButton = { TextButton(onClick = {}) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }

    @PreviewTest
    @Preview(name = "122-slide-notes-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview122SlideNotesDialog() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.speaker_notes)) },
                text = {
                    TextField(
                        value = "",
                        onValueChange = {},
                        placeholder = { Text(stringResource(R.string.notes_for_this_slide)) },
                        modifier = Modifier.fillMaxWidth().height(140.dp),
                    )
                },
                confirmButton = { TextButton(onClick = {}) { Text(stringResource(R.string.save)) } },
                dismissButton = { TextButton(onClick = {}) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }

    @PreviewTest
    @Preview(name = "123-slide-transition-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview123SlideTransitionDialog() {
        DynamicTheme(darkTheme = true) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.slide_transition_1)) },
                text = { TextButton(onClick = {}) { Text("Fade") } },
                confirmButton = { TextButton(onClick = {}) { Text(stringResource(R.string.apply)) } },
                dismissButton = { TextButton(onClick = {}) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }

    @PreviewTest
    @Preview(name = "124-drawing-and-empty-views", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview124DrawingAndEmptyViews() {
        DynamicTheme(darkTheme = true) {
            OfficeLightTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    DrawingView(doc = SampleDrawing)
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "125-empty-states", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview125EmptyStates() {
        TranslateSurface {
            Card(Modifier.fillMaxWidth()) {
                DrawingView(doc = OdfDocument.Drawing(title = "Empty.odg", pages = emptyList()))
            }
            Card(Modifier.fillMaxWidth()) {
                SpreadsheetView(
                    doc = OdfDocument.Spreadsheet(title = "Empty.ods", sheets = emptyList()),
                    values = EmptySpreadsheetValues,
                )
            }
            Card(Modifier.fillMaxWidth()) {
                PresentationView(doc = OdfDocument.Presentation(title = "Empty.odp", slides = emptyList()))
            }
            Card(Modifier.fillMaxWidth()) {
                TableView(table = OdfTable(rows = emptyList()), blockIndex = 0)
            }
        }
    }

    @PreviewTest
    @Preview(name = "126-spreadsheet-edit-controls", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview126SpreadsheetEditControls() {
        TranslateSurface {
            SpreadsheetEditBar(
                doc = SampleTwoSheets,
                selectedSheet = 0,
                editingCell = Triple(0, 1, 1),
                editText = TextFieldValue("1200"),
                onEditTextChange = {},
                onCommitCell = { _, _, _, _ -> },
                onAdvanceCell = { _, _ -> },
                onCellSelected = { _, _, _ -> },
            )
            HorizontalDivider()
            SpreadsheetEditToolbar(
                doc = SampleTwoSheets,
                selectedSheet = 0,
                editingCell = Triple(0, 1, 1),
                onAddRow = { _, _ -> },
                onAddColumn = {},
                onDeleteRow = { _, _ -> },
                onDeleteColumn = { _, _ -> },
                onEditingCleared = {},
                onShowSort = {},
                onSetFreeze = { _, _, _ -> },
                onDeleteSheetClick = {},
            )
            HorizontalDivider()
            SpreadsheetEditToolbar(
                doc = SampleTwoSheets,
                selectedSheet = 0,
                editingCell = null,
                onAddRow = { _, _ -> },
                onAddColumn = {},
                onDeleteRow = { _, _ -> },
                onDeleteColumn = { _, _ -> },
                onEditingCleared = {},
                onShowSort = {},
                onSetFreeze = { _, _, _ -> },
                onDeleteSheetClick = {},
            )
            HorizontalDivider()
            SpreadsheetEditToolbar(
                doc = SampleTwoSheets,
                selectedSheet = 1,
                editingCell = null,
                onAddRow = { _, _ -> },
                onAddColumn = {},
                onDeleteRow = { _, _ -> },
                onDeleteColumn = { _, _ -> },
                onEditingCleared = {},
                onShowSort = {},
                onSetFreeze = { _, _, _ -> },
                onDeleteSheetClick = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "127-rename-sheet-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview127RenameSheetDialog() {
        DynamicTheme(darkTheme = true) {
            SpreadsheetDialogs(
                doc = SampleTwoSheets,
                selectedSheet = 0,
                showRenameSheet = true,
                renameText = "Q3",
                onRenameTextChange = {},
                onRenameConfirm = {},
                onRenameDismiss = {},
                showSortDialog = false,
                onSort = { _, _ -> },
                onSortDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "128-presentation-edit", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview128PresentationEdit() {
        DynamicTheme(darkTheme = true) {
            OfficeLightTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    PresentationView(doc = SamplePresentationWithNotes, isEditMode = true)
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "129-slide-notes-expanded", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview129SlideNotesExpanded() {
        DynamicTheme(darkTheme = true) {
            OfficeLightTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    SlideCard(slide = SampleSlideWithNotes, initialNotesExpanded = true)
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "130-outline-bookmarks", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview130OutlineBookmarks() {
        DynamicTheme(darkTheme = true) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                OfficeOutlinePane(
                    bookmarks = listOf(OdfBookmark("Executive Summary", 0)),
                    headings = listOf(HeadingItem("Overview", 1, 0), HeadingItem("Findings", 2, 1)),
                    listState = rememberLazyListState(),
                    drawerState = rememberDrawerState(DrawerValue.Open),
                    scope = rememberCoroutineScope(),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "131-find-replace-and-bars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview131FindReplaceAndBars() {
        TranslateSurface {
            PresenceBanner(
                presence = listOf(
                    OfficePresence(id = "u1", name = "Alice", typing = true, ts = 1_700_000_000_000L, loc = "Sheet 1"),
                ),
            )
            Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("⏱ 02:15", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {}) { Text(stringResource(R.string.reset)) }
                    TextButton(onClick = {}) { Text(stringResource(R.string.stop)) }
                }
            }
            TextField(
                value = "",
                onValueChange = {},
                placeholder = { Text(stringResource(R.string.search_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                trailingIcon = {
                    Row {
                        TextButton(onClick = {}) { Text(stringResource(R.string.replace_1)) }
                        TextButton(onClick = {}) { Text(stringResource(R.string.hide)) }
                    }
                },
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    value = "",
                    onValueChange = {},
                    placeholder = { Text(stringResource(R.string.replace_hint)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {}) { Text(stringResource(R.string.one)) }
                TextButton(onClick = {}) { Text(stringResource(R.string.all)) }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                TextButton(onClick = {}) { Text(stringResource(R.string.case_on)) }
                TextButton(onClick = {}) { Text(stringResource(R.string.case_1)) }
                TextButton(onClick = {}) { Text(stringResource(R.string.word)) }
                TextButton(onClick = {}) { Text(stringResource(R.string.word_1)) }
            }
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.words_characters_min_read, 120, 650, 1),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "132-file-and-view-menus", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview132FileAndViewMenus() {
        TranslateSurface {
            Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                    TextButton(onClick = {}) { Text(stringResource(R.string.file)) }
                    TextButton(onClick = {}) { Text(stringResource(R.string.insert)) }
                    TextButton(onClick = {}) { Text(stringResource(R.string.view)) }
                }
            }
            MenuCard {
                DropdownMenuItem(text = { Text(stringResource(R.string.save)) }, leadingIcon = { IconSave() }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.save_as_1)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.synced_to_cloud)) }, enabled = false, leadingIcon = { IconSave() }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.share_online_1)) }, leadingIcon = { IconShare() }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.print_doc)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.share)) }, leadingIcon = { IconShare() }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.export)) }, leadingIcon = { IconDownload() }, onClick = {})
                HorizontalDivider()
                DropdownMenuItem(text = { Text(stringResource(R.string.settings)) }, leadingIcon = { IconSettings() }, onClick = {})
            }
            MenuCard {
                DropdownMenuItem(text = { Text(stringResource(R.string.zoom_text)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.presentation_timer)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.comments)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.track_changes)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.page_setup)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.words_chars_min, 120, 650, 1)) }, enabled = false, onClick = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "133-view-toggle-menus", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview133ViewToggleMenus() {
        TranslateSurface {
            MenuCard {
                DropdownMenuItem(text = { Text(stringResource(R.string.night_reading_mode)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.night_reading_mode_1)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.document_dark_mode)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.document_dark_mode_1)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.word_count_bar)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.word_count_bar_1)) }, onClick = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "134-export-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview134ExportMenu() {
        TranslateSurface {
            MenuCard {
                DropdownMenuItem(text = { Text(stringResource(R.string.export_as_text)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.flat_odf)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.word_docx)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.pdf_pdf)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.html_html)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.rich_text_rtf)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.epub_epub)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.latex_tex)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.markdown_md)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.text_txt)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.excel_xlsx)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.csv)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.tsv)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.powerpoint_pptx)) }, onClick = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "135-insert-menu-fields", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview135InsertMenuFields() {
        TranslateSurface {
            MenuCard {
                DropdownMenuItem(text = { Text(stringResource(R.string.image_1)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.chart)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.special_character_1)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.date_field)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.time_field)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.page_number)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.page_count)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.file_name)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.title_field)) }, onClick = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "136-insert-menu-elements", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview136InsertMenuElements() {
        TranslateSurface {
            MenuCard {
                DropdownMenuItem(text = { Text(stringResource(R.string.bookmark)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.footnote)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.comment_1)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.table_of_contents)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.header_footer)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.horizontal_line)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.page_break)) }, onClick = {})
            }
            MenuCard {
                DropdownMenuItem(text = { Text(stringResource(R.string.shape)) }, trailingIcon = { IconArrowDropDown() }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.chart_1)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.table_1)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.rectangle)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.ellipse)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.line)) }, onClick = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "137-text-style-and-align", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview137TextStyleAndAlign() {
        TranslateSurface {
            MenuCard {
                DropdownMenuItem(text = { Text(stringResource(R.string.normal)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.heading_1)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.heading_2)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.heading_3)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.heading_4)) }, onClick = {})
            }
            MenuCard {
                DropdownMenuItem(text = { Text(stringResource(R.string.left)) }, leadingIcon = { IconFormatAlignLeft() }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.center)) }, leadingIcon = { IconFormatAlignCenter() }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.right)) }, leadingIcon = { IconFormatAlignRight() }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.justify)) }, leadingIcon = { IconFormatAlignJustify() }, onClick = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "138-text-more-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview138TextMoreMenu() {
        TranslateSurface {
            MenuCard {
                DropdownMenuItem(text = { Text(stringResource(R.string.font_size_2)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.clear_formatting)) }, onClick = {})
                HorizontalDivider()
                DropdownMenuItem(text = { Text(stringResource(R.string.demote_list_item)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.promote_list_item)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.restart_numbering)) }, onClick = {})
                HorizontalDivider()
                DropdownMenuItem(text = { Text(stringResource(R.string.duplicate_paragraph)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.move_paragraph_up)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.move_paragraph_down)) }, onClick = {})
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.delete_paragraph), color = MaterialTheme.colorScheme.error) },
                    onClick = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "139-text-table-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview139TextTableMenu() {
        TranslateSurface {
            Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {}) {
                        Text(stringResource(R.string.table))
                        IconArrowDropDown()
                    }
                }
            }
            MenuCard {
                DropdownMenuItem(text = { Text(stringResource(R.string.insert_table)) }, onClick = {})
                HorizontalDivider()
                DropdownMenuItem(text = { Text(stringResource(R.string.insert_row_below)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.insert_column_right)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.delete_row)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.delete_column)) }, onClick = {})
                HorizontalDivider()
                DropdownMenuItem(text = { Text(stringResource(R.string.bold_cell)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.italic_cell)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.merge_with_right)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.merge_with_below)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.unmerge_cell)) }, onClick = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "140-cell-format-and-more", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview140CellFormatAndMore() {
        TranslateSurface {
            Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {}) { Text(stringResource(R.string.fill)) }
                    TextButton(onClick = {}) { Text(stringResource(R.string.border)) }
                    TextButton(onClick = {}) { Text(stringResource(R.string.unmerge)) }
                }
            }
            MenuCard {
                DropdownMenuItem(text = { Text(stringResource(R.string.fill_down)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.border_color)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.comment_1)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.row_column_size)) }, onClick = {})
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.number_format)) },
                    trailingIcon = { IconArrowDropDown() },
                    onClick = {},
                )
            }
            MenuCard {
                DropdownMenuItem(text = { Text(stringResource(R.string.duplicate)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.bring_to_front)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.send_to_back)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.rotate_90)) }, onClick = {})
                HorizontalDivider()
                DropdownMenuItem(text = { Text(stringResource(R.string.speaker_notes_1)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.slide_background)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.slide_transition)) }, onClick = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "141-number-format-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview141NumberFormatMenu() {
        TranslateSurface {
            MenuCard {
                DropdownMenuItem(text = { Text(stringResource(R.string.general)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.number_2_dp)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.integer)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.percent)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.currency)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.date)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.time)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.scientific)) }, onClick = {})
                DropdownMenuItem(text = { Text(stringResource(R.string.fraction)) }, onClick = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "142-snackbars-and-status", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview142SnackbarsAndStatus() {
        TranslateSurface {
            Snackbar { Text(stringResource(R.string.join_request_sending)) }
            Snackbar { Text(stringResource(R.string.join_request_sent)) }
            Snackbar { Text(stringResource(R.string.join_request_failed)) }
            Snackbar { Text(stringResource(R.string.sync_push_failed_retrying)) }
            Snackbar { Text(stringResource(R.string.sync_pull_failed_retrying)) }
            Snackbar { Text(stringResource(R.string.saved)) }
            Snackbar { Text(stringResource(R.string.save_failed, "Permission denied")) }
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(R.string.unknown), style = MaterialTheme.typography.labelMedium)
                    Text(stringResource(R.string.typing), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
