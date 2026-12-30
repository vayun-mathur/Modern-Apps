package com.vayunmathur.camera.platform.camera2

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

/**
 * Camera2 migration Phase 0: single-threaded background executor for Camera2
 * callbacks, plus a main-thread poster.
 *
 * Ownership: whoever constructs this owns it and must call [shutdown] exactly
 * when the owning session/screen is destroyed. The executor is single-use —
 * after [shutdown] it never restarts; construct a new one for a new session.
 * Work submitted after shutdown is rejected, never silently queued.
 */
class Camera2Executor(
    threadName: String = DEFAULT_THREAD_NAME,
) : Executor,
    AutoCloseable {
    private val thread = HandlerThread(threadName).apply { start() }

    /**
     * Captured once at construction while [thread] is live so reading [looper]
     * never returns null after [shutdown] terminates the underlying
     * `HandlerThread`. Callers that must not construct new handlers after
     * shutdown should check [looperOrNull] / [handlerOrNull] instead.
     */
    val looper: Looper = checkNotNull(thread.looper) { "Camera2Executor thread $threadName has no looper" }
    private val handler = Handler(looper)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var isShutdown: Boolean = false
        private set

    /** Returns [looper] while the executor is alive, or null after [shutdown]. */
    fun looperOrNull(): Looper? = if (isShutdown) null else looper

    /** Returns this executor's [Handler] while alive, or null after [shutdown]. */
    fun handlerOrNull(): Handler? = if (isShutdown) null else handler

    /**
     * Runs [block] while alive, silently dropping [RejectedExecutionException]
     * if [shutdown] raced concurrently.
     */
    inline fun runIfAlive(block: () -> Unit) {
        if (isShutdown) return
        try {
            block()
        } catch (_: RejectedExecutionException) {
            // Executor shut down concurrently.
        }
    }

    fun isOnCameraThread(): Boolean = Looper.myLooper() == looper

    override fun execute(command: Runnable) {
        if (isShutdown || !handler.post(command)) {
            throw RejectedExecutionException("Camera2Executor is shut down")
        }
    }

    /** Posts to the main thread; returns false (and drops the task) after shutdown. */
    fun postMain(task: Runnable): Boolean = !isShutdown && mainHandler.post(task)

    /**
     * Posts [command] after [delayMs] on the camera thread; returns a cancel
     * handle, or null when already shut down.
     */
    fun postDelayed(
        delayMs: Long,
        command: Runnable,
    ): (() -> Unit)? {
        if (isShutdown || !handler.postDelayed(command, delayMs)) return null
        return { handler.removeCallbacks(command) }
    }

    /**
     * Deterministic shutdown: stops accepting work, quits safely (already-queued
     * tasks run to completion), then joins the thread for up to [timeoutMs].
     * Idempotent. Returns true when the thread actually terminated.
     */
    fun shutdown(timeoutMs: Long = DEFAULT_SHUTDOWN_TIMEOUT_MS): Boolean {
        if (isShutdown) return !thread.isAlive
        isShutdown = true
        thread.quitSafely()
        if (timeoutMs > 0 && Thread.currentThread() !== thread) {
            runCatching { thread.join(timeoutMs) }
        }
        return !thread.isAlive
    }

    override fun close() {
        shutdown()
    }

    /** Default executor thread name and shutdown join bound. */
    companion object {
        const val DEFAULT_THREAD_NAME = "Camera2Executor"
        const val DEFAULT_SHUTDOWN_TIMEOUT_MS = 2_000L
    }
}
