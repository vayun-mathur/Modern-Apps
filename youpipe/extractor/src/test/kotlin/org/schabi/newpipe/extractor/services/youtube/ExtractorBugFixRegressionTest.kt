package org.schabi.newpipe.extractor.services.youtube

import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.services.youtube.sabrng.exception.SabrProtocolException
import org.schabi.newpipe.extractor.services.youtube.sabrng.media.SabrMp4SegmentIndexParser
import org.schabi.newpipe.extractor.services.youtube.sabrng.protocol.SabrProto
import org.schabi.newpipe.extractor.services.youtube.sabrng.protocol.UmpReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ExtractorBugFixRegressionTest {

    @Test
    fun mp4SidxParser_shortBoxThrowsProtocolExceptionNotOob() {
        // 8-byte sidx box with no version/header bytes after box header
        val eightByteSidx = byteArrayOf(0, 0, 0, 8, 's'.code.toByte(), 'i'.code.toByte(), 'd'.code.toByte(), 'x'.code.toByte())
        assertFailsWith<SabrProtocolException> { SabrMp4SegmentIndexParser.parse(eightByteSidx) }

        // 16-byte sidx box truncated before earliestPresentationTime
        val sixteenByteSidx = byteArrayOf(
            0, 0, 0, 16,
            's'.code.toByte(), 'i'.code.toByte(), 'd'.code.toByte(), 'x'.code.toByte(),
            0, 0, 0, 0,
            0, 0, 0, 1,
        )
        assertFailsWith<SabrProtocolException> { SabrMp4SegmentIndexParser.parse(sixteenByteSidx) }
    }

    @Test
    fun sabrProto_rejectsHugeLengthWithoutOverflowOrOom() {
        // Field 1, wire type 2 (length-delimited), length = Int.MAX_VALUE (0x7fffffff)
        val hugeIntLen = byteArrayOf(
            0x0a,
            0xff.toByte(), 0xff.toByte(), 0xff.toByte(), 0xff.toByte(), 0x07,
            0x01,
        )
        assertFailsWith<SabrProtocolException> { SabrProto.readFields(hugeIntLen) }

        // Field 1, wire type 2, length = 0x1_0000_0001 (would truncate to 1 via toInt())
        val overflowLongLen = byteArrayOf(
            0x0a,
            0x81.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x10,
            0x42,
        )
        assertFailsWith<SabrProtocolException> { SabrProto.readFields(overflowLongLen) }
    }

    @Test
    fun umpReader_rejectsHugeLengthWithoutIntOverflow() {
        // type = 1, 5-byte UMP int size = 0x7fffffff, followed by 1 byte
        val hugeUmp = byteArrayOf(
            0x01,
            0xf0.toByte(), 0xff.toByte(), 0xff.toByte(), 0xff.toByte(), 0x7f,
            0x00,
        )
        assertFailsWith<SabrProtocolException> { UmpReader.readAll(hugeUmp) }
    }

    @Test
    fun jsPlayerManager_throttlingReplaceOnlyTouchesNParam() {
        YoutubeJavaScriptPlayerManager.clearAllCaches()
        YoutubeApiDecoder.setLocalDecoder(
            object : YoutubeJavaScriptDecoder {
                override fun getPlayerData(videoId: String) =
                    YoutubeJavaScriptDecoder.PlayerData("player123", 20000)

                override fun decodeBatch(
                    playerId: String,
                    signatures: List<String>?,
                    throttlingParameters: List<String>?,
                ) = YoutubeApiDecoder.BatchDecodeResult(
                    signatures = emptyMap(),
                    nParameters = mapOf("ABC" to "XYZ"),
                )
            }
        )
        try {
            NewPipe.init(object : Downloader() {
                override fun execute(request: Request): Response =
                    Response(200, "OK", emptyMap(), "", request.url)
            })
            val input = "https://rr1.googlevideo.com/ABC/videoplayback?id=ABC&n=ABC&sig=ABC"
            val output = YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated("vid", input)
            assertEquals("https://rr1.googlevideo.com/ABC/videoplayback?id=ABC&n=XYZ&sig=ABC", output)
        } finally {
            YoutubeApiDecoder.setLocalDecoder(null)
            YoutubeJavaScriptPlayerManager.clearAllCaches()
        }
    }
}
