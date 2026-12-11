package com.vayunmathur.pdf.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.BottomAppBar
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconCrop
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.IconUpload
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.VerticalDivider
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.library.ui.rememberPermissionRequest
import com.vayunmathur.pdf.R
import com.vayunmathur.pdf.platform.PdfViewModel
import com.vayunmathur.pdf.platform.ScanFilter
import com.vayunmathur.pdf.ui.components.CameraPreview
import com.vayunmathur.pdf.ui.components.SubcroppedImage
import com.vayunmathur.library.ui.R as UiR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CapturePdfScreen(
    viewModel: PdfViewModel,
    selectedIndex: Int?,
    onBack: () -> Unit,
    onPdfCreated: (Uri) -> Unit,
    onSelectPage: (Int?) -> Unit,
    onOpenCrop: (Int) -> Unit,
) {
    val context = LocalContext.current
    val messenger = rememberMessenger()
    val pdfSavedMsg = stringResource(R.string.pdf_saved)
    val pdfSaveFailedMsg = stringResource(R.string.pdf_save_error)
    val uploadImageDesc = stringResource(R.string.upload_image)
    val scanOptionsDesc = stringResource(R.string.scan_options)
    val addPageDesc = stringResource(R.string.capture_add_page)
    val images by viewModel.capturedImages.collectAsState()
    val expanded = isExpandedWidth()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }

    val cameraPermissionRequest =
        rememberPermissionRequest(Manifest.permission.CAMERA) { isGranted ->
            hasCameraPermission = isGranted
        }

    val galleryLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            uri?.let {
                val newIndex = viewModel.addCapturedImage(it)
                onSelectPage(newIndex)
                onOpenCrop(newIndex)
            }
        }

    var pendingTargetUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var scanFilterName by rememberSaveable { mutableStateOf(ScanFilter.NONE.name) }
    val scanFilter = ScanFilter.entries.firstOrNull { it.name == scanFilterName } ?: ScanFilter.NONE
    var addOcr by rememberSaveable { mutableStateOf(false) }
    var showScanOptions by rememberSaveable { mutableStateOf(false) }

    val createDocumentLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
            uri?.let { targetUri ->
                pendingTargetUri = targetUri
                viewModel.exportCapturedPdf(targetUri, scanFilter, addOcr)
            }
        }

    LaunchedEffect(Unit) {
        viewModel.pdfWriteResults.collect { result ->
            val pending = pendingTargetUri
            if (pending != null && result.targetUri == pending) {
                pendingTargetUri = null
                if (result.success) {
                    messenger.show(pdfSavedMsg)
                    onPdfCreated(result.targetUri)
                } else {
                    messenger.show(pdfSaveFailedMsg)
                }
            }
        }
    }

    val thumbnailSizePx = with(LocalDensity.current) { 80.dp.roundToPx() }

    AppScaffold(
        title = stringResource(R.string.capture_pdf_title),
        onNavigateBack = onBack,
        actions = {
            val sel = selectedIndex
            if (sel != null) {
                IconButton(onClick = { onOpenCrop(sel) }) {
                    IconCrop()
                }
                IconButton(onClick = {
                    viewModel.removeCapturedImage(sel)
                    onSelectPage(null)
                }) {
                    IconDelete()
                }
            } else {
                IconButton(
                    onClick = { galleryLauncher.launch("image/*") },
                    modifier = Modifier.semantics { contentDescription = uploadImageDesc },
                ) {
                    IconUpload()
                }
                if (images.isNotEmpty()) {
                    Box {
                        IconButton(
                            onClick = { showScanOptions = true },
                            modifier = Modifier.semantics { contentDescription = scanOptionsDesc },
                        ) {
                            IconMoreVert()
                        }
                        DropdownMenu(
                            expanded = showScanOptions,
                            onDismissRequest = { showScanOptions = false },
                        ) {
                            for (f in ScanFilter.entries) {
                                val labelRes =
                                    when (f) {
                                        ScanFilter.NONE -> UiR.string.none
                                        ScanFilter.GRAYSCALE -> R.string.scan_filter_grayscale
                                        ScanFilter.BW -> R.string.scan_filter_bw
                                        ScanFilter.CONTRAST -> R.string.scan_filter_contrast
                                    }
                                DropdownMenuItem(
                                    leadingIcon = {
                                        if (scanFilter == f) IconCheck()
                                    },
                                    text = {
                                        Text(
                                            stringResource(labelRes),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    onClick = { scanFilterName = f.name },
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                leadingIcon = {
                                    if (addOcr) IconCheck()
                                },
                                text = {
                                    Text(
                                        stringResource(R.string.searchable_ocr),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                onClick = { addOcr = !addOcr },
                            )
                        }
                    }
                    IconButton(onClick = {
                        createDocumentLauncher.launch("captured_${System.currentTimeMillis()}.pdf")
                    }) {
                        IconSave()
                    }
                }
            }
        },
        bottomBar = {
            if (!expanded) {
                BottomAppBar(
                    contentPadding = PaddingValues(8.dp),
                    modifier = Modifier.height(100.dp),
                ) {
                    CaptureThumbnailStrip(
                        images = images,
                        selectedIndex = selectedIndex,
                        thumbnailSizePx = thumbnailSizePx,
                        addPageDesc = addPageDesc,
                        vertical = false,
                        onSelectPage = onSelectPage,
                        onMove = viewModel::moveCapturedImage,
                    )
                }
            }
        },
    ) { padding ->
        @Composable
        fun MainCaptureArea(modifier: Modifier) {
            Box(modifier) {
                val sel = selectedIndex
                if (sel != null && sel in images.indices) {
                    val currentImage = images[sel]
                    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                        SubcroppedImage(image = currentImage)
                    }
                } else if (hasCameraPermission) {
                    CameraPreview(
                        onImageCaptured = { uri ->
                            val newIndex = viewModel.addCapturedImage(uri)
                            onSelectPage(newIndex)
                            onOpenCrop(newIndex)
                        },
                    )
                } else {
                    CaptureContent(
                        onRequestPermission = cameraPermissionRequest,
                        onUploadImage = { galleryLauncher.launch("image/*") },
                    )
                }
            }
        }

        if (expanded) {
            Row(Modifier.padding(padding).fillMaxSize()) {
                MainCaptureArea(Modifier.weight(1f).fillMaxHeight())
                VerticalDivider(Modifier.fillMaxHeight())
                Surface(
                    modifier = Modifier.width(112.dp).fillMaxHeight(),
                    tonalElevation = 1.dp,
                ) {
                    CaptureThumbnailStrip(
                        images = images,
                        selectedIndex = selectedIndex,
                        thumbnailSizePx = thumbnailSizePx,
                        addPageDesc = addPageDesc,
                        vertical = true,
                        onSelectPage = onSelectPage,
                        onMove = viewModel::moveCapturedImage,
                    )
                }
            }
        } else {
            MainCaptureArea(Modifier.padding(padding).fillMaxSize())
        }
    }
}
