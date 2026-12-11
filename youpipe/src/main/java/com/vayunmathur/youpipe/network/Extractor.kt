package com.vayunmathur.youpipe.network
import androidx.core.net.toUri
import androidx.core.text.HtmlCompat
import com.vayunmathur.youpipe.ui.ChannelInfo
import com.vayunmathur.youpipe.ui.VideoInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.ContentAvailability
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.nio.ByteBuffer
import kotlin.io.encoding.Base64
import kotlin.time.toKotlinInstant

/** Decodes HTML entities/markup to plain text. */
fun String.decodeHtml(): String =
    HtmlCompat.fromHtml(this, HtmlCompat.FROM_HTML_MODE_LEGACY).toString()

/** Maps a NewPipe [StreamInfoItem] to a [VideoInfo], or null if it has no upload date. */
fun StreamInfoItem.toVideoInfo(): VideoInfo? {
    val date = getUploadDate() ?: return null
    // A stream item whose URL carries no decodable video id is skipped
    // (null), not allowed to crash the feed/search mapping.
    val videoId = runCatching { videoURLtoID(url) }.getOrNull() ?: return null
    return VideoInfo(
        name.decodeHtml(),
        videoId,
        getDuration(),
        getViewCount(),
        date.instant.toKotlinInstant(),
        thumbnails.firstOrNull()?.url ?: "",
        getUploaderName().orEmpty().decodeHtml(),
        getContentAvailability() == ContentAvailability.PAID,
    )
}

fun videoURLtoID(url: String): Long {
    // Watch URLs carry the id in `v`; shared URLs often don't (youtu.be/<id>,
    // /shorts/<id>, /live/<id>, /embed/<id>) — fall back to those forms instead
    // of crashing on a missing query parameter. A URL with no id anywhere is a
    // caller bug / malformed input, so fail with a clear exception: every caller
    // either pre-checks for a watch link or wraps this in runCatching/per-entry
    // try-catch (see toVideoInfo, importTakeout*History, YouPipeViewModel).
    url.toUri().getQueryParameter("v")?.takeIf { it.isNotBlank() }?.let { encoded ->
        return ByteBuffer.wrap(Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).decode(encoded)).long
    }
    parseSharedVideoId(url)?.let { return it }
    throw IllegalArgumentException("no video id in url: $url")
}

fun channelURLtoID(url: String): String {
    return url.substringAfterLast("/")
}

fun encodeVideoID(id: String): Long {
    return ByteBuffer.wrap(Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).decode(id)).long
}

fun decodeVideoID(id: Long): String {
    val buffer = ByteBuffer.allocate(java.lang.Long.BYTES)
    buffer.putLong(id)
    return Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(buffer.array())
}

fun videoIDtoURL(id: Long): String = "https://www.youtube.com/watch?v=${decodeVideoID(id)}"

/**
 * Extracts a YouTube video id from arbitrary shared text (a pasted link, a `watch?v=`,
 * `youtu.be/`, `/shorts/`, `/live/`, or `/embed/` URL, possibly surrounded by other text) and encodes
 * it to the app's [Long] id. Returns null when no 11-char id can be found.
 */
fun parseSharedVideoId(text: String): Long? {
    val match = Regex("""(?:(?:^|[?&])v=|/shorts/|/live/|/embed/|youtu\.be/)([A-Za-z0-9_-]{11})""")
        .find(text)
        ?: return null
    return runCatching { encodeVideoID(match.groupValues[1]) }.getOrNull()
}

fun channelIDtoURL(id: String): String {
    return if (id.startsWith("@")) {
        "https://www.youtube.com/$id"
    } else {
        "https://www.youtube.com/channel/$id"
    }
}

/** Full [VideoInfo] for one video, or null if it has no upload date (same rule as [toVideoInfo]). */
suspend fun getVideoInfo(videoId: Long): VideoInfo? = withContext(Dispatchers.IO) {
    val idString = decodeVideoID(videoId)
    val ex = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=$idString")
    ex.fetchPage()
    val uploadDate = ex.getUploadDate() ?: return@withContext null
    VideoInfo(
        ex.getName().decodeHtml(),
        videoId,
        ex.getLength(),
        ex.getViewCount(),
        uploadDate.instant.toKotlinInstant(),
        ex.getThumbnails().firstOrNull()?.url.orEmpty(),
        ex.getUploaderName().decodeHtml()
    )
}

fun getChannelVideos(channelId: String): Sequence<VideoInfo> = sequence {
    val ex = ServiceList.YouTube.getChannelTabExtractorFromId(channelId, "videos")
    ex.fetchPage()
    var page = ex.getInitialPage()
    while (true) {
        page.getItems().filterIsInstance<StreamInfoItem>().forEach { item ->
            item.toVideoInfo()?.let { yield(it) }
        }
        @Suppress("UNCHECKED_CAST")
        val nextPage = nextChannelPage(
            ex,
            page,
        ) as org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage<org.schabi.newpipe.extractor.InfoItem>?
        page = nextPage ?: break
    }
}

private fun nextChannelPage(
    ex: org.schabi.newpipe.extractor.channel.tabs.ChannelTabExtractor,
    page: org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage<*>,
): org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage<*>? {
    if (!page.hasNextPage()) return null
    val next = page.nextPage ?: return null
    return ex.getPage(next)
}

/** First page of the YouTube Trending kiosk, mapped to [VideoInfo]. */
suspend fun getTrendingVideos(): List<VideoInfo> = withContext(Dispatchers.IO) {
    val ex = ServiceList.YouTube.getKioskList().getDefaultKioskExtractor()
        ?: return@withContext emptyList()
    ex.fetchPage()
    ex.getInitialPage().getItems().filterIsInstance<StreamInfoItem>().mapNotNull { it.toVideoInfo() }
}

/** First page of video results for [query], mapped to [VideoInfo]. */
suspend fun searchVideos(query: String): List<VideoInfo> = withContext(Dispatchers.IO) {
    val ex = ServiceList.YouTube.getSearchExtractor(query)
    ex.fetchPage()
    ex.getInitialPage().getItems().filterIsInstance<StreamInfoItem>().mapNotNull { it.toVideoInfo() }
}

suspend fun getChannelInfo(channelId: String): ChannelInfo = getChannelInfoFromURL(channelIDtoURL(channelId))

suspend fun getChannelInfoFromURL(url: String): ChannelInfo = withContext(Dispatchers.IO) {
    val ex = ServiceList.YouTube.getChannelExtractor(url)
    ex.fetchPage()
    ChannelInfo(
        ex.getName().decodeHtml(),
        ex.getId(),
        ex.getSubscriberCount(),
        0,
        ex.getAvatars().firstOrNull()?.url ?: "",
    )
}

/** Immutable value describing de arrow thumbnail. */
@kotlinx.serialization.Serializable
data class DeArrowThumbnail(
    val timestamp: Double? = null,
    val original: Boolean,
    val votes: Int,
    val locked: Boolean,
    @kotlinx.serialization.SerialName("UUID") val uuid: String,
)

/** Immutable value describing de arrow branding (thumbnails only; titles are generated on device). */
@kotlinx.serialization.Serializable
data class DeArrowBranding(
    val thumbnails: List<DeArrowThumbnail>,
    val randomTime: Double,
    val videoDuration: Double? = null,
)

/**
 * DeArrow thumbnail frames are self-hosted on the same origin as before
 * (see location_share_server `handlers/dearrow.rs`), with fallback proxy
 * to dearrow-thumb.ajay.app. Titles are NOT taken from DeArrow: they are
 * generated on device by the trained title models.
 *
 * `internal var` (not const) so tests can point it at a closed port to
 * exercise the best-effort fallbacks; production keeps the default below.
 */
internal var DEARROW_MIRROR = "https://api.maproj.org"
internal var DEARROW_THUMB_MIRROR = "https://api.maproj.org/api/dearrow/thumbnail"
internal var DEARROW_STATIC = "${com.vayunmathur.library.network.StaticMirror.BASE}/sb/v1"

private const val DEARROW_SHARD_PREFIX_HEX = 4

internal fun deArrowShardPrefix(videoId: String): String =
    java.security.MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
        .take(DEARROW_SHARD_PREFIX_HEX)

/** [videoId]'s branding out of a branding shard; absent = no branding. */
internal fun deArrowBrandingFromShard(body: String, videoId: String): DeArrowBranding =
    kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        .decodeFromString<Map<String, DeArrowBranding>>(body)[videoId]
        ?: DeArrowBranding(thumbnails = emptyList(), randomTime = 0.0)

suspend fun getDeArrowBranding(videoId: Long): DeArrowBranding? {
    val idString = decodeVideoID(videoId)
    return try {
        com.vayunmathur.library.network.StaticMirror
            .getStatic("$DEARROW_STATIC/branding/${deArrowShardPrefix(idString)}.json")?.text
            ?.let { runCatching { deArrowBrandingFromShard(it, idString) }.getOrNull() }
            ?: com.vayunmathur.library.network.NetworkClient
                .getJson<DeArrowBranding>("$DEARROW_MIRROR/api/branding?videoID=$idString")
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // Best-effort enrichment: thumbnails are optional, playback works without them.
        null
    }
}

fun DeArrowBranding.trustedThumbnailUrl(videoId: Long): String? {
    val thumb = thumbnails.firstOrNull() ?: return null
    if (thumb.original) return null
    if (!thumb.locked && thumb.votes < 0) return null
    val timestamp = thumb.timestamp ?: return null
    return "$DEARROW_THUMB_MIRROR?videoID=${decodeVideoID(videoId)}&time=$timestamp"
}
