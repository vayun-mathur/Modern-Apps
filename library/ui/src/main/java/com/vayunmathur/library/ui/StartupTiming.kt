package com.vayunmathur.library.ui

import android.app.Activity
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import com.vayunmathur.library.log.Log

/**
 * Permanent, lightweight cold-start timing for every app on the [MaActivity]
 * shell: marks from activity create through the first drawn frame, logged
 * once per launch through the repo log facade (no analytics backend).
 *
 * The pure mark/duration core is [StartupMarks] with an injected clock so
 * ordering and elapsed math are unit-testable on the host; [StartupTiming]
 * is the process-wide instance fed by `MaActivity`/`MaFragmentActivity`.
 */
class StartupMarks(private val clock: () -> Long) {
    private val marks = LinkedHashMap<String, Long>()

    /** Records [name] at the current clock value; first write wins. */
    fun mark(name: String) {
        if (name !in marks) marks[name] = clock()
    }

    /** Elapsed ms between two marks, or null when either is absent. */
    fun elapsed(from: String, to: String): Long? {
        val start = marks[from] ?: return null
        val end = marks[to] ?: return null
        return end - start
    }

    /** Ordered snapshot of mark name to elapsed-ms since the first mark. */
    fun snapshot(): Map<String, Long> {
        val origin = marks.values.firstOrNull() ?: return emptyMap()
        return marks.mapValues { it.value - origin }
    }

    /** Standard cold-start mark names recorded by the shared activity shells. */
    companion object {
        const val ACTIVITY_CREATE = "activityCreate"
        const val BEFORE_CONTENT = "beforeContent"
        const val CONTENT_SET = "contentSet"
        const val FIRST_FRAME = "firstFrame"
        const val FULLY_DRAWN = "fullyDrawn"
    }
}

/** Process-wide startup marks, fed by the shared activity shells. */
object StartupTiming {
    private const val TAG = "StartupTiming"

    private val marks = StartupMarks { SystemClock.uptimeMillis() }

    fun mark(name: String) = marks.mark(name)

    /** Mark-to-first-frame elapsed ms for tests and callers; null pre-frame. */
    fun firstFrameElapsed(from: String = StartupMarks.ACTIVITY_CREATE): Long? =
        marks.elapsed(from, StartupMarks.FIRST_FRAME)

    internal fun onFirstFrame(activity: Activity) {
        marks.mark(StartupMarks.FIRST_FRAME)
        val total = marks.elapsed(StartupMarks.ACTIVITY_CREATE, StartupMarks.FIRST_FRAME)
        Log.status(TAG, "${activity.javaClass.simpleName} first frame in ${total}ms marks=${marks.snapshot()}")
    }

    /**
     * Time-to-fully-drawn: call only when primary content is on screen and
     * the app is interactive. This is the sole caller of
     * [Activity.reportFullyDrawn] in the repo; the first-frame path
     * deliberately does not call it, so TTFD never equals TTID by default.
     * One-shot: later calls are ignored.
     */
    fun onFullyDrawn(activity: Activity) {
        if (marks.snapshot().containsKey(StartupMarks.FULLY_DRAWN)) return
        marks.mark(StartupMarks.FULLY_DRAWN)
        val total = marks.elapsed(StartupMarks.ACTIVITY_CREATE, StartupMarks.FULLY_DRAWN)
        Log.status(TAG, "${activity.javaClass.simpleName} fully drawn in ${total}ms marks=${marks.snapshot()}")
        runCatching { activity.reportFullyDrawn() }
    }

    /** Fully-drawn elapsed ms for tests and callers; null until signalled. */
    fun fullyDrawnElapsed(from: String = StartupMarks.ACTIVITY_CREATE): Long? =
        marks.elapsed(from, StartupMarks.FULLY_DRAWN)
}

/**
 * One-shot gate for the fully-drawn signal: the first [signal] wins, later
 * signals (recompositions, list re-emissions) are no-ops. Pure and
 * clock-free so the one-shot contract is unit-testable on the host; the
 * Android side effect lives in [StartupTiming.onFullyDrawn].
 */
class FullyDrawnGate {
    private var fired = false

    /** Returns true exactly once, on the first call. */
    fun signal(): Boolean {
        if (fired) return false
        fired = true
        return true
    }

    val hasFired: Boolean get() = fired
}

/**
 * One-shot first-frame gate: queues blocks until the host view draws its
 * first frame, then runs them (posted, so the frame itself is never
 * delayed). Work that is not needed for the first frame — companion sync
 * starts, catalog warm-ups — belongs behind this gate, not in
 * `onCreateBeforeContent` on the main thread.
 */
class FirstFrameGate {
    private val pending = mutableListOf<() -> Unit>()
    private var fired = false

    /** Runs [block] after the first frame, or posts it now if already fired. */
    fun defer(view: View, block: () -> Unit) {
        if (fired) {
            view.post(block)
        } else {
            pending += block
        }
    }

    /** Attaches the one-shot draw listener that releases queued blocks. */
    fun attach(activity: Activity, view: View) {
        view.viewTreeObserver.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
            override fun onDraw() {
                if (fired) return
                fired = true
                // removeOnDrawListener is illegal inside onDraw; detach next frame.
                view.post {
                    val vto = view.viewTreeObserver
                    if (vto.isAlive) vto.removeOnDrawListener(this)
                }
                StartupTiming.onFirstFrame(activity)
                // No reportFullyDrawn here: first frame is TTID, not TTFD.
                // Apps signal fully-drawn via FullyDrawnWhen/SignalFullyDrawn
                // once primary content is interactive.
                val blocks = pending.toList()
                pending.clear()
                view.post { blocks.forEach { it() } }
            }
        })
    }
}
