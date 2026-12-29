package com.vayunmathur.pdf.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.TransformableState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ocr.OcrEngine
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.Text
import com.vayunmathur.pdf.R
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Zoomable page viewer shared by the compact body and the Expanded viewer slot.
 *
 * One vertical truth: [scroll] holds the single document offset driven by
 * finger drags, pinch pans, the scrubber and jumps. Only the bounded window
 * of pages around the viewport ([SafePdfScrollState.composedRange]) is
 * composed, and the layout pass places that window directly at its
 * document-space offset without leading/trailing spacer boxes (whose pixel
 * height exceeds Compose's 262,142 px Constraints limit on 300+ page
 * documents), so opening a document costs the same at 9 pages as at 900.
 * Pages inside the window decode natively; until a decode lands the page item
 * draws its own placeholder at the page's true aspect ratio.
 */
@Composable
internal fun SafePdfPageViewer(
    modifier: Modifier = Modifier,
    bundle: SafePdfDocumentBundle,
    state: SafePdfViewerState,
    zoom: SafePdfZoomState,
    transform: TransformableState,
    scroll: SafePdfScrollState,
    launchers: SafePdfLauncherSet,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val document = bundle.document
    val ocr: OcrEngine? = bundle.ocrEngine

    // Double-tap to zoom in/out with animation centered on the tap.
    val latestZoom by rememberUpdatedState(zoom.zoom)
    val latestPan by rememberUpdatedState(zoom.pan)
    val latestViewport by rememberUpdatedState(zoom.viewportSize)
    val latestEditMode by rememberUpdatedState(state.editMode)
    val latestTool by rememberUpdatedState(state.tool)

    scroll.pageCount = state.pageCount
    scroll.lastZoom = zoom.zoom
    val doc = bundle.document
    scroll.ratioAt = { doc?.knownAspectRatio(it) }
    // Page-granular: recompose the list only when the composed window changes.
    val window by remember { derivedStateOf { scroll.composedRange(zoom.zoom) } }

    val scrollableState = rememberScrollableState { delta -> scroll.scrollByScreen(delta, zoom.zoom) }
    val horizontalScrollableState = rememberScrollableState { delta -> zoom.panByX(delta) }
    LaunchedEffect(scrollableState, scroll) {
        try {
            snapshotFlow { scrollableState.isScrollInProgress }.collect { scroll.isScrolling = it }
        } finally {
            scroll.isScrolling = false
        }
    }

    // Plain outer box: the zoom transform below must not scale the page
    // scrubber, so the scrubber lives here as an unzoomed overlay.
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .clipToBounds()
                .onSizeChanged {
                    zoom.viewportSize = it
                    scroll.viewportSize = it
                    scroll.scrollTo(scroll.scrollPx, zoom.zoom)
                }
                // Track finger count in the Initial pass (before scrolling reacts
                // in the Main pass) so multi-touch disables scroll.
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            zoom.multiTouch = e.changes.count { it.pressed } >= 2
                        }
                    }
                }
                // Double-tap to zoom in/out, centered on the tap with animation.
                // Disabled in edit mode (except SELECT) to avoid conflicting with annotation taps.
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { tapOffset ->
                            if (latestEditMode && latestTool != EditTool.SELECT && latestTool != EditTool.CONTENT) {
                                return@detectTapGestures
                            }
                            val vp = latestViewport
                            if (vp == IntSize.Zero) return@detectTapGestures
                            val z0 = latestZoom.coerceAtLeast(0.001f)
                            val targetZoom = if (latestZoom < DOUBLE_TAP_ZOOM_THRESHOLD) DOUBLE_TAP_ZOOM else 1f
                            val zoomDelta = targetZoom / z0
                            val maxX = maxPanX(vp.width, targetZoom)
                            val targetX = if (targetZoom <= 1f) {
                                0f
                            } else {
                                latestPan.x + (tapOffset.x - vp.width / 2f - latestPan.x) * (1f - zoomDelta)
                            }.coerceIn(-maxX, maxX)
                            scope.launch {
                                val startZoom = latestZoom
                                val startX = latestPan.x
                                val startScroll = scroll.scrollPx
                                val tapY = tapOffset.y - scroll.topPaddingPx
                                val docY = startScroll + tapY / startZoom.coerceAtLeast(0.01f)
                                val anim = Animatable(0f)
                                anim.animateTo(1f, animationSpec = tween(durationMillis = 250)) {
                                    val t = value
                                    val z = startZoom + (targetZoom - startZoom) * t
                                    zoom.setZoomPan(z, Offset(startX + (targetX - startX) * t, 0f))
                                    scroll.scrollTo(docY - tapY / z.coerceAtLeast(0.01f), z)
                                }
                                zoom.setZoomPan(targetZoom, Offset(targetX, 0f))
                                scroll.scrollTo(docY - tapY / targetZoom.coerceAtLeast(0.01f), targetZoom)
                            }
                        }
                    )
                }
                // On the viewport box so gesture coordinates are plain viewport pixels.
                // Restrict transformable pan to multi-touch so 1-finger diagonal
                // fast-swipes while zoomed never get stolen away from scrollable's
                // fling physics (issue #321: zoomed fast-scroll sticking as if at end).
                .transformable(
                    state = transform,
                    canPan = { zoom.multiTouch },
                    enabled = !state.editMode || state.tool == EditTool.SELECT || state.tool == EditTool.CONTENT,
                )
                .scrollable(
                    orientation = Orientation.Horizontal,
                    enabled = !zoom.multiTouch && zoom.zoom > 1f,
                    state = horizontalScrollableState,
                )
                .scrollable(
                    orientation = Orientation.Vertical,
                    enabled = !zoom.multiTouch,
                    state = scrollableState,
                )
                // No doc-wide graphicsLayer any more (issue #321): the whole
                // document column used to be painted at fit-width into ONE
                // layer and GPU-upscaled on zoom, so zoomed text melted, and
                // a long document's layer exceeded the GPU max texture size
                // and clipped its tail (zoom "stopping halfway", infinite
                // loading). Each page now lays out at the zoomed size in
                // the Column below and re-paints from its primitives at
                // that scale; the layer each page does keep is page-sized.
        ) {
            when (val loadState = bundle.loadState) {
                LoadState.Loading -> Text(
                    text = stringResource(R.string.loading),
                    modifier = Modifier.align(Alignment.Center),
                )
                is LoadState.Error -> Box(
                    Modifier
                        .fillMaxSize()
                        .semantics { liveRegion = LiveRegionMode.Polite },
                ) {
                    ErrorState(
                        title =
                            stringResource(
                                if (loadState.notPdf) R.string.safe_pdf_not_a_pdf else R.string.safe_pdf_error,
                            ),
                    )
                }
                is LoadState.Loaded -> {
                    val composed = window
                    Column(
                        // Lay only the composed window of pages out at its SCALED
                        // size and place it at its document offset: left centres
                        // the zoomed width and applies horizontal pan; top places
                        // the window at heightBefore(composed.first) minus the
                        // scroll offset (plus centering slack for a short doc) so
                        // multi-hundred-page offsets stay in Float math and never
                        // hit Compose's 262,142 px Constraints height ceiling.
                        // Page heights inside scale with the column width, and
                        // measured heights are reported back unscaled, so
                        // SafePdfScrollState's unzoomed geometry stays the one
                        // source of truth.
                        Modifier.layout { measurable, constraints ->
                            val z = zoom.zoom.coerceAtLeast(0.01f)
                            val scaledW = (constraints.maxWidth * z).roundToInt().coerceAtLeast(0)
                            // Unbounded maxHeight: never clamp the Column to scroll's
                            // pre-decode estimate (e.g. Letter fallback on A4 pages),
                            // which clipped trailing pages and poisoned measuredHeights.
                            val placeable = if (scaledW > 0) {
                                measurable.measure(
                                    constraints.copy(
                                        minWidth = scaledW,
                                        maxWidth = scaledW,
                                        minHeight = 0,
                                        maxHeight = androidx.compose.ui.unit.Constraints.Infinity,
                                    ),
                                )
                            } else {
                                measurable.measure(constraints)
                            }
                            val windowTopUnscaled =
                                if (composed.isEmpty()) 0f else scroll.heightBefore(composed.first)
                            val trailingPx =
                                if (composed.isEmpty()) 0f else scroll.heightAfter(composed.last) * z
                            val contentH = maxOf(
                                windowTopUnscaled * z + placeable.height + trailingPx,
                                scroll.contentHeightPx() * z,
                            )
                            val left = zoom.pan.x - (scaledW - constraints.maxWidth) / 2f
                            val topPad = scroll.topPaddingPx
                            val availableH = (constraints.maxHeight - topPad).coerceAtLeast(0f)
                            val slack =
                                (availableH - contentH).coerceAtLeast(0f) / 2f
                            val top = topPad + (windowTopUnscaled - scroll.scrollPx) * z + slack
                            layout(constraints.maxWidth, constraints.maxHeight) {
                                placeable.place(left.roundToInt(), top.roundToInt())
                            }
                        },
                    ) {
                        if (!composed.isEmpty()) {
                            for (index in composed) {
                                key(index) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .onSizeChanged {
                                                // Pages measure at the zoomed size;
                                                // scroll geometry is unzoomed.
                                                scroll.setMeasuredHeight(
                                                    index,
                                                    (it.height / zoom.zoom.coerceAtLeast(0.01f)).roundToInt(),
                                                )
                                            }
                                    ) {
                                        val pageHighlights = state.matches.filter { it.first == index }.map { it.second }
                                        val current = state.matches.getOrNull(state.matchIndex)
                                        val currentHighlight = if (current?.first == index) current.second else null
                                        SafePdfPageItem(
                                            document = loadState.document,
                                            index = index,
                                            version = (state.pageVersions[index] ?: 0) + state.pageMgrVersion,
                                            ocr = ocr,
                                            editMode = state.editMode,
                                            tool = state.tool,
                                            shape = state.shape,
                                            markup = state.markup,
                                            color = state.drawColor,
                                            strokeWidth = state.strokeWidth,
                                            selected = state.selected?.takeIf { it.first == index }?.second,
                                            highlights = pageHighlights,
                                            currentHighlight = currentHighlight,
                                            scope = state.scope,
                                            onSelect = { annotId -> state.selected = annotId?.let { index to it } },
                                            onEdited = { state.markEdited(index) },
                                            onCreated = { id -> state.registerCreated(index, id) },
                                            onMoved = { id, oldR, newR -> state.registerMoved(index, id, oldR, newR) },
                                            onFormEdited = { state.markEdited(index); state.nonUndoDirty = true },
                                            onPageWidth = { w -> zoom.onPageWidth(w) },
                                            onLinkPage = { p ->
                                                scroll.scrollToPage(
                                                    p.coerceIn(0, (state.pageCount - 1).coerceAtLeast(0)),
                                                    zoom.zoom,
                                                )
                                            },
                                            textSession = state.textSession?.takeIf { it.page == index },
                                            onStartText = { s -> state.startText(document, s) },
                                            onTextChange = { v -> state.textSession = state.textSession?.copy(value = v) },
                                            onCommitText = { state.commitTextAndClear(document) },
                                            onRequestImage = { pt -> state.imageTarget = index to pt; launchers.pickImage() },
                                            onRequestNote = { pt -> state.pendingNote = index to pt },
                                            onRequestCallout = { a, b -> state.pendingCallout = Triple(index, a, b) },
                                            polyDraft = state.polyDraft?.takeIf { it.page == index },
                                            onAddPolyPoint = { pt -> state.addPolyPoint(index, pt) },
                                            selectedContentId =
                                                state.selectedContentObject
                                                    ?.takeIf { it.first == index }
                                                    ?.second,
                                            contentCallbacks =
                                                contentEditCallbacksForPage(
                                                    state,
                                                    loadState.document,
                                                    context,
                                                    launchers,
                                                    index,
                                                ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        // Draggable page-number scrubber on the right edge; auto-hides when idle and reappears while scrolling.
        if (state.pageCount > 1) {
            PdfPageScroller(
                scroll = scroll,
                zoom = zoom,
                pageCount = state.pageCount,
                pageLabels = bundle.pageLabels.ifEmpty { state.pageLabels },
            )
        }
    }
}
