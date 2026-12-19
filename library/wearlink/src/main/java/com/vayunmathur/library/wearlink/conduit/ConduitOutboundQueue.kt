package com.vayunmathur.library.wearlink.conduit

import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.StreamHeader
import com.vayunmathur.library.wearlink.camera.WearCameraProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.File

/**
 * Serialized outbound queue from [ConduitHost] onto [WearLinkNode].
 * Preserves arrival order across control messages, data items, and streams while
 * coalescing rapid camera preview frames and prioritizing the single latest preview
 * frame ahead of bulk [Op.Data] / [Op.StreamFile] traffic so background sync bursts
 * never cause head-of-line latency spikes on the live viewfinder. Pure Kotlin
 * (unit-tested directly).
 */
internal class ConduitOutboundQueue(
    private val sendMessage: suspend (path: String, body: ByteArray, requireAck: Boolean) -> Boolean,
    private val putData: suspend (path: String, body: ByteArray) -> Boolean,
    private val sendStreamFile: suspend (path: String, header: StreamHeader, file: File) -> Boolean,
) {
    private sealed interface Op {
        data class Message(
            val path: String,
            val body: ByteArray,
            val requireAck: Boolean,
        ) : Op

        data class Data(
            val path: String,
            val body: ByteArray,
        ) : Op

        data class StreamFile(
            val path: String,
            val header: StreamHeader,
            val file: File,
        ) : Op
    }

    private val lock = Any()
    private val queue = ArrayDeque<Op>()
    private var signal = Channel<Unit>(Channel.CONFLATED)
    private var active = false
    private var workerJob: Job? = null

    fun start(scope: CoroutineScope) {
        synchronized(lock) {
            if (active && workerJob?.isActive == true) return
            active = true
            val ch = Channel<Unit>(Channel.CONFLATED)
            signal = ch
            workerJob = scope.launch { drainLoop(ch) }
            if (queue.isNotEmpty()) ch.trySend(Unit)
        }
    }

    fun stop() {
        val pending: List<Op>
        synchronized(lock) {
            active = false
            workerJob?.cancel()
            workerJob = null
            signal.close()
            pending = queue.toList()
            queue.clear()
        }
        for (op in pending) {
            if (op is Op.StreamFile) runCatching { op.file.delete() }
        }
    }

    fun enqueueMessage(
        path: String,
        body: ByteArray,
        requireAck: Boolean,
    ): Boolean = enqueue(Op.Message(path, body, requireAck))

    fun enqueueData(
        path: String,
        body: ByteArray,
    ): Boolean = enqueue(Op.Data(path, body))

    fun enqueueStreamFile(
        path: String,
        header: StreamHeader,
        file: File,
    ): Boolean = enqueue(Op.StreamFile(path, header, file))

    private fun enqueue(op: Op): Boolean {
        val ch: Channel<Unit>
        synchronized(lock) {
            if (!active) {
                if (op is Op.StreamFile) runCatching { op.file.delete() }
                return false
            }
            if (op is Op.Message && op.path == WearCameraProtocol.PREVIEW_FRAME_PATH) {
                queue.removeAll { it is Op.Message && it.path == WearCameraProtocol.PREVIEW_FRAME_PATH }
                // Insert ahead of bulk Data / StreamFile items (behind any control
                // Op.Message already queued ahead of them) so sync bursts do not
                // head-of-line block the live watch viewfinder.
                val bulkIndex = queue.indexOfFirst { it is Op.Data || it is Op.StreamFile }
                if (bulkIndex >= 0) {
                    queue.add(bulkIndex, op)
                } else {
                    queue.addLast(op)
                }
            } else {
                queue.addLast(op)
            }
            ch = signal
        }
        ch.trySend(Unit)
        return true
    }

    private suspend fun drainLoop(ch: Channel<Unit>) {
        for (tick in ch) {
            while (true) {
                val op = synchronized(lock) { queue.removeFirstOrNull() } ?: break
                when (op) {
                    is Op.Message ->
                        try {
                            sendMessage(op.path, op.body, op.requireAck)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (expected: Exception) {
                            runCatching {
                                Log.debug("ConduitOutboundQueue", "sendMessage failed for ${op.path}", expected)
                            }
                        }
                    is Op.Data ->
                        try {
                            putData(op.path, op.body)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (expected: Exception) {
                            runCatching {
                                Log.debug("ConduitOutboundQueue", "putData failed for ${op.path}", expected)
                            }
                        }
                    is Op.StreamFile -> {
                        try {
                            sendStreamFile(op.path, op.header, op.file)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (expected: Exception) {
                            runCatching {
                                Log.debug("ConduitOutboundQueue", "sendStreamFile failed for ${op.path}", expected)
                            }
                        } finally {
                            runCatching { op.file.delete() }
                        }
                    }
                }
            }
        }
    }
}
