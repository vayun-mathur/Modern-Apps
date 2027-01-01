package com.vayunmathur.library.ink

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation

private const val SELECTION_STROKE_WIDTH = 3f
private const val SELECTION_FILL_ALPHA = 40
private const val SELECTION_PADDING = 4f
private const val SELECTION_TEXT_EXTRA = 8f
private const val BITMAP_CACHE_MIN_STROKES = 24
private const val MAX_CACHE_DIMENSION = 4096

internal class InkState {
    var currentBrush: InkBrush? = null
    var enabled: Boolean = true
    var eraserMode: Boolean = false
    var onStrokeErased: ((InkStroke) -> Unit)? = null
    var onStrokeFinished: ((InkStroke) -> Unit)? = null
}

internal class FinishedStrokesView(
    context: Context,
) : View(context) {
    var strokes: List<InkStroke> = emptyList()
    var textElements: List<CanvasTextElement> = emptyList()
    var selectedStrokeIndex: Int? = null
    var selectedTextIndex: Int? = null

    private val renderer = InkCanvasRenderer()
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val selectionPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = SELECTION_STROKE_WIDTH
        }
    private val selectionFillPaint =
        Paint().apply {
            style = Paint.Style.FILL
        }
    private val scratchRect = RectF()

    private var cachedBitmap: Bitmap? = null
    private var cachedCanvas: Canvas? = null
    private var cachedStrokes: List<InkStroke> = emptyList()

    fun setSelectionColor(color: Int) {
        selectionPaint.color = color
        selectionFillPaint.color =
            android.graphics.Color.argb(
                SELECTION_FILL_ALPHA,
                android.graphics.Color.red(color),
                android.graphics.Color.green(color),
                android.graphics.Color.blue(color),
            )
    }

    override fun onSizeChanged(
        w: Int,
        h: Int,
        oldw: Int,
        oldh: Int,
    ) {
        super.onSizeChanged(w, h, oldw, oldh)
        releaseCache()
    }

    override fun onDetachedFromWindow() {
        releaseCache()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        drawFinishedStrokes(canvas)
        drawSelectedStrokeBox(canvas)
        drawTextElements(canvas)
    }

    private fun drawFinishedStrokes(canvas: Canvas) {
        if (strokes.isEmpty()) {
            releaseCache()
            return
        }
        val canCache =
            strokes.size >= BITMAP_CACHE_MIN_STROKES &&
                width in 1..MAX_CACHE_DIMENSION &&
                height in 1..MAX_CACHE_DIMENSION
        if (!canCache) {
            releaseCache()
            renderer.draw(canvas, strokes)
            return
        }
        val bitmap = ensureCacheBitmap(width, height)
        val cacheCanvas = cachedCanvas
        if (bitmap == null || cacheCanvas == null) {
            renderer.draw(canvas, strokes)
            return
        }
        syncCacheBitmap(cacheCanvas)
        canvas.drawBitmap(bitmap, 0f, 0f, null)
    }

    private fun syncCacheBitmap(cacheCanvas: Canvas) {
        if (strokes == cachedStrokes) return
        if (isAppendOnly(cachedStrokes, strokes)) {
            for (i in cachedStrokes.size until strokes.size) {
                renderer.draw(cacheCanvas, strokes[i])
            }
            cachedStrokes = strokes
            return
        }
        cacheCanvas.drawColor(android.graphics.Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        renderer.draw(cacheCanvas, strokes)
        cachedStrokes = strokes
    }

    private fun isAppendOnly(
        previous: List<InkStroke>,
        current: List<InkStroke>,
    ): Boolean {
        if (previous.isEmpty() || current.size <= previous.size) return false
        for (i in previous.indices) {
            if (previous[i] !== current[i] && previous[i] != current[i]) return false
        }
        return true
    }

    private fun ensureCacheBitmap(
        w: Int,
        h: Int,
    ): Bitmap? {
        val existing = cachedBitmap
        if (existing != null && !existing.isRecycled) {
            if (existing.width == w && existing.height == h) return existing
        }
        releaseCache()
        return runCatching {
            createBitmap(w, h).also { bmp ->
                cachedBitmap = bmp
                cachedCanvas = Canvas(bmp)
                cachedStrokes = emptyList()
            }
        }.getOrNull()
    }

    private fun releaseCache() {
        cachedBitmap?.let { if (!it.isRecycled) it.recycle() }
        cachedBitmap = null
        cachedCanvas = null
        cachedStrokes = emptyList()
    }

    private fun drawSelectedStrokeBox(canvas: Canvas) {
        val index = selectedStrokeIndex ?: return
        val stroke = strokes.getOrNull(index) ?: return
        stroke.computeBoundingBox()?.let { box ->
            scratchRect.set(
                box.xMin - SELECTION_PADDING,
                box.yMin - SELECTION_PADDING,
                box.xMax + SELECTION_PADDING,
                box.yMax + SELECTION_PADDING,
            )
            canvas.drawRect(scratchRect, selectionFillPaint)
            canvas.drawRect(scratchRect, selectionPaint)
        }
    }

    private fun drawTextElements(canvas: Canvas) {
        textElements.forEachIndexed { index, elem ->
            canvas.withTranslation(elem.x, elem.y) {
                rotate(elem.rotation)
                textPaint.color = elem.color
                textPaint.textSize = elem.fontSize * resources.displayMetrics.density
                textPaint.typeface = Typeface.create(elem.fontFamily, typefaceStyle(elem))
                textPaint.textAlign = textAlign(elem.align)
                drawText(elem.text, 0f, textPaint.textSize, textPaint)

                if (selectedTextIndex == index) {
                    val textWidth = textPaint.measureText(elem.text)
                    val textHeight = textPaint.textSize
                    scratchRect.set(
                        -SELECTION_PADDING,
                        -SELECTION_PADDING,
                        textWidth + SELECTION_PADDING,
                        textHeight + SELECTION_TEXT_EXTRA,
                    )
                    drawRect(scratchRect, selectionFillPaint)
                    drawRect(scratchRect, selectionPaint)
                }
            }
        }
    }

    private fun typefaceStyle(elem: CanvasTextElement): Int =
        when {
            elem.bold && elem.italic -> Typeface.BOLD_ITALIC
            elem.bold -> Typeface.BOLD
            elem.italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }

    private fun textAlign(align: Int): Paint.Align =
        when (align) {
            1 -> Paint.Align.CENTER
            2 -> Paint.Align.RIGHT
            else -> Paint.Align.LEFT
        }
}

internal class InProgressStrokeView(
    context: Context,
    private val finishedStrokesView: FinishedStrokesView,
    private val state: InkState,
) : View(context) {
    private val renderer = InkCanvasRenderer()
    private val activeInputs = ArrayList<InkStrokeInput>(INITIAL_INPUT_CAPACITY)
    private val erasedThisGesture = HashSet<InkStroke>()
    private var activeBrush: InkBrush? = null
    private var activePointerId: Int = MotionEvent.INVALID_POINTER_ID
    private var strokeStartTime: Long = 0L

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val brush = activeBrush ?: return
        if (activeInputs.isNotEmpty()) {
            renderer.drawLiveStroke(canvas, brush, activeInputs)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!state.enabled) {
            cancelActiveStroke()
            return false
        }
        if (state.eraserMode) {
            cancelActiveStroke()
            return handleEraser(event)
        }
        return handleStroke(event)
    }

    private fun handleEraser(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                erasedThisGesture.clear()
                eraseAt(event.x, event.y)
            }
            MotionEvent.ACTION_MOVE -> {
                for (h in 0 until event.historySize) {
                    eraseAt(event.getHistoricalX(h), event.getHistoricalY(h))
                }
                eraseAt(event.x, event.y)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> erasedThisGesture.clear()
        }
        return true
    }

    private fun eraseAt(
        touchX: Float,
        touchY: Float,
    ) {
        val strokes = finishedStrokesView.strokes
        val index = findHitStrokeIndex(strokes, touchX, touchY) ?: return
        val stroke = strokes[index]
        if (erasedThisGesture.add(stroke)) {
            state.onStrokeErased?.invoke(stroke)
        }
    }

    private fun handleStroke(event: MotionEvent): Boolean {
        val brush = state.currentBrush ?: return false
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> startStroke(event, brush)
            MotionEvent.ACTION_MOVE -> extendStroke(event)
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_POINTER_UP,
            -> finishStrokeIfActive(event, event.getPointerId(event.actionIndex))
            MotionEvent.ACTION_CANCEL -> cancelActiveStroke()
            else -> false
        }
    }

    private fun startStroke(
        event: MotionEvent,
        brush: InkBrush,
    ): Boolean {
        requestUnbufferedDispatch(event)
        val pointerIndex = event.actionIndex
        activePointerId = event.getPointerId(pointerIndex)
        activeBrush = brush
        strokeStartTime = event.eventTime
        activeInputs.clear()
        appendSample(event, pointerIndex)
        invalidate()
        return true
    }

    private fun extendStroke(event: MotionEvent): Boolean {
        if (activePointerId == MotionEvent.INVALID_POINTER_ID) return false
        val pointerIndex = event.findPointerIndex(activePointerId)
        if (pointerIndex < 0) return false
        for (h in 0 until event.historySize) {
            appendHistoricalSample(event, pointerIndex, h)
        }
        appendSample(event, pointerIndex)
        invalidate()
        return true
    }

    private fun finishStrokeIfActive(
        event: MotionEvent,
        pointerId: Int,
    ): Boolean {
        if (pointerId != activePointerId) return false
        val pointerIndex = event.findPointerIndex(pointerId)
        if (pointerIndex >= 0) {
            appendSample(event, pointerIndex)
        }
        val brush = activeBrush
        val finished =
            if (brush != null && activeInputs.isNotEmpty()) {
                InkStroke(brush, activeInputs.toList())
            } else {
                null
            }
        clearActive()
        invalidate()
        if (finished != null) {
            state.onStrokeFinished?.invoke(finished)
        }
        return true
    }

    private fun cancelActiveStroke(): Boolean {
        if (activePointerId == MotionEvent.INVALID_POINTER_ID) return false
        clearActive()
        invalidate()
        return true
    }

    private fun clearActive() {
        activePointerId = MotionEvent.INVALID_POINTER_ID
        activeBrush = null
        activeInputs.clear()
    }

    private fun appendSample(
        event: MotionEvent,
        pointerIndex: Int,
    ) {
        val x = event.getX(pointerIndex)
        val y = event.getY(pointerIndex)
        if (!x.isFinite() || !y.isFinite()) return
        activeInputs.add(
            InkStrokeInput(
                x = x,
                y = y,
                elapsedTimeMillis = (event.eventTime - strokeStartTime).coerceAtLeast(0L),
                pressure = event.getPressure(pointerIndex),
                tiltRadians = event.getAxisValue(MotionEvent.AXIS_TILT, pointerIndex),
                orientationRadians = event.getOrientation(pointerIndex),
            ),
        )
    }

    private fun appendHistoricalSample(
        event: MotionEvent,
        pointerIndex: Int,
        historyPos: Int,
    ) {
        val x = event.getHistoricalX(pointerIndex, historyPos)
        val y = event.getHistoricalY(pointerIndex, historyPos)
        if (!x.isFinite() || !y.isFinite()) return
        activeInputs.add(
            InkStrokeInput(
                x = x,
                y = y,
                elapsedTimeMillis =
                    (event.getHistoricalEventTime(historyPos) - strokeStartTime)
                        .coerceAtLeast(0L),
                pressure = event.getHistoricalPressure(pointerIndex, historyPos),
                tiltRadians = event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, pointerIndex, historyPos),
                orientationRadians = event.getHistoricalOrientation(pointerIndex, historyPos),
            ),
        )
    }

    private companion object {
        const val INITIAL_INPUT_CAPACITY = 64
    }
}
