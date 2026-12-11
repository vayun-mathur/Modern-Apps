package com.vayunmathur.auto.platform

import android.os.Handler
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View

/**
 * Head-unit input injection for one [CarDisplay].
 *
 * Split from the display for the 25-function cap: the display keeps creation,
 * feeds and teardown while this owns the whole touch/key/scroll path. Reads
 * the live decor view through [decorView] (null before the presentation is
 * up) and the card bounds through [cardBounds]; taps funnel through
 * [onCardTap]. All entry points are safe from any thread and hop to
 * [mainHandler] because views may only be touched there.
 */
internal class CarDisplayInput(
    private val mainHandler: Handler,
    private val decorView: () -> View?,
    private val cardBounds: () -> CarDisplay.TapBounds?,
    private val onCardTap: () -> Unit,
) {
    /**
     * Injects one head-unit touch frame into the car UI. Safe from any thread.
     *
     * [pointers] are display pixels (what ch8 scales to): (x, y, pointer id).
     * Bounded to [MAX_POINTERS], deduplicated by pointer id, and filtered to
     * finite coordinates so malformed head-unit frames cannot crash
     * [MotionEvent.obtain].
     */
    fun injectTouch(
        action: Int,
        pointers: List<Triple<Float, Float, Int>>,
        actionIndex: Int,
    ): Boolean {
        val sanitized = sanitizePointers(pointers)
        if (sanitized.isEmpty() || decorView() == null) return false
        mainHandler.post { dispatchTouch(action, sanitized, actionIndex) }
        return true
    }

    /**
     * Injects one head-unit key press or release. Safe from any thread; the
     * dispatch hops to main like [injectTouch]. Returns false with no UI up.
     */
    fun injectKey(
        keycode: Int,
        down: Boolean,
    ): Boolean {
        val view = decorView() ?: return false
        mainHandler.post {
            val event =
                KeyEvent(
                    if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,
                    keycode,
                )
            view.dispatchKeyEvent(event)
        }
        return true
    }

    /**
     * Injects one head-unit scroll tick. Safe from any thread; the dispatch
     * hops to main like [injectTouch]. Returns false with no UI up.
     */
    fun injectScroll(delta: Int): Boolean {
        val view = decorView() ?: return false
        mainHandler.post {
            val now = SystemClock.uptimeMillis()
            val coords =
                MotionEvent.PointerCoords().apply {
                    x = view.width / 2f
                    y = view.height / 2f
                    setAxisValue(MotionEvent.AXIS_VSCROLL, delta.toFloat())
                }
            val event =
                MotionEvent.obtain(
                    now,
                    now,
                    MotionEvent.ACTION_SCROLL,
                    SINGLE_POINTER,
                    arrayOf(MotionEvent.PointerProperties().apply { id = 0 }),
                    arrayOf(coords),
                    0,
                    0,
                    1f,
                    1f,
                    0,
                    0,
                    InputDevice.SOURCE_MOUSE,
                    0,
                )
            // ACTION_SCROLL is a generic motion event (not a touch event):
            // Android/Compose views handle it in dispatchGenericMotionEvent.
            try {
                view.dispatchGenericMotionEvent(event)
            } finally {
                event.recycle()
            }
        }
        return true
    }

    /**
     * Routes a head-unit tap at the now-playing card.
     *
     * [x] and [y] are display pixels (what ch8 scales to), compared against the
     * card's on-screen bounds on the virtual display. Returns whether the tap
     * hit the card; a hit posts the toggle to the main thread because views may
     * only be touched there.
     */
    fun handleCarTap(
        x: Float,
        y: Float,
    ): Boolean {
        val bounds = cardBounds() ?: return false
        if (!bounds.contains(x, y)) return false
        mainHandler.post { onCardTap() }
        return true
    }

    /**
     * `downTime` of the gesture in progress, for the synthesized touch stream.
     * Main thread only: written and read inside the posted [dispatchTouch].
     */
    private var gestureDownTime: Long = 0

    /** True while the current gesture's ACTION_DOWN was consumed by a card tap. Main thread only. */
    private var cardTapConsumed = false

    /** Main thread only: builds one multi-pointer event and dispatches it. */
    private fun dispatchTouch(
        action: Int,
        pointers: List<Triple<Float, Float, Int>>,
        actionIndex: Int,
    ) {
        if (pointers.isEmpty()) return
        val view = decorView() ?: return
        if (tryConsumeCardTap(action, pointers)) return
        val event = buildTouchEvent(action, pointers, actionIndex)
        try {
            view.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
        if (isGestureEnd(action)) {
            gestureDownTime = 0
        }
    }

    private fun tryConsumeCardTap(
        action: Int,
        pointers: List<Triple<Float, Float, Int>>,
    ): Boolean {
        if (action == MotionEvent.ACTION_DOWN) {
            cardTapConsumed = false
            if (pointers.size == SINGLE_POINTER) {
                val (x, y, _) = pointers[0]
                if (handleCarTap(x, y)) {
                    cardTapConsumed = true
                    return true
                }
            }
            return false
        }
        if (!cardTapConsumed) return false
        if (isGestureEnd(action)) {
            cardTapConsumed = false
        }
        return true
    }

    private fun buildTouchEvent(
        action: Int,
        pointers: List<Triple<Float, Float, Int>>,
        actionIndex: Int,
    ): MotionEvent {
        val now = SystemClock.uptimeMillis()
        val downTime =
            if (action == MotionEvent.ACTION_DOWN || gestureDownTime == 0L) {
                gestureDownTime = now
                now
            } else {
                gestureDownTime
            }
        val fullAction =
            when (action) {
                MotionEvent.ACTION_POINTER_DOWN,
                MotionEvent.ACTION_POINTER_UP,
                ->
                    action or
                        (actionIndex.coerceIn(0, pointers.size - 1) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                else -> action
            }
        val props =
            pointers
                .map { (_, _, id) ->
                    MotionEvent.PointerProperties().apply { this.id = id }
                }.toTypedArray()
        val coords =
            pointers
                .map { (x, y, _) ->
                    MotionEvent.PointerCoords().apply {
                        this.x = x
                        this.y = y
                        pressure = 1f
                    }
                }.toTypedArray()
        return MotionEvent.obtain(
            downTime,
            now,
            fullAction,
            pointers.size,
            props,
            coords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )
    }

    private fun sanitizePointers(pointers: List<Triple<Float, Float, Int>>): List<Triple<Float, Float, Int>> =
        pointers
            .asSequence()
            .filter { (x, y, id) -> x.isFinite() && y.isFinite() && id >= 0 }
            .distinctBy { (_, _, id) -> id }
            .take(MAX_POINTERS)
            .toList()

    private fun isGestureEnd(action: Int): Boolean =
        action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL

    private companion object {
        /** Pointer count of a single-finger gesture (tap, scroll tick). */
        const val SINGLE_POINTER = 1

        /** Upper bound matching Android's MotionEvent pointer limit. */
        const val MAX_POINTERS = 16
    }
}
