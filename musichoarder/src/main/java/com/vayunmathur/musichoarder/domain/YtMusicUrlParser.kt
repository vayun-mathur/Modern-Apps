package com.vayunmathur.musichoarder.domain

/** Parsed YouTube / YouTube Music URL target extracted from user input or share intents. */
sealed interface YtUrlTarget {
    /** Single song / video (`watch?v=...`, `youtu.be/...`, `/shorts/...`). */
    data class Track(
        val videoId: String,
    ) : YtUrlTarget

    /** Playlist or album list (`playlist?list=...`, `OLAK5uy_...`, `PL...`, `RDCLAK...`). */
    data class Playlist(
        val listId: String,
    ) : YtUrlTarget

    /** Direct browse page (`browse/MPREb_...`, `browse/UC...`, `channel/UC...`). */
    data class Browse(
        val browseId: String,
        val kind: CollectionKind,
    ) : YtUrlTarget
}

/** Pure-Kotlin URL extractor and artwork URL normalizer for YouTube Music and YouTube links. */
object YtMusicUrlParser {
    private val VIDEO_ID_PATTERN = Regex("""^[A-Za-z0-9_-]{11}$""")
    private val WATCH_PARAM = Regex("""[?&]v=([A-Za-z0-9_-]{11})""")
    private val LIST_PARAM = Regex("""[?&]list=([A-Za-z0-9_-]{10,})""")
    private val SHORT_LINK = Regex("""(?:youtu\.be/|/shorts/|/embed/|/live/)([A-Za-z0-9_-]{11})""")
    private val BROWSE_PATH = Regex("""/browse/([A-Za-z0-9_-]{8,})""")
    private val CHANNEL_PATH = Regex("""/channel/(UC[A-Za-z0-9_-]{20,})""")
    private val URL_TOKEN = Regex("""https?://[^\s<>"')]+""", RegexOption.IGNORE_CASE)
    private val GOOGLE_SIZE_SUFFIX = Regex("""=w\d+-h\d+[^/?&]*$|=s\d+[^/?&]*$""")
    private val YTIMG_FILE =
        Regex("""/(default|mqdefault|hqdefault|sddefault|maxresdefault)\.jpg""", RegexOption.IGNORE_CASE)

    /**
     * Parses one or more YouTube / YouTube Music URLs from [rawInput] (newline or whitespace
     * separated). Duplicates are removed while preserving order.
     */
    fun parseBulkInput(rawInput: String): List<YtUrlTarget> {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return emptyList()
        val tokens = URL_TOKEN.findAll(trimmed).map { it.value }.toList()
        val candidates =
            if (tokens.isNotEmpty()) {
                tokens
            } else {
                trimmed.split(Regex("""[\s,]+""")).filter { it.isNotBlank() }
            }
        val seen = LinkedHashSet<YtUrlTarget>()
        for (candidate in candidates) {
            parseSingle(candidate)?.let { seen.add(it) }
        }
        return seen.toList()
    }

    /** Parses a single URL or bare YouTube Music ID into a [YtUrlTarget], or null if unrecognized. */
    fun parseSingle(input: String): YtUrlTarget? {
        val cleaned = input.trim().trimEnd('.', ',', ';')
        if (cleaned.isEmpty()) return null
        if (cleaned.startsWith("http://", ignoreCase = true) || cleaned.startsWith("https://", ignoreCase = true)) {
            return parseHttpUrl(cleaned)
        }
        return parseBareId(cleaned)
    }

    /** Returns true if [url] points to an allowed YouTube or YouTube Music host. */
    fun isYouTubeUrl(url: String): Boolean {
        val host = extractHost(url) ?: return false
        return host in ALLOWED_HOSTS
    }

    /**
     * Normalizes a cover artwork URL for hi-res square embedding:
     * - `lh3.googleusercontent.com` / `yt3.ggpht.com`: upgrades suffix to `=w1200-h1200-l90-rj`.
     * - `i.ytimg.com`: upgrades to `hqdefault.jpg` / `maxresdefault.jpg` and marks [NormalizedArtwork.needsSquareCrop].
     */
    fun normalizeArtworkUrl(rawUrl: String): NormalizedArtwork {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return NormalizedArtwork("", needsSquareCrop = false)
        val httpsUrl = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
        val host = extractHost(httpsUrl).orEmpty()
        return when {
            host.endsWith("googleusercontent.com") || host.endsWith("ggpht.com") -> {
                val upgraded =
                    if (GOOGLE_SIZE_SUFFIX.containsMatchIn(httpsUrl)) {
                        GOOGLE_SIZE_SUFFIX.replace(httpsUrl, HI_RES_SQUARE_SUFFIX)
                    } else if (!httpsUrl.contains('=')) {
                        "$httpsUrl$HI_RES_SQUARE_SUFFIX"
                    } else {
                        httpsUrl
                    }
                NormalizedArtwork(upgraded, needsSquareCrop = false)
            }
            host.endsWith("ytimg.com") -> {
                val upgraded =
                    if (YTIMG_FILE.containsMatchIn(httpsUrl)) {
                        YTIMG_FILE.replace(httpsUrl, "/hqdefault.jpg")
                    } else {
                        httpsUrl
                    }
                NormalizedArtwork(upgraded, needsSquareCrop = true)
            }
            else -> NormalizedArtwork(httpsUrl, needsSquareCrop = false)
        }
    }

    /** Maps a playlist or browse ID to the browseId expected by YouTube Music `youtubei/v1/browse`. */
    fun toBrowseId(idOrList: String): String {
        val trimmed = idOrList.trim()
        return when {
            trimmed.startsWith("VL") -> trimmed
            trimmed.startsWith("MPREb_") -> trimmed
            trimmed.startsWith("UC") -> trimmed
            trimmed.startsWith("PL") ||
                trimmed.startsWith("OLAK5uy_") ||
                trimmed.startsWith("RDCLAK") ||
                trimmed.startsWith("LL") -> "VL$trimmed"
            else -> trimmed
        }
    }

    private fun parseHttpUrl(url: String): YtUrlTarget? {
        if (!isYouTubeUrl(url)) return null
        val browseMatch = BROWSE_PATH.find(url)
        val channelMatch = CHANNEL_PATH.find(url)
        val listMatch = LIST_PARAM.find(url)
        val watchMatch = WATCH_PARAM.find(url)
        val shortMatch = SHORT_LINK.find(url)
        return when {
            browseMatch != null -> {
                val id = browseMatch.groupValues[1]
                YtUrlTarget.Browse(id, inferBrowseKind(id))
            }
            channelMatch != null -> YtUrlTarget.Browse(channelMatch.groupValues[1], CollectionKind.ARTIST)
            url.contains("/playlist", ignoreCase = true) && listMatch != null ->
                YtUrlTarget.Playlist(listMatch.groupValues[1])
            watchMatch != null -> {
                val listId = listMatch?.groupValues?.get(1)
                if (listId != null && isAlbumOrExplicitPlaylist(listId)) {
                    YtUrlTarget.Playlist(listId)
                } else {
                    YtUrlTarget.Track(watchMatch.groupValues[1])
                }
            }
            shortMatch != null -> YtUrlTarget.Track(shortMatch.groupValues[1])
            listMatch != null -> YtUrlTarget.Playlist(listMatch.groupValues[1])
            else -> null
        }
    }

    private fun parseBareId(token: String): YtUrlTarget? =
        when {
            token.startsWith("MPREb_") -> YtUrlTarget.Browse(token, CollectionKind.ALBUM)
            token.startsWith("UC") && token.length >= 22 -> YtUrlTarget.Browse(token, CollectionKind.ARTIST)
            token.startsWith("OLAK5uy_") ||
                token.startsWith("PL") &&
                token.length >= 16 ||
                token.startsWith("RDCLAK") -> YtUrlTarget.Playlist(token)
            token.startsWith("VL") && token.length >= 12 -> YtUrlTarget.Browse(token, CollectionKind.PLAYLIST)
            VIDEO_ID_PATTERN.matches(token) -> YtUrlTarget.Track(token)
            else -> null
        }

    private fun inferBrowseKind(browseId: String): CollectionKind =
        when {
            browseId.startsWith("MPREb_") || browseId.startsWith("VLOLAK5uy_") -> CollectionKind.ALBUM
            browseId.startsWith("UC") -> CollectionKind.ARTIST
            else -> CollectionKind.PLAYLIST
        }

    private fun isAlbumOrExplicitPlaylist(listId: String): Boolean =
        listId.startsWith("OLAK5uy_") || listId.startsWith("PL") || listId.startsWith("RDCLAK")

    private fun extractHost(url: String): String? {
        val afterScheme = url.substringAfter("://", missingDelimiterValue = "")
        if (afterScheme.isEmpty()) return null
        return afterScheme
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringBefore(':')
            .lowercase()
            .takeIf { it.isNotBlank() }
    }

    private const val HI_RES_SQUARE_SUFFIX = "=w1200-h1200-l90-rj"
    private val ALLOWED_HOSTS: Set<String> =
        setOf(
            "music.youtube.com",
            "www.youtube.com",
            "youtube.com",
            "m.youtube.com",
            "youtu.be",
        )
}
