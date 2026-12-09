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
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Audio picker model, language matching and persisted-language defaults. */
@RunWith(RobolectricTestRunner::class)
class AudioTracksTest {

    private fun tracksOf(vararg groups: TrackGroup): Tracks = Tracks(
        groups.map { group ->
            Tracks.Group(
                group, false,
                IntArray(group.length) { C.FORMAT_HANDLED },
                BooleanArray(group.length),
            )
        },
    )

    @Test fun audioTracksSurfaceLabelAndLanguageAndIgnoreVideo() {
        val audioGroup = TrackGroup(
            Format.Builder().setId("a-en").setSampleMimeType(MimeTypes.AUDIO_AAC)
                .setLanguage("en").setLabel("English").build(),
            Format.Builder().setId("a-es").setSampleMimeType(MimeTypes.AUDIO_AAC)
                .setLanguage("es").build(),
        )
        val videoGroup = TrackGroup(
            Format.Builder().setId("v1").setSampleMimeType(MimeTypes.VIDEO_H264)
                .setWidth(1920).setHeight(1080).build(),
        )
        val audio = audioTracks(tracksOf(videoGroup, audioGroup))
        assertEquals(2, audio.size)
        assertEquals("English (en)", audio[0].displayName)
        assertEquals(1, audio[0].groupIndex)
        assertEquals("es", audio[1].language)
    }

    @Test fun audioSelectionPrefersLanguageAndPinsOverride() {
        val group = TrackGroup(
            Format.Builder().setId("a-es").setSampleMimeType(MimeTypes.AUDIO_AAC)
                .setLanguage("es").build(),
        )
        val track = AudioTrackOption("0:0:a-es", "es", "es", "", 0, 0)
        val params = TrackSelectionParameters.Builder()
            .applyAudioSelection(track, TrackSelectionOverride(group, 0))
            .build()
        assertEquals(listOf("es"), params.preferredAudioLanguages)
        assertEquals(1, params.overrides.size)

        val auto = TrackSelectionParameters.Builder().applyAudioSelection(null).build()
        assertTrue(auto.preferredAudioLanguages.isEmpty())
        assertTrue(auto.overrides.isEmpty())
    }

    @Test fun languageMatchingUsesPrimarySubtag() {
        assertTrue(languageMatches("en", "en-US"))
        assertTrue(languageMatches("EN-us", "en"))
        assertEquals(false, languageMatches("en", "es"))
        assertEquals(false, languageMatches(null, "en"))
        assertEquals(false, languageMatches("en", ""))
    }

    @Test fun savedLanguageSelectsMatchingTracksOnly() {
        val sidecars = listOf(
            SubtitleTrack("en", "English", "https://x/en.vtt"),
            SubtitleTrack("fr", "French", "https://x/fr.vtt"),
        )
        assertEquals("fr", subtitleTrackForLanguage(sidecars, "fr-CA")?.language)
        assertNull(subtitleTrackForLanguage(sidecars, "de"))
        assertNull(subtitleTrackForLanguage(sidecars, null))

        val embedded = listOf(EmbeddedTextTrack("0:0:e", "English (en)", "en", "English", 0, 0))
        assertEquals("en", embeddedTrackForLanguage(embedded, "en")?.language)
        assertNull(embeddedTrackForLanguage(embedded, null))

        val audio = listOf(AudioTrackOption("0:0:a", "es", "es", "", 0, 0))
        assertEquals("es", audioTrackForLanguage(audio, "es")?.language)
        assertNull(audioTrackForLanguage(audio, "en"))
    }
}
