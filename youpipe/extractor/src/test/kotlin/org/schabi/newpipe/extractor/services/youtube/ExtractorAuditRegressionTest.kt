package org.schabi.newpipe.extractor.services.youtube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.CreationException
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubeDashManifestCreatorsUtils
import org.schabi.newpipe.extractor.services.youtube.dashmanifestcreators.YoutubePostLiveStreamDvrDashManifestCreator
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeChannelInfoItemExtractor
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubePlaylistInfoItemExtractor
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeReelInfoItemExtractor
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamInfoItemExtractor
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamInfoItemLockupExtractor
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeSubscriptionExtractor
import org.schabi.newpipe.extractor.services.youtube.extractors.kiosk.YoutubeChartsBaseKioskExtractor
import org.schabi.newpipe.extractor.services.youtube.sabrng.YoutubeSabrResponse
import org.schabi.newpipe.extractor.services.youtube.sabrng.exception.SabrProtocolException
import org.schabi.newpipe.extractor.services.youtube.sabrng.media.SabrMediaSegmentCollector
import org.schabi.newpipe.extractor.services.youtube.sabrng.protocol.SabrProto
import org.schabi.newpipe.extractor.services.youtube.sabrng.protocol.SabrResponseDecoder
import org.schabi.newpipe.extractor.services.youtube.sabrng.protocol.UmpReader
import org.schabi.newpipe.extractor.utils.Utils
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URL
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ExtractorAuditRegressionTest {

    @Test
    fun reelItemExtractor_missingFieldsThrowParsingExceptionNotNpe() {
        val extractor = YoutubeReelInfoItemExtractor(JsonObject(emptyMap()))
        assertFailsWith<ParsingException> { extractor.getName() }
        assertFailsWith<ParsingException> { extractor.getUrl() }
    }

    @Test
    fun channelItemExtractor_missingFieldsThrowParsingExceptionNotNpe() {
        val emptyExtractor = YoutubeChannelInfoItemExtractor(JsonObject(emptyMap()))
        assertFailsWith<ParsingException> { emptyExtractor.getName() }
        assertFailsWith<ParsingException> { emptyExtractor.getUrl() }

        val malformedCounts = YoutubeChannelInfoItemExtractor(
            buildJsonObject {
                put("subscriberCountText", JsonObject(emptyMap()))
                put("videoCountText", JsonObject(emptyMap()))
            }
        )
        assertFailsWith<ParsingException> { malformedCounts.getSubscriberCount() }
        assertFailsWith<ParsingException> { malformedCounts.getStreamCount() }
    }

    @Test
    fun playlistItemExtractor_missingFieldsThrowParsingExceptionNotNpe() {
        val extractor = YoutubePlaylistInfoItemExtractor(JsonObject(emptyMap()))
        assertFailsWith<ParsingException> { extractor.getThumbnails() }
        assertFailsWith<ParsingException> { extractor.getName() }
        assertFailsWith<ParsingException> { extractor.getUrl() }
        assertFailsWith<ParsingException> { extractor.getUploaderName() }
        assertFailsWith<ParsingException> { extractor.getUploaderUrl() }
    }

    @Test
    fun streamItemExtractor_missingVideoIdThrowsParsingExceptionAndBadViewsReturnUnknown() {
        val extractor = YoutubeStreamInfoItemExtractor(
            buildJsonObject {
                put(
                    "viewCountText",
                    buildJsonObject { put("simpleText", "not-a-number") }
                )
            },
            null
        )
        assertFailsWith<ParsingException> { extractor.getUrl() }
        assertEquals(-1L, extractor.getViewCount())
    }

    @Test
    fun lockupExtractor_missingDateTextThrowsParsingExceptionNotNpe() {
        val lockup = buildJsonObject {
            put(
                "metadata",
                buildJsonObject {
                    put(
                        "lockupMetadataViewModel",
                        buildJsonObject {
                            put(
                                "metadata",
                                buildJsonObject {
                                    put(
                                        "contentMetadataViewModel",
                                        buildJsonObject {
                                            put(
                                                "metadataRows",
                                                buildJsonArray {
                                                    add(
                                                        buildJsonObject {
                                                            put(
                                                                "metadataParts",
                                                                buildJsonArray {
                                                                    add(JsonObject(emptyMap()))
                                                                }
                                                            )
                                                        }
                                                    )
                                                }
                                            )
                                        }
                                    )
                                }
                            )
                        }
                    )
                }
            )
        }
        val extractor = YoutubeStreamInfoItemLockupExtractor(lockup, null)
        assertFailsWith<ParsingException> { extractor.getTextualUploadDate() }
    }

    @Test
    fun chartsVideoExtractor_invalidReleaseDateThrowsParsingException() {
        val extractor = YoutubeChartsBaseKioskExtractor.YoutubeChartsVideoInfoItemExtractor(
            buildJsonObject {
                put(
                    "releaseDate",
                    buildJsonObject {
                        put("year", 2026)
                        put("month", 99)
                        put("day", 45)
                    }
                )
            }
        )
        assertFailsWith<ParsingException> { extractor.getUploadDate() }
    }

    @Test
    fun subscriptionExtractor_zipWithMultipleCsvEntriesDoesNotCloseStreamEarly() {
        val zipBytes = ByteArrayOutputStream()
        ZipOutputStream(zipBytes).use { zos ->
            // First CSV is unrelated/empty of channel URLs; previously closed zipInputStream.
            zos.putNextEntry(ZipEntry("Takeout/YouTube/comments.csv"))
            zos.write("header\n1,2,3\n".toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("Takeout/YouTube/subscriptions.csv"))
            zos.write(
                (
                    "Channel Id,Channel Url,Channel Title\n" +
                        "UC1234567890123456789012,http://www.youtube.com/channel/UC1234567890123456789012,Test Channel\n"
                    ).toByteArray(Charsets.UTF_8)
            )
            zos.closeEntry()
        }

        val extractor = YoutubeSubscriptionExtractor(ServiceList.YouTube)
        val items = extractor.fromZipInputStream(ByteArrayInputStream(zipBytes.toByteArray()))
        assertEquals(1, items.size)
        assertEquals("https://www.youtube.com/channel/UC1234567890123456789012", items[0].url)
        assertEquals("Test Channel", items[0].name)
    }

    @Test
    fun requestBuilder_addHeadersPreservesExistingValues() {
        val request = Request.newBuilder()
            .get("https://www.youtube.com/")
            .addHeader("X-Test", "first")
            .addHeaders("X-Test", listOf("second", "third"))
            .build()
        assertEquals(listOf("first", "second", "third"), request.headers["X-Test"])
    }

    @Test
    fun utilsGetQueryValue_handlesValuelessAndMalformedParamsSafely() {
        assertNull(Utils.getQueryValue(URL("https://www.youtube.com/watch?novalue"), "novalue"))
        assertEquals(
            "dQw4w9WgXcQ",
            Utils.getQueryValue(URL("https://www.youtube.com/watch?novalue&v=dQw4w9WgXcQ"), "v")
        )
        assertNull(Utils.getQueryValue(URL("https://www.youtube.com/watch?v=%ZZ"), "v"))
    }

    @Test
    fun dashRedirectValidation_blocksNonHttpsAndUntrustedHosts() {
        YoutubeDashManifestCreatorsUtils.validateHtml5RedirectUrl(
            "https://rr1---sn-abc.googlevideo.com/videoplayback?id=1"
        )
        YoutubeDashManifestCreatorsUtils.validateHtml5RedirectUrl(
            "https://www.youtube.com/videoplayback?id=1"
        )

        assertFailsWith<CreationException> {
            YoutubeDashManifestCreatorsUtils.validateHtml5RedirectUrl("http://rr1.googlevideo.com/v")
        }
        assertFailsWith<CreationException> {
            YoutubeDashManifestCreatorsUtils.validateHtml5RedirectUrl("https://evil.example.com/v")
        }
        assertFailsWith<CreationException> {
            YoutubeDashManifestCreatorsUtils.validateHtml5RedirectUrl(
                "https://attacker@rr1.googlevideo.com/v"
            )
        }
        assertFailsWith<CreationException> {
            YoutubeDashManifestCreatorsUtils.validateHtml5RedirectUrl("not a valid uri :::")
        }
    }

    @Test
    fun postLiveDvrDashCreator_missingHeadersThrowCreationExceptionNotNpe() {
        val stubDownloader = object : Downloader() {
            override fun execute(request: Request): Response {
                return Response(200, "OK", emptyMap(), "", request.url)
            }
        }
        NewPipe.init(stubDownloader)
        YoutubePostLiveStreamDvrDashManifestCreator.getCache().clear()

        val itag = ItagItem.getItag(140)
        assertFailsWith<CreationException> {
            YoutubePostLiveStreamDvrDashManifestCreator.fromPostLiveStreamDvrStreamingUrl(
                "https://rr1.googlevideo.com/videoplayback?c=ANDROID",
                itag,
                5,
                100L
            )
        }
    }

    @Test
    fun sabrSegmentCollector_rejectsOversizedDeclaredLengthWithoutOom() {
        val headerWriter = SabrProto.Writer()
        headerWriter.writeInt32(1, 1) // header_id
        headerWriter.writeInt32(3, 140) // itag
        headerWriter.writeUInt64(14, SabrMediaSegmentCollector.MAX_IN_MEMORY_SEGMENT_BYTES.toLong() + 1L)
        val headerBytes = headerWriter.toByteArray()

        val response = YoutubeSabrResponse()
        response.addPart(UmpReader.UmpPart(SabrResponseDecoder.MEDIA_HEADER, headerBytes.size, headerBytes))

        assertFailsWith<SabrProtocolException> {
            SabrMediaSegmentCollector.collect(response)
        }
    }

    @Test
    fun sabrSegmentCollector_rejectsOversizedGzipDecompressionWithoutOom() {
        // Compress 65 MiB of zeroes (compresses to ~65 KiB) to simulate a gzip bomb.
        val compressed = ByteArrayOutputStream()
        GZIPOutputStream(compressed).use { gzip ->
            val chunk = ByteArray(1024 * 1024)
            repeat(65) { gzip.write(chunk) }
        }
        val gzipBytes = compressed.toByteArray()

        val headerWriter = SabrProto.Writer()
        headerWriter.writeInt32(1, 7) // header_id
        headerWriter.writeInt32(3, 140) // itag
        headerWriter.writeInt32(7, 1) // compression_algorithm = GZIP
        headerWriter.writeUInt64(14, gzipBytes.size.toLong())
        val headerBytes = headerWriter.toByteArray()

        val mediaPayload = ByteArray(1 + gzipBytes.size)
        mediaPayload[0] = 7
        System.arraycopy(gzipBytes, 0, mediaPayload, 1, gzipBytes.size)

        val endPayload = byteArrayOf(7)
        val response = YoutubeSabrResponse()
        response.addPart(UmpReader.UmpPart(SabrResponseDecoder.MEDIA_HEADER, headerBytes.size, headerBytes))
        response.addPart(UmpReader.UmpPart(SabrResponseDecoder.MEDIA, mediaPayload.size, mediaPayload))
        response.addPart(UmpReader.UmpPart(SabrResponseDecoder.MEDIA_END, endPayload.size, endPayload))

        assertFailsWith<SabrProtocolException> {
            SabrMediaSegmentCollector.collect(response)
        }
    }
}
