package com.vayunmathur.communicate.data.googlevoice

import android.content.Context
import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.SmsThread
import com.vayunmathur.communicate.data.writeTextAtomically
import com.vayunmathur.library.log.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

private const val TAG = "GoogleVoiceThreadCache"
private const val CACHE_FILE_NAME = "gv-threads-cache.json"
private const val CACHE_VERSION = 1

@Serializable
private data class CachedGvEnvelope(
    val version: Int = CACHE_VERSION,
    val authUser: String = "0",
    val threads: List<CachedGvThread> = emptyList(),
)

@Serializable
private data class CachedGvThread(
    val threadId: Long,
    val address: String,
    val displayName: String? = null,
    val snippet: String = "",
    val timestampMillis: Long = 0L,
    val unreadCount: Int = 0,
    val remoteId: String? = null,
    val isGroup: Boolean = false,
    val participants: List<String> = emptyList(),
    val groupTitle: String? = null,
)

/**
 * Lightweight local JSON cache for Google Voice [SmsThread] rows so startup
 * (`Route.Loading` -> `Route.Messages`) renders immediately without waiting on
 * a live HTTP RPC.
 *
 * Keyed by [GoogleVoiceSession.authUser] and cleared on sign-out; all I/O and
 * decoding is non-throwing and serialized under [ioLock].
 */
internal object GoogleVoiceThreadCache {
    private val ioLock = Any()
    private val json = Json { ignoreUnknownKeys = true }

    internal fun cacheFile(context: Context): File = File(context.applicationContext.filesDir, CACHE_FILE_NAME)

    fun read(
        context: Context,
        expectedAuthUser: String,
    ): List<SmsThread> =
        synchronized(ioLock) {
            runCatching {
                val file = cacheFile(context)
                if (!file.exists()) return@runCatching emptyList()
                val envelope = json.decodeFromString<CachedGvEnvelope>(file.readText())
                if (envelope.version != CACHE_VERSION || envelope.authUser != expectedAuthUser) {
                    return@runCatching emptyList()
                }
                envelope.threads.map { it.toSmsThread() }
            }.onFailure { error ->
                Log.status(TAG, "Failed reading GV thread cache: ${error.message}")
            }.getOrDefault(emptyList())
        }

    fun write(
        context: Context,
        authUser: String,
        threads: List<SmsThread>,
    ) {
        synchronized(ioLock) {
            runCatching {
                val envelope =
                    CachedGvEnvelope(
                        version = CACHE_VERSION,
                        authUser = authUser,
                        threads =
                            threads
                                .filter { it.line == CommunicateLine.GoogleVoice }
                                .map { it.toCached() },
                    )
                writeTextAtomically(cacheFile(context), json.encodeToString(envelope))
            }.onFailure { error ->
                Log.status(TAG, "Failed writing GV thread cache: ${error.message}")
            }
        }
    }

    fun removeThread(
        context: Context,
        remoteId: String,
    ) {
        synchronized(ioLock) {
            runCatching {
                val file = cacheFile(context)
                if (!file.exists()) return@runCatching
                val envelope = json.decodeFromString<CachedGvEnvelope>(file.readText())
                val remaining = envelope.threads.filterNot { it.remoteId == remoteId }
                if (remaining.size != envelope.threads.size) {
                    writeTextAtomically(file, json.encodeToString(envelope.copy(threads = remaining)))
                }
            }.onFailure { error ->
                Log.status(TAG, "Failed pruning GV thread cache: ${error.message}")
            }
        }
    }

    fun clear(context: Context) {
        synchronized(ioLock) {
            runCatching {
                val file = cacheFile(context)
                file.delete()
                File(file.parentFile, "${file.name}.tmp").delete()
            }.onFailure { error ->
                Log.status(TAG, "Failed clearing GV thread cache: ${error.message}")
            }
        }
    }
}

private fun SmsThread.toCached(): CachedGvThread =
    CachedGvThread(
        threadId = threadId,
        address = address,
        displayName = displayName,
        snippet = snippet,
        timestampMillis = timestampMillis,
        unreadCount = unreadCount,
        remoteId = remoteId,
        isGroup = isGroup,
        participants = participants,
        groupTitle = groupTitle,
    )

private fun CachedGvThread.toSmsThread(): SmsThread =
    SmsThread(
        threadId = threadId,
        address = address,
        displayName = displayName,
        snippet = snippet,
        timestampMillis = timestampMillis,
        unreadCount = unreadCount,
        line = CommunicateLine.GoogleVoice,
        remoteId = remoteId,
        isGroup = isGroup,
        participants = participants,
        groupTitle = groupTitle,
    )
