package com.vayunmathur.youpipe.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.youpipe.domain.AiSegment
import com.vayunmathur.youpipe.domain.ClickbaitResult
import com.vayunmathur.youpipe.domain.RepresentativeFrame
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * On-device cache of AI labels per video: detected segments, clickbait
 * result and representative frame, keyed by the SHA-256 of the video id so
 * the cache directory never lists watch history in plain form. Labels are
 * computed once from the transcript and reused on every later play; the
 * transcript itself is not stored.
 */
class AiLabelCache(context: Context) {

    /** Immutable value describing ai labels; carries segments, clickbait, frame, hasTranscript. */
    @Serializable
    data class AiLabels(
        val segments: List<AiSegment> = emptyList(),
        val clickbait: ClickbaitResult? = null,
        val frame: RepresentativeFrame? = null,
        val hasTranscript: Boolean = false,
    )

    private val directory = File(context.filesDir, "ai_labels").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true }

    internal fun cacheKey(videoId: Long): String =
        MessageDigest.getInstance("SHA-256")
            .digest(videoId.toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun fileFor(videoId: Long): File = File(directory, "${cacheKey(videoId)}.json")

    fun read(videoId: Long): AiLabels? = try {
        val file = fileFor(videoId)
        if (!file.exists()) null else json.decodeFromString<AiLabels>(file.readText())
    } catch (e: IOException) {
        Log.dev("AiLabelCache", "Failed to read cached AI labels", e)
        null
    } catch (e: SerializationException) {
        Log.dev("AiLabelCache", "Failed to decode cached AI labels", e)
        null
    } catch (e: IllegalArgumentException) {
        Log.dev("AiLabelCache", "Failed to decode cached AI labels", e)
        null
    }

    fun write(videoId: Long, labels: AiLabels) {
        try {
            fileFor(videoId).writeText(json.encodeToString(labels))
        } catch (e: IOException) {
            // Caching is best-effort: analysis simply reruns next play.
            Log.dev("AiLabelCache", "Failed to write cached AI labels", e)
        } catch (e: SerializationException) {
            Log.dev("AiLabelCache", "Failed to encode cached AI labels", e)
        }
    }
}
