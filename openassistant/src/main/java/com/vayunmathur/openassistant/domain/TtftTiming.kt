package com.vayunmathur.openassistant.domain

/**
 * Wall-clock marks along one chat turn's path to its first visible token.
 *
 * TTFT here is send -> first streamed token rendered, which decomposes into
 * queue/engine wait (send -> engine ready), host setup (history fit, vision
 * encodes), prompt prefill plus the first decode step (prefill start ->
 * first token), and the stream/DB/UI hop after it. The marks are cheap
 * (one clock read each) and are logged once per turn at status level so a
 * device log answers "where did the first token wait" without a profiler.
 *
 * [nowMillis] is injected so tests pin the arithmetic with a fake clock;
 * production passes the wall clock. Marks that never fire stay unset and
 * render as `-` rather than a misleading zero.
 */
class TtftTiming(private val nowMillis: () -> Long) {
    private var sendMillis: Long? = null
    private var engineReadyMillis: Long? = null
    private var prefillStartMillis: Long? = null
    private var firstTokenMillis: Long? = null

    /** The user (or host) dispatched this turn. */
    fun markSend(atMillis: Long? = null) {
        if (sendMillis == null) sendMillis = atMillis ?: nowMillis()
    }

    /** The engine was loaded and the turn's setup could start. */
    fun markEngineReady() {
        if (engineReadyMillis == null) engineReadyMillis = nowMillis()
    }

    /** The first model round is about to prefill its prompt. */
    fun markPrefillStart() {
        if (prefillStartMillis == null) prefillStartMillis = nowMillis()
    }

    /** The model produced its first token. Only the first call counts. */
    fun markFirstToken() {
        if (firstTokenMillis == null) firstTokenMillis = nowMillis()
    }

    /** Send -> engine ready (queue wait + model load), or null if unmarked. */
    fun queueWaitMillis(): Long? = delta(sendMillis, engineReadyMillis)

    /** Engine ready -> first token (setup + prefill + first decode), or null. */
    fun setupAndPrefillMillis(): Long? = delta(engineReadyMillis, firstTokenMillis)

    /** Prefill start -> first token (prefill + first decode step), or null. */
    fun prefillMillis(): Long? = delta(prefillStartMillis, firstTokenMillis)

    /** Send -> first token, the TTFT this turn's user felt, or null. */
    fun ttftMillis(): Long? = delta(sendMillis, firstTokenMillis)

    /** One-line status form: `ttft queue=12ms prefill=340ms total=352ms`. */
    fun summary(): String =
        "ttft queue=${queueWaitMillis().render()} setup+prefill=${setupAndPrefillMillis().render()} " +
            "prefill=${prefillMillis().render()} total=${ttftMillis().render()}"

    private fun delta(from: Long?, to: Long?): Long? =
        if (from == null || to == null) null else (to - from).coerceAtLeast(0L)

    private fun Long?.render(): String = this?.let { "${it}ms" } ?: "-"
}
