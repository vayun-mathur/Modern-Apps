package com.vayunmathur.youpipe

import android.app.Application
import android.content.Context
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.youpipe.data.Subscription
import com.vayunmathur.youpipe.data.SubscriptionDatabase
import com.vayunmathur.youpipe.domain.AiSegment
import com.vayunmathur.youpipe.domain.SegmentAction
import com.vayunmathur.youpipe.domain.SponsorSegmentDetector
import com.vayunmathur.youpipe.domain.TrainedModels
import com.vayunmathur.youpipe.domain.VttParser
import com.vayunmathur.youpipe.network.sabr.SabrNgSession
import com.vayunmathur.youpipe.network.sabr.SabrNgSourceSpec
import com.vayunmathur.youpipe.network.sabr.SabrSlice1ExtraTest
import com.vayunmathur.youpipe.network.sabr.SabrSlice1UmpServerTest
import com.vayunmathur.youpipe.ui.historyDurationSeconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.schabi.newpipe.extractor.localization.Localization
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class YouPipeBugFixRegressionTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun vttParser_supportsOptionalHoursFormat() {
        val vtt = """
            WEBVTT

            01:02.500 --> 01:05.000
            Short form cue

            00:01:06.000 --> 00:01:09.250
            Long form cue
        """.trimIndent()
        val cues = VttParser.parse(vtt)
        assertEquals(2, cues.size)
        assertEquals(62_500L, cues[0].startMs)
        assertEquals(65_000L, cues[0].endMs)
        assertEquals("Short form cue", cues[0].text)
        assertEquals(66_000L, cues[1].startMs)
        assertEquals(69_250L, cues[1].endMs)
    }

    @Test
    fun trainedModels_rejectsCorruptHugeBucketsWithoutOom() {
        val buf = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("YPAI".toByteArray())
        buf.putShort(3) // version 3
        buf.putShort(1) // 1 category
        buf.put(7) // name len
        buf.put("sponsor".toByteArray())
        buf.putInt(Int.MAX_VALUE) // malicious/corrupt bucket count
        buf.putFloat(0f)
        buf.putFloat(0.5f)
        assertNull(TrainedModels.parse(buf.array()))
    }

    @Test
    fun sponsorDetector_actionAtSkipsOverlappingOffCategory() {
        val segments = listOf(
            AiSegment("intro", 0L, 15_000L, 0.9f),
            AiSegment("sponsor", 10_000L, 30_000L, 0.85f),
        )
        val actions = mapOf(
            "intro" to SegmentAction.OFF,
            "sponsor" to SegmentAction.SKIP,
        )
        val hit = SponsorSegmentDetector.actionAt(12_000L, segments, actions)
        assertEquals("sponsor", hit?.first?.category)
        assertEquals(SegmentAction.SKIP, hit?.second)
    }

    @Test
    fun historyDurationSeconds_convertsMsToSecondsWithFallback() {
        assertEquals(600L, historyDurationSeconds(600_000L, 120L))
        assertEquals(120L, historyDurationSeconds(0L, 120L))
        assertEquals(120L, historyDurationSeconds(-1L, 120L))
        assertEquals(0L, historyDurationSeconds(0L, -5L))
    }

    @Test
    fun sabrNgSession_stopUnblocksWaitingReaderImmediately() {
        val audio = SabrSlice1ExtraTest.format(140, "audio/mp4")
        val video = SabrSlice1ExtraTest.format(137, "video/mp4; codecs=\"avc1.640028\"")
        val spec = SabrNgSourceSpec(
            videoId = "vidStop",
            info = SabrSlice1UmpServerTest.configInfo(audio, video),
            audioFormat = audio,
            videoFormat = video,
            localization = Localization("en", "US"),
            audioInitializationData = SabrSlice1ExtraTest.sidx(durationsMs = listOf(5000, 5000)),
            videoInitializationData = SabrSlice1ExtraTest.sidx(durationsMs = listOf(5000, 5000)),
            poToken = null,
        )
        val session = SabrNgSession(spec, null, null, null)
        val entered = CountDownLatch(1)
        val finished = CountDownLatch(1)
        var result: Any? = "sentinel"
        val reader = Thread {
            entered.countDown()
            result = session.getMediaSegment(140, 1, 30_000L)
            finished.countDown()
        }
        reader.start()
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        Thread.sleep(50)
        session.stop()
        assertTrue(finished.await(2, TimeUnit.SECONDS), "getMediaSegment remained blocked after stop()")
        assertNull(result)
    }

    @Test
    fun sabrNgSession_updatePlayheadForSegmentUnblocksPrefetchWindowPast60s() {
        val audio = SabrSlice1ExtraTest.format(140, "audio/mp4")
        val video = SabrSlice1ExtraTest.format(137, "video/mp4; codecs=\"avc1.640028\"")
        // 20 segments of 5s each = 100s total
        val durations = List(20) { 5000 }
        val spec = SabrNgSourceSpec(
            videoId = "vidDl",
            info = SabrSlice1UmpServerTest.configInfo(audio, video),
            audioFormat = audio,
            videoFormat = video,
            localization = Localization("en", "US"),
            audioInitializationData = SabrSlice1ExtraTest.sidx(durationsMs = durations),
            videoInitializationData = SabrSlice1ExtraTest.sidx(durationsMs = durations),
            poToken = null,
        )
        val session = SabrNgSession(spec, null, null, null)
        session.updatePlayheadForSegment(140, 15) // startMs = 70_000
        assertEquals(70_000L, session.currentPlayheadMs())
        assertFalse(session.isBufferedFarAheadOfPlayhead())
        session.stop()
    }

    @Test
    fun subscriptionCategoryDao_replaceCategoryDeduplicatesAndAvoidsCollision() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ctx, SubscriptionDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val subId = db.subscriptionDao().upsert(Subscription(name = "Chan", channelID = "UC1", avatarURL = ""))
            val dao = db.subscriptionCategoryDao()
            dao.replaceCategory(null, "Tech", listOf(subId, subId))
            assertEquals(1, dao.getAllFlow().first().size)
            // Replacing with existing target name must not duplicate rows
            dao.replaceCategory("Other", "Tech", listOf(subId))
            assertEquals(1, dao.getAllFlow().first().count { it.category == "Tech" })
        } finally {
            db.close()
        }
    }
}
