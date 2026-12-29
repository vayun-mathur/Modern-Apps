package com.vayunmathur.pdf.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.BottomAppBar
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DrawerValue
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.ExtendedFloatingActionButton
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCamera
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.IconUpload
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberDrawerState
import com.vayunmathur.pdf.R
import com.vayunmathur.pdf.data.CapturedImage
import com.vayunmathur.pdf.data.Quadrilateral
import com.vayunmathur.pdf.platform.EditablePageObject
import com.vayunmathur.pdf.platform.PageObjectKind
import com.vayunmathur.pdf.platform.PdfPrimitive
import com.vayunmathur.pdf.platform.SafeFormField
import com.vayunmathur.pdf.platform.SafeLink
import com.vayunmathur.pdf.platform.SafeOutlineItem
import com.vayunmathur.pdf.platform.SafePdfPage
import com.vayunmathur.pdf.platform.ScanFilter

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val PAGE_W = 612f
private const val PAGE_H = 792f
private val INK = 0xFF1B1B1B.toInt()
private val MUTED = 0xFF6E6E6E.toInt()
private val RULE = 0xFFC4C4C4.toInt()

private val SamplePage =
    SafePdfPage(
        width = PAGE_W,
        height = PAGE_H,
        primitives =
            listOf(
                PdfPrimitive.Text(Offset(64f, 716f), 21f, INK, "Annual Field Report", isBold = true),
                PdfPrimitive.StrokePath(RULE, 1f, FloatArray(0), 0f, listOf(Offset(64f, 702f), Offset(548f, 702f))),
                PdfPrimitive.Text(Offset(64f, 670f), 11f, INK, "Prepared for the regional survey committee."),
                PdfPrimitive.Text(Offset(64f, 630f), 11f, 0xFF2E5AAC.toInt(), "Reference dataset: https://example.com"),
                PdfPrimitive.Text(Offset(64f, 590f), 11f, 0xFF2E5AAC.toInt(), "See Section 3 (page 3) for summary tables."),
                PdfPrimitive.Text(Offset(64f, 520f), 11f, INK, "Reviewer sign-off:"),
                PdfPrimitive.Text(Offset(64f, 64f), 9f, MUTED, "1"),
            ),
    )

private val TranslateOutline =
    listOf(
        SafeOutlineItem(0, 0, "Cover"),
        SafeOutlineItem(0, 1, "1. Introduction"),
        SafeOutlineItem(0, 2, "2. Results"),
    )

private val EmptyLaunchers = SafePdfLauncherSet(saveCopy = {}, saveEncrypted = {}, pickImage = {})

@Composable
private fun PreviewSnackbar(
    message: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth().padding(16.dp),
        shape = MaterialTheme.shapes.extraSmall,
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 6.dp,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        )
    }
}

@Composable
private fun PreviewMenuCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.widthIn(min = 180.dp, max = 260.dp),
        shape = MaterialTheme.shapes.extraSmall,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
        shadowElevation = 4.dp,
    ) {
        Column(modifier = Modifier.padding(vertical = 8.dp), content = content)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PreviewViewerShell(
    state: SafePdfViewerState,
    bundle: SafePdfDocumentBundle,
    scroll: SafePdfScrollState = rememberSafePdfScrollState(),
    zoom: SafePdfZoomState = remember { SafePdfZoomState() },
    pageViewer: @Composable (Modifier) -> Unit,
) {
    SafePdfViewerChrome(
        state = state,
        bundle = bundle,
        scroll = scroll,
        zoom = zoom,
        drawerState = rememberDrawerState(DrawerValue.Closed),
        outlineState = rememberPdfOutlineState(),
        pageViewer = pageViewer,
        searchFocus = remember { FocusRequester() },
        onBack = {},
        onShare = {},
        onSaveInPlace = {},
        onSaveCopyName = {},
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PreviewCaptureSnackbar(messageRes: Int) {
    val uploadImageDesc = stringResource(R.string.upload_image)
    val capturePhotoDesc = stringResource(R.string.capture_photo)
    val addPageDesc = stringResource(R.string.capture_add_page)
    AppScaffold(
        title = stringResource(R.string.capture_pdf_title),
        onNavigateBack = {},
        actions = {
            IconButton(
                onClick = {},
                modifier = Modifier.semantics { contentDescription = uploadImageDesc },
            ) { IconUpload() }
        },
        bottomBar = {
            BottomAppBar(contentPadding = PaddingValues(8.dp), modifier = Modifier.height(100.dp)) {
                CaptureThumbnailStrip(
                    images = emptyList(),
                    selectedIndex = null,
                    thumbnailSizePx = 160,
                    addPageDesc = addPageDesc,
                    vertical = false,
                    onSelectPage = {},
                    onMove = { _, _ -> },
                )
            }
        },
        snackbarHost = { PreviewSnackbar(stringResource(messageRes)) },
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding).background(Color(0xFF141414)),
            contentAlignment = Alignment.BottomCenter,
        ) {
            FloatingActionButton(
                onClick = {},
                modifier =
                    Modifier
                        .padding(bottom = 32.dp)
                        .semantics { contentDescription = capturePhotoDesc },
            ) { IconCamera() }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PreviewCutGlueSnackbar(messageRes: Int) {
    Box(Modifier.fillMaxSize()) {
        CutGlueContent(
            pageKeys = emptyList(),
            renderPage = { null },
        )
        PreviewSnackbar(
            message = stringResource(messageRes),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp),
        )
    }
}

/**
 * Translator context captures (`group = "translate"`) for `:pdf` so every
 * translatable string has an exact red-box bounding rect in `strings.json`
 * without altering the F-Droid store listing buckets.
 */
class TranslatePreviews {

    @PreviewTest
    @Preview(name = "90-viewer-reading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90ViewerReading() {
        DynamicTheme(darkTheme = true) {
            val scope = rememberCoroutineScope()
            val state = remember { SafePdfViewerState(scope).apply { pageCount = 6 } }
            val scroll = rememberSafePdfScrollState().apply { pageCount = 6 }
            val zoom = remember { SafePdfZoomState() }
            val bundle =
                remember {
                    SafePdfDocumentBundle(
                        loadState = LoadState.Loading,
                        document = null,
                        outline = TranslateOutline,
                        hasRedactions = true,
                        ocrEngine = null,
                    )
                }
            PreviewViewerShell(state = state, bundle = bundle, scroll = scroll, zoom = zoom) { mod ->
                val topPad = with(LocalDensity.current) { scroll.topPaddingPx.toDp() }
                Box(mod.background(MaterialTheme.colorScheme.surface)) {
                    SafePdfPageCanvas(page = SamplePage, modifier = Modifier.padding(top = topPad)) { _, ch, scale ->
                        NonEditOverlay(
                            page = SamplePage,
                            links =
                                listOf(
                                    SafeLink(64f, 620f, 380f, 648f, -1, "https://example.com"),
                                    SafeLink(64f, 580f, 340f, 608f, 2, ""),
                                ),
                            ch = ch,
                            scale = scale,
                            ocr = null,
                            onLinkPage = {},
                        )
                        FormFieldOverlay(
                            fields =
                                listOf(
                                    SafeFormField(
                                        id = 1L,
                                        type = 3,
                                        x0 = 64f,
                                        y0 = 468f,
                                        x1 = 240f,
                                        y1 = 508f,
                                        name = "signature",
                                        value = "",
                                        checked = false,
                                    ),
                                ),
                            ch = ch,
                            scale = scale,
                            document = null,
                            index = 0,
                            scope = scope,
                            onEdited = {},
                        )
                    }
                    PdfPageScroller(scroll = scroll, zoom = zoom, pageCount = 6)
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "91-viewer-search-matches", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91ViewerSearchMatches() {
        DynamicTheme(darkTheme = true) {
            val scope = rememberCoroutineScope()
            val state =
                remember {
                    SafePdfViewerState(scope).apply {
                        searching = true
                        query = "report"
                        caseSensitive = true
                        matches =
                            listOf(
                                0 to Rect(64f, 700f, 180f, 720f),
                                0 to Rect(64f, 660f, 180f, 680f),
                                1 to Rect(64f, 520f, 180f, 540f),
                            )
                        matchIndex = 1
                    }
                }
            val bundle = remember { SafePdfDocumentBundle(LoadState.Loading, null, TranslateOutline, false, null) }
            PreviewViewerShell(state = state, bundle = bundle) { mod ->
                Box(mod.background(MaterialTheme.colorScheme.surface)) {
                    SafePdfPageCanvas(page = SamplePage)
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "92-viewer-search-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92ViewerSearchEmpty() {
        DynamicTheme(darkTheme = true) {
            val scope = rememberCoroutineScope()
            val state =
                remember {
                    SafePdfViewerState(scope).apply {
                        searching = true
                        query = ""
                    }
                }
            val bundle = remember { SafePdfDocumentBundle(LoadState.Loading, null, TranslateOutline, false, null) }
            PreviewViewerShell(state = state, bundle = bundle) { mod ->
                Box(mod.background(MaterialTheme.colorScheme.surface)) {
                    SafePdfPageCanvas(page = null)
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-viewer-search-no-matches", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93ViewerSearchNoMatches() {
        DynamicTheme(darkTheme = true) {
            val scope = rememberCoroutineScope()
            val state =
                remember {
                    SafePdfViewerState(scope).apply {
                        searching = true
                        query = "zzzz"
                        matches = emptyList()
                    }
                }
            val bundle = remember { SafePdfDocumentBundle(LoadState.Loading, null, TranslateOutline, false, null) }
            PreviewViewerShell(state = state, bundle = bundle) { mod ->
                Box(mod.background(MaterialTheme.colorScheme.surface)) {
                    SafePdfPageCanvas(page = null, failureReason = "decode failed")
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-viewer-edit-mode", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94ViewerEditMode() {
        DynamicTheme(darkTheme = true) {
            val scope = rememberCoroutineScope()
            val state =
                remember {
                    SafePdfViewerState(scope).apply {
                        editMode = true
                        tool = EditTool.LINE
                        undoStack.add(EditAction(0, 1L, EditKind.ADDED))
                        polyDraft = PolyDraft(0, listOf(Offset(80f, 520f), Offset(220f, 560f)), false)
                    }
                }
            val scroll = rememberSafePdfScrollState()
            val bundle = remember { SafePdfDocumentBundle(LoadState.Loading, null, TranslateOutline, false, null) }
            PreviewViewerShell(state = state, bundle = bundle, scroll = scroll) { mod ->
                val topPad = with(LocalDensity.current) { scroll.topPaddingPx.toDp() }
                Box(mod.background(MaterialTheme.colorScheme.surface)) {
                    SafePdfPageCanvas(page = SamplePage.copy(truncated = true), modifier = Modifier.padding(top = topPad))
                    PreviewMenuCard(modifier = Modifier.align(Alignment.TopEnd).padding(top = topPad + 48.dp, end = 8.dp)) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(R.string.pdf_save),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            onClick = {},
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(R.string.save_as_u2026),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            onClick = {},
                        )
                    }
                    PreviewMenuCard(modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 12.dp)) {
                        LineToolsMenuItems(tool = EditTool.LINE, onSelect = {})
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "95-viewer-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95ViewerError() {
        DynamicTheme(darkTheme = true) {
            val scope = rememberCoroutineScope()
            val state = remember { SafePdfViewerState(scope) }
            val scroll = rememberSafePdfScrollState()
            val (zoom, transform) = rememberSafePdfZoomState(scroll)
            val bundle = remember { SafePdfDocumentBundle(LoadState.Error(notPdf = false), null, emptyList(), false, null) }
            PreviewViewerShell(state = state, bundle = bundle, scroll = scroll, zoom = zoom) { mod ->
                SafePdfPageViewer(
                    modifier = mod,
                    bundle = bundle,
                    state = state,
                    zoom = zoom,
                    transform = transform,
                    scroll = scroll,
                    launchers = EmptyLaunchers,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-viewer-not-pdf", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96ViewerNotPdf() {
        DynamicTheme(darkTheme = true) {
            val scope = rememberCoroutineScope()
            val state = remember { SafePdfViewerState(scope) }
            val scroll = rememberSafePdfScrollState()
            val (zoom, transform) = rememberSafePdfZoomState(scroll)
            val bundle = remember { SafePdfDocumentBundle(LoadState.Error(notPdf = true), null, emptyList(), false, null) }
            PreviewViewerShell(state = state, bundle = bundle, scroll = scroll, zoom = zoom) { mod ->
                SafePdfPageViewer(
                    modifier = mod,
                    bundle = bundle,
                    state = state,
                    zoom = zoom,
                    transform = transform,
                    scroll = scroll,
                    launchers = EmptyLaunchers,
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-password-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97PasswordDialog() {
        DynamicTheme(darkTheme = true) {
            val scope = rememberCoroutineScope()
            val state = remember { SafePdfViewerState(scope) }
            val bundle = remember { SafePdfDocumentBundle(LoadState.Loading, null, emptyList(), false, null) }
            PreviewViewerShell(state = state, bundle = bundle) { mod ->
                Box(mod.background(MaterialTheme.colorScheme.surface))
            }
            SafePdfPasswordPrompt(
                pwInput = "",
                onPwInput = {},
                pwError = true,
                onOpen = {},
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "98-sticky-note-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98StickyNoteDialog() {
        DynamicTheme(darkTheme = true) {
            val scope = rememberCoroutineScope()
            val state =
                remember {
                    SafePdfViewerState(scope).apply {
                        editMode = true
                        pendingNote = 0 to Offset(100f, 500f)
                    }
                }
            val bundle = remember { SafePdfDocumentBundle(LoadState.Loading, null, TranslateOutline, false, null) }
            PreviewViewerShell(state = state, bundle = bundle) { mod ->
                Box(mod.background(MaterialTheme.colorScheme.surface)) {
                    SafePdfPageCanvas(page = SamplePage)
                }
            }
            SafePdfPendingDialogs(state = state, document = null, launchers = EmptyLaunchers)
        }
    }

    @PreviewTest
    @Preview(name = "99-callout-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99CalloutDialog() {
        DynamicTheme(darkTheme = true) {
            val scope = rememberCoroutineScope()
            val state =
                remember {
                    SafePdfViewerState(scope).apply {
                        editMode = true
                        pendingCallout = Triple(0, Offset(100f, 500f), Offset(260f, 560f))
                    }
                }
            val bundle = remember { SafePdfDocumentBundle(LoadState.Loading, null, TranslateOutline, false, null) }
            PreviewViewerShell(state = state, bundle = bundle) { mod ->
                Box(mod.background(MaterialTheme.colorScheme.surface)) {
                    SafePdfPageCanvas(page = SamplePage)
                }
            }
            SafePdfPendingDialogs(state = state, document = null, launchers = EmptyLaunchers)
        }
    }

    @PreviewTest
    @Preview(name = "99a-encrypt-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99aEncryptDialog() {
        DynamicTheme(darkTheme = true) {
            val scope = rememberCoroutineScope()
            val state = remember { SafePdfViewerState(scope).apply { showEncrypt = true } }
            val bundle = remember { SafePdfDocumentBundle(LoadState.Loading, null, TranslateOutline, false, null) }
            PreviewViewerShell(state = state, bundle = bundle) { mod ->
                Box(mod.background(MaterialTheme.colorScheme.surface)) {
                    SafePdfPageCanvas(page = SamplePage)
                }
            }
            SafePdfPendingDialogs(state = state, document = null, launchers = EmptyLaunchers)
        }
    }

    @PreviewTest
    @Preview(name = "99b-style-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bStyleDialog() {
        DynamicTheme(darkTheme = true) {
            val scope = rememberCoroutineScope()
            val state = remember { SafePdfViewerState(scope).apply { editMode = true } }
            val bundle = remember { SafePdfDocumentBundle(LoadState.Loading, null, TranslateOutline, false, null) }
            PreviewViewerShell(state = state, bundle = bundle) { mod ->
                Box(mod.background(MaterialTheme.colorScheme.surface)) {
                    SafePdfPageCanvas(page = SamplePage)
                }
            }
            StyleDialog(
                color = Color.Red,
                onColor = {},
                opacity = 0.75f,
                onOpacity = {},
                strokeWidth = 2f,
                onWidth = {},
                onDismiss = {},
            )
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @PreviewTest
    @Preview(name = "99c-crop-actions", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99cCropActions() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.crop_image),
                onNavigateBack = {},
                actions = {
                    Button(onClick = {}) {
                        Text(stringResource(R.string.auto_detect), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                snackbarHost = { PreviewSnackbar(stringResource(R.string.crop_load_error)) },
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .padding(top = 24.dp, bottom = 128.dp, start = 48.dp, end = 48.dp)
                            .background(Color.White),
                    ) {
                        CropOverlay(
                            quadrilateral =
                                Quadrilateral(
                                    topLeft = Offset(0.08f, 0.08f),
                                    topRight = Offset(0.92f, 0.08f),
                                    bottomRight = Offset(0.92f, 0.92f),
                                    bottomLeft = Offset(0.08f, 0.92f),
                                ),
                            onQuadrilateralChange = {},
                            bitmap = null,
                        )
                    }
                    ExtendedFloatingActionButton(
                        onClick = {},
                        text = { Text(stringResource(R.string.continue_label)) },
                        icon = { IconSave() },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 84.dp),
                    )
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @PreviewTest
    @Preview(name = "99d-capture-options", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99dCaptureOptions() {
        DynamicTheme(darkTheme = true) {
            val uploadImageDesc = stringResource(R.string.upload_image)
            val scanOptionsDesc = stringResource(R.string.scan_options)
            val addPageDesc = stringResource(R.string.capture_add_page)
            val capturePhotoDesc = stringResource(R.string.capture_photo)
            AppScaffold(
                title = stringResource(R.string.capture_pdf_title),
                onNavigateBack = {},
                actions = {
                    IconButton(
                        onClick = {},
                        modifier = Modifier.semantics { contentDescription = uploadImageDesc },
                    ) { IconUpload() }
                    IconButton(
                        onClick = {},
                        modifier = Modifier.semantics { contentDescription = scanOptionsDesc },
                    ) { IconMoreVert() }
                    IconButton(onClick = {}) { IconSave() }
                },
                bottomBar = {
                    BottomAppBar(contentPadding = PaddingValues(8.dp), modifier = Modifier.height(100.dp)) {
                        CaptureThumbnailStrip(
                            images = listOf(CapturedImage(uri = Uri.EMPTY, id = 1L)),
                            selectedIndex = 0,
                            thumbnailSizePx = 160,
                            addPageDesc = addPageDesc,
                            vertical = false,
                            onSelectPage = {},
                            onMove = { _, _ -> },
                        )
                    }
                },
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding).background(Color(0xFF141414))) {
                    PreviewMenuCard(modifier = Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp)) {
                        ScanOptionsMenuItems(
                            scanFilter = ScanFilter.GRAYSCALE,
                            addOcr = true,
                            onSelectFilter = {},
                            onToggleOcr = {},
                        )
                    }
                    FloatingActionButton(
                        onClick = {},
                        modifier =
                            Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 32.dp)
                                .semantics { contentDescription = capturePhotoDesc },
                    ) { IconCamera() }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99e-cut-glue-empty-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99eCutGlueEmptyMenu() {
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize()) {
                CutGlueContent(
                    pageKeys = emptyList(),
                    renderPage = { null },
                )
                PreviewMenuCard(modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 92.dp)) {
                    CutGlueAppendMenuItems(onAppendImage = {}, onAppendPdf = {})
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99f-viewer-saved-snackbar", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99fViewerSavedSnackbar() {
        DynamicTheme(darkTheme = true) {
            val scope = rememberCoroutineScope()
            val state = remember { SafePdfViewerState(scope) }
            val bundle = remember { SafePdfDocumentBundle(LoadState.Loading, null, TranslateOutline, false, null) }
            Box(Modifier.fillMaxSize()) {
                PreviewViewerShell(state = state, bundle = bundle) { mod ->
                    Box(mod.background(MaterialTheme.colorScheme.surface)) {
                        SafePdfPageCanvas(page = SamplePage)
                    }
                }
                PreviewSnackbar(
                    message = stringResource(R.string.pdf_saved),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99g-viewer-save-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99gViewerSaveError() {
        DynamicTheme(darkTheme = true) {
            val scope = rememberCoroutineScope()
            val state = remember { SafePdfViewerState(scope) }
            val bundle = remember { SafePdfDocumentBundle(LoadState.Loading, null, TranslateOutline, false, null) }
            Box(Modifier.fillMaxSize()) {
                PreviewViewerShell(state = state, bundle = bundle) { mod ->
                    Box(mod.background(MaterialTheme.colorScheme.surface)) {
                        SafePdfPageCanvas(page = SamplePage)
                    }
                }
                PreviewSnackbar(
                    message = stringResource(R.string.pdf_save_error),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99h-viewer-image-stamp-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99hViewerImageStampError() {
        DynamicTheme(darkTheme = true) {
            val scope = rememberCoroutineScope()
            val state = remember { SafePdfViewerState(scope).apply { editMode = true; tool = EditTool.IMAGE } }
            val bundle = remember { SafePdfDocumentBundle(LoadState.Loading, null, TranslateOutline, false, null) }
            Box(Modifier.fillMaxSize()) {
                PreviewViewerShell(state = state, bundle = bundle) { mod ->
                    Box(mod.background(MaterialTheme.colorScheme.surface)) {
                        SafePdfPageCanvas(page = SamplePage)
                    }
                }
                PreviewSnackbar(
                    message = stringResource(R.string.image_stamp_error),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 84.dp),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99i-capture-camera-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99iCaptureCameraError() {
        DynamicTheme(darkTheme = true) {
            PreviewCaptureSnackbar(R.string.camera_error)
        }
    }

    @PreviewTest
    @Preview(name = "99j-capture-photo-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99jCapturePhotoError() {
        DynamicTheme(darkTheme = true) {
            PreviewCaptureSnackbar(R.string.capture_error)
        }
    }

    @PreviewTest
    @Preview(name = "99k-cut-glue-append-pdf-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99kCutGlueAppendPdfError() {
        DynamicTheme(darkTheme = true) {
            PreviewCutGlueSnackbar(R.string.append_pdf_error)
        }
    }

    @PreviewTest
    @Preview(name = "99l-cut-glue-append-image-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99lCutGlueAppendImageError() {
        DynamicTheme(darkTheme = true) {
            PreviewCutGlueSnackbar(R.string.append_image_error)
        }
    }

    @PreviewTest
    @Preview(name = "99m-content-edit-bars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99mContentEditBars() {
        DynamicTheme(darkTheme = true) {
            val scope = rememberCoroutineScope()
            val state =
                remember {
                    SafePdfViewerState(scope).apply {
                        editMode = true
                        tool = EditTool.CONTENT
                    }
                }
            val bundle =
                remember {
                    SafePdfDocumentBundle(LoadState.Loading, null, TranslateOutline, false, null)
                }
            val sampleTextObj =
                EditablePageObject(
                    id = 0,
                    kind = PageObjectKind.Text,
                    x0 = 64f,
                    y0 = 700f,
                    x1 = 260f,
                    y1 = 730f,
                    text = "Annual Field Report",
                    fontSize = 21f,
                )
            val sampleImageObj =
                EditablePageObject(
                    id = 1,
                    kind = PageObjectKind.Image,
                    x0 = 64f,
                    y0 = 500f,
                    x1 = 220f,
                    y1 = 620f,
                    resourceName = "Im0",
                    imageWidth = 100,
                    imageHeight = 80,
                )
            val samplePathObj =
                EditablePageObject(
                    id = 2,
                    kind = PageObjectKind.Path,
                    x0 = 64f,
                    y0 = 400f,
                    x1 = 220f,
                    y1 = 460f,
                    fillArgb = 0xFF1976D2.toInt(),
                    strokeArgb = 0xFF000000.toInt(),
                    lineWidth = 2f,
                )
            Box(Modifier.fillMaxSize()) {
                PreviewViewerShell(state = state, bundle = bundle) { mod ->
                    Box(mod.background(MaterialTheme.colorScheme.surface)) {
                        SafePdfPageCanvas(page = SamplePage)
                        Column(
                            modifier = Modifier.align(Alignment.Center).padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            ContentObjectActionBar(
                                obj = sampleTextObj,
                                onEditText = {},
                                onReplaceImage = {},
                                onRotate90 = {},
                                onRecolorPath = {},
                                onDelete = {},
                                modifier = Modifier.padding(bottom = 12.dp),
                            )
                            ContentObjectActionBar(
                                obj = sampleImageObj,
                                onEditText = {},
                                onReplaceImage = {},
                                onRotate90 = {},
                                onRecolorPath = {},
                                onDelete = {},
                                modifier = Modifier.padding(bottom = 12.dp),
                            )
                            ContentObjectActionBar(
                                obj = samplePathObj,
                                onEditText = {},
                                onReplaceImage = {},
                                onRotate90 = {},
                                onRecolorPath = {},
                                onDelete = {},
                            )
                        }
                    }
                }
                PreviewSnackbar(
                    message = stringResource(R.string.content_edit_error),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 84.dp),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "99n-content-edit-text-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99nContentEditTextDialog() {
        DynamicTheme(darkTheme = true) {
            val scope = rememberCoroutineScope()
            val state =
                remember {
                    SafePdfViewerState(scope).apply {
                        editMode = true
                        tool = EditTool.CONTENT
                    }
                }
            val bundle =
                remember {
                    SafePdfDocumentBundle(LoadState.Loading, null, TranslateOutline, false, null)
                }
            PreviewViewerShell(state = state, bundle = bundle) { mod ->
                Box(mod.background(MaterialTheme.colorScheme.surface)) {
                    SafePdfPageCanvas(page = SamplePage)
                }
            }
            ContentEditTextDialog(
                obj =
                    EditablePageObject(
                        id = 0,
                        kind = PageObjectKind.Text,
                        x0 = 64f,
                        y0 = 700f,
                        x1 = 260f,
                        y1 = 730f,
                        text = "",
                        fontSize = 14f,
                        fillArgb = 0xFF000000.toInt(),
                    ),
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "99o-content-recolor-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99oContentRecolorDialog() {
        DynamicTheme(darkTheme = true) {
            val scope = rememberCoroutineScope()
            val state =
                remember {
                    SafePdfViewerState(scope).apply {
                        editMode = true
                        tool = EditTool.CONTENT
                    }
                }
            val bundle =
                remember {
                    SafePdfDocumentBundle(LoadState.Loading, null, TranslateOutline, false, null)
                }
            PreviewViewerShell(state = state, bundle = bundle) { mod ->
                Box(mod.background(MaterialTheme.colorScheme.surface)) {
                    SafePdfPageCanvas(page = SamplePage)
                }
            }
            ContentRecolorPathDialog(
                obj =
                    EditablePageObject(
                        id = 2,
                        kind = PageObjectKind.Path,
                        x0 = 64f,
                        y0 = 400f,
                        x1 = 220f,
                        y1 = 460f,
                        fillArgb = 0xFF1976D2.toInt(),
                        strokeArgb = 0xFF000000.toInt(),
                        lineWidth = 2f,
                    ),
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }
    }
}
