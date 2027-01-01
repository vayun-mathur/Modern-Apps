package com.vayunmathur.musichoarder.domain

/** Planned MediaStore relative folder path and sanitized filename for one track. */
data class PlannedLibraryPath(
    val relativePath: String,
    val fileName: String,
) {
    val fullRelativePath: String get() = "$relativePath$fileName"
}

/** Pure-Kotlin path planner, filename sanitizer, and duplicate-skip evaluator. */
object LibraryPathPlanner {
    private const val MAX_SEGMENT_CHARS = 80
    private const val MAX_TRACK_PREFIX_DIGITS = 2
    private const val FALLBACK_ARTIST = "Unknown Artist"
    private const val FALLBACK_ALBUM = "Unknown Album"
    private const val FALLBACK_TITLE = "Untitled"
    private val ILLEGAL_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F\u007F]""")
    private val MULTI_SPACE = Regex("""\s+""")

    /** Sanitizes a single path segment (folder name or file stem) for Android/FAT/MediaStore safety. */
    fun sanitizeSegment(
        raw: String,
        fallback: String = FALLBACK_TITLE,
    ): String {
        val cleaned =
            ILLEGAL_CHARS
                .replace(raw.trim(), "_")
                .replace(MULTI_SPACE, " ")
                .trim('.', ' ', '_')
        if (cleaned.isEmpty()) return fallback
        return if (cleaned.length > MAX_SEGMENT_CHARS) {
            cleaned.take(MAX_SEGMENT_CHARS).trimEnd('.', ' ')
        } else {
            cleaned
        }
    }

    /** Computes the `Music/...` MediaStore relative directory and filename for [track]. */
    fun plan(
        track: MusicTrack,
        format: AudioFormat,
        layout: FolderLayout,
    ): PlannedLibraryPath {
        val artistRaw = track.albumArtist.ifBlank { track.artist }
        val artistDir = sanitizeSegment(artistRaw, FALLBACK_ARTIST)
        val albumDir = sanitizeSegment(track.album, FALLBACK_ALBUM)
        val titleStem = sanitizeSegment(track.title, FALLBACK_TITLE)
        val trackPrefix = formatTrackPrefix(track.trackNumber, track.discNumber, track.discTotal)
        val ext = format.extension

        return when (layout) {
            FolderLayout.ARTIST_ALBUM -> {
                val fileName = if (trackPrefix.isNotEmpty()) "$trackPrefix - $titleStem.$ext" else "$titleStem.$ext"
                PlannedLibraryPath("Music/$artistDir/$albumDir/", fileName)
            }
            FolderLayout.ALBUM_ONLY -> {
                val fileName = if (trackPrefix.isNotEmpty()) "$trackPrefix - $titleStem.$ext" else "$titleStem.$ext"
                PlannedLibraryPath("Music/$albumDir/", fileName)
            }
            FolderLayout.FLAT -> {
                val leadArtist = sanitizeSegment(track.artist.ifBlank { track.albumArtist }, FALLBACK_ARTIST)
                PlannedLibraryPath("Music/", "$leadArtist - $titleStem.$ext")
            }
        }
    }

    /**
     * Filters [incoming] tracks when [skipDuplicates] is enabled, dropping any track whose
     * `videoId` is already present in [existingVideoIds] (case-sensitive) or duplicated inside
     * [incoming] itself.
     */
    fun filterNewTracks(
        incoming: List<MusicTrack>,
        existingVideoIds: Set<String>,
        skipDuplicates: Boolean,
    ): List<MusicTrack> {
        val seen = HashSet<String>()
        if (skipDuplicates) seen.addAll(existingVideoIds)
        val result = ArrayList<MusicTrack>(incoming.size)
        for (track in incoming) {
            if (track.videoId.isBlank()) continue
            if (seen.add(track.videoId)) {
                result.add(track)
            }
        }
        return result
    }

    /** Formats duration in seconds as `m:ss` or `h:mm:ss`. */
    fun formatDuration(seconds: Int): String {
        if (seconds <= 0) return ""
        val hours = seconds / 3600
        val mins = (seconds % 3600) / 60
        val secs = seconds % 60
        return if (hours > 0) {
            "$hours:${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}"
        } else {
            "$mins:${secs.toString().padStart(2, '0')}"
        }
    }

    private fun formatTrackPrefix(
        trackNumber: Int,
        discNumber: Int,
        discTotal: Int,
    ): String {
        if (trackNumber <= 0) return ""
        val num = trackNumber.toString().padStart(MAX_TRACK_PREFIX_DIGITS, '0')
        return if (discTotal > 1 && discNumber > 0) "$discNumber-$num" else num
    }
}
