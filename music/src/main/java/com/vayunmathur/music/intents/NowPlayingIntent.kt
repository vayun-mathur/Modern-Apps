package com.vayunmathur.music.intents

import com.vayunmathur.library.intents.music.NowPlayingData
import com.vayunmathur.library.util.AssistantIntent
import com.vayunmathur.music.data.MusicRepository
import com.vayunmathur.music.platform.PlaybackManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer

private const val NOW_PLAYING_TITLE_CHARS = 120
private const val NOW_PLAYING_ARTIST_CHARS = 80
private const val NOW_PLAYING_ALBUM_CHARS = 80
private const val CONNECT_WAIT_MS = 1_500L

/** Intent contract for the now-playing summary (`music_get_now_playing`). */
@OptIn(InternalSerializationApi::class)
class NowPlayingIntent :
    AssistantIntent<Unit, NowPlayingData>(
        serializer<Unit>(),
        serializer<NowPlayingData>(),
    ) {

    override suspend fun performCalculation(input: Unit): NowPlayingData {
        val pm = PlaybackManager.getInstance(this)
        // The controller connects asynchronously; give it a brief chance so a
        // track already playing in the service is not reported as silence.
        withTimeoutOrNull(CONNECT_WAIT_MS) { pm.player.first { it != null } }
        val item = pm.currentMediaItem.value ?: return NowPlayingData()
        val song = item.mediaId.toLongOrNull()
            ?.let { id -> MusicRepository.get(this).getAllMusic().firstOrNull { it.id == id } }
        return nowPlayingData(
            title = song?.title ?: item.mediaMetadata.title?.toString(),
            artist = song?.artist ?: item.mediaMetadata.artist?.toString(),
            album = song?.album,
            isPlaying = pm.isPlaying.value,
            positionMs = pm.currentPosition.value,
            durationMs = pm.duration.value.takeIf { it > 0 } ?: song?.duration ?: 0L,
        )
    }
}

/** Pure now-playing mapping: truncates text fields and converts ms to whole seconds. */
internal fun nowPlayingData(
    title: String?,
    artist: String?,
    album: String?,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
): NowPlayingData {
    if (title.isNullOrBlank()) return NowPlayingData()
    return NowPlayingData(
        title = title.take(NOW_PLAYING_TITLE_CHARS),
        artist = artist?.take(NOW_PLAYING_ARTIST_CHARS),
        album = album?.take(NOW_PLAYING_ALBUM_CHARS),
        isPlaying = isPlaying,
        positionSec = (positionMs.coerceAtLeast(0L)) / 1_000L,
        durationSec = (durationMs.coerceAtLeast(0L)) / 1_000L,
    )
}
