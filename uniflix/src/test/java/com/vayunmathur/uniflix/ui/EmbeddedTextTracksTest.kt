package com.vayunmathur.uniflix.ui

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import com.vayunmathur.uniflix.domain.SubtitleTrack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Embedded (in-manifest) caption tracks: with no sidecars the text track type
 * must stay enabled so DASH captions can be chosen, Off must not auto-enable
 * anything, and a sidecar choice must still win when sidecars exist.
 */
@RunWith(RobolectricTestRunner::class)
class EmbeddedTextTracksTest {

    private fun params(
        hasSidecars: Boolean,
        sidecar: SubtitleTrack? = null,
        embedded: EmbeddedTextTrack? = null,
        override: TrackSelectionOverride? = null,
    ) = TrackSelectionParameters.Builder()
        .applySubtitleSelection(hasSidecars, sidecar, embedded, override)
        .build()

    @Test fun noSidecars_noChoice_textStaysEnabledButNothingAutoEnabled() {
        val p = params(hasSidecars = false)
        assertFalse(C.TRACK_TYPE_TEXT in p.disabledTrackTypes)
        assertFalse(p.selectTextByDefault)
        assertTrue(p.overrides.isEmpty())
        assertTrue(p.preferredTextLanguages.isEmpty())
    }

    @Test fun sidecarsPresent_noChoice_textDisabledAsBefore() {
        val p = params(hasSidecars = true)
        assertTrue(C.TRACK_TYPE_TEXT in p.disabledTrackTypes)
    }

    @Test fun embeddedChoice_enablesTextWithExactOverride() {
        val group = TrackGroup(
            Format.Builder().setId("t1").setSampleMimeType(MimeTypes.TEXT_VTT)
                .setLanguage("en").setLabel("English").build(),
        )
        val track = EmbeddedTextTrack("0:0:t1", "English (en)", "en", "English", 0, 0)
        val p = params(
            hasSidecars = false,
            embedded = track,
            override = TrackSelectionOverride(group, 0),
        )
        assertFalse(C.TRACK_TYPE_TEXT in p.disabledTrackTypes)
        assertEquals(listOf(track.language), p.preferredTextLanguages)
        assertEquals(1, p.overrides.size)
        assertEquals(listOf(0), p.overrides.values.first().trackIndices)
    }

    @Test fun sidecarChoiceWinsOverEmbedded() {
        val group = TrackGroup(
            Format.Builder().setId("t1").setSampleMimeType(MimeTypes.TEXT_VTT)
                .setLanguage("fr").build(),
        )
        val embedded = EmbeddedTextTrack("0:0:t1", "fr", "fr", "", 0, 0)
        val p = params(
            hasSidecars = true,
            sidecar = SubtitleTrack("es", "Spanish", "https://x/es.vtt"),
            embedded = embedded,
            override = TrackSelectionOverride(group, 0),
        )
        assertFalse(C.TRACK_TYPE_TEXT in p.disabledTrackTypes)
        assertEquals(listOf("es"), p.preferredTextLanguages)
        assertTrue(p.overrides.isEmpty())
    }

    @Test fun embeddedTracks_surfaceLabelAndLanguageAndIgnoreVideo() {
        val textGroup = TrackGroup(
            Format.Builder().setId("en-cc").setSampleMimeType(MimeTypes.TEXT_VTT)
                .setLanguage("en").setLabel("English CC").build(),
            Format.Builder().setId("es").setSampleMimeType(MimeTypes.APPLICATION_TTML)
                .setLanguage("es").build(),
        )
        val videoGroup = TrackGroup(
            Format.Builder().setId("v1").setSampleMimeType(MimeTypes.VIDEO_H264)
                .setWidth(1920).setHeight(1080).build(),
        )
        val tracks = Tracks(
            listOf(
                Tracks.Group(
                    videoGroup, false,
                    intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false),
                ),
                Tracks.Group(
                    textGroup, false,
                    intArrayOf(C.FORMAT_HANDLED, C.FORMAT_HANDLED),
                    booleanArrayOf(false, false),
                ),
            ),
        )
        val embedded = embeddedTextTracks(tracks)
        assertEquals(2, embedded.size)
        assertEquals("English CC (en)", embedded[0].displayName)
        assertEquals("en", embedded[0].language)
        assertEquals(1, embedded[0].groupIndex)
        assertEquals(0, embedded[0].trackIndex)
        assertEquals("es", embedded[1].displayName)
        assertEquals(1, embedded[1].trackIndex)
    }

    @Test fun displayNameFallsBackToLanguageThenCaptionOrdinal() {
        assertEquals("English (en)", embeddedTextTrackDisplayName("English", "en", 1))
        assertEquals("en", embeddedTextTrackDisplayName(null, "en", 1))
        assertEquals("English", embeddedTextTrackDisplayName("English", "English", 1))
        assertEquals("Caption 3", embeddedTextTrackDisplayName(" ", null, 3))
    }
}
