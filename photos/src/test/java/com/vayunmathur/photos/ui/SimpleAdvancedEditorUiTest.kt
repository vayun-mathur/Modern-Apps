package com.vayunmathur.photos.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.photos.R
import com.vayunmathur.photos.data.BitmapReference
import com.vayunmathur.photos.data.EditDocument
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.data.PhotosRepository
import com.vayunmathur.photos.data.VideoData
import com.vayunmathur.photos.data.VideoEditState
import com.vayunmathur.photos.domain.EditorLaunchMode
import com.vayunmathur.photos.domain.SimplePhotoEditState
import com.vayunmathur.photos.domain.SimplePhotoFilterPreset
import com.vayunmathur.photos.domain.SimplePhotoSlider
import com.vayunmathur.photos.domain.VIDEO_TRIM_NUDGE_MS
import com.vayunmathur.photos.domain.VideoCropAspect
import com.vayunmathur.photos.domain.VideoExportResolution
import com.vayunmathur.photos.intents.ValidatedEditRequest
import com.vayunmathur.photos.intents.validateEditIntent
import com.vayunmathur.photos.platform.LayerCompositor
import com.vayunmathur.photos.platform.VideoEditViewModel
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * UI, intent-routing, compositor, and VideoEditViewModel tests for Simple & Advanced
 * photo and video editing modes.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class SimpleAdvancedEditorUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val app: Application
        get() = ApplicationProvider.getApplicationContext<android.content.Context>()
            .applicationContext as Application

    private fun str(id: Int): String = app.getString(id)

    @Test
    fun validateEditIntentRoutesSimpleAndAdvancedModes() {
        val pkg = "com.vayunmathur.photos"
        val simpleInternal = Intent()
            .putExtra("photo_id", 21L)
            .putExtra(EditorLaunchMode.EXTRA_KEY, EditorLaunchMode.Simple.wireValue)
        assertEquals(
            ValidatedEditRequest(21L, null, EditorLaunchMode.Simple),
            validateEditIntent(simpleInternal, pkg),
        )

        val advancedExternal = Intent(Intent.ACTION_EDIT, "content://media/external/video/media/8".toUri())
            .putExtra(EditorLaunchMode.EXTRA_KEY, EditorLaunchMode.Advanced.wireValue)
        assertEquals(
            ValidatedEditRequest(-1L, "content://media/external/video/media/8", EditorLaunchMode.Advanced),
            validateEditIntent(advancedExternal, pkg),
        )

        val defaultExternal = Intent(Intent.ACTION_EDIT, "content://media/external/images/media/3".toUri())
        assertEquals(EditorLaunchMode.Advanced, validateEditIntent(defaultExternal, pkg)?.mode)
    }

    @Test
    fun viewerEditDropdownRoutesSimpleAndAdvancedForVideo() {
        var simpleChosen = false
        var advancedChosen = false
        val videoPhoto = Photo(
            id = 5L,
            name = "clip.mp4",
            uri = "content://media/external/video/media/5",
            date = 1_752_580_800_000L,
            width = 1920,
            height = 1080,
            dateModified = 1_752_580_800L,
            exifSet = true,
            lat = null,
            long = null,
            videoData = VideoData(duration = 12_000L),
            panoData = null,
        )
        rule.setContent {
            PhotoMetadataCard(
                photo = videoPhoto,
                context = app,
                countryName = null,
                fileSize = 8_000_000L,
                pageOffset = 0f,
                onEditPhoto = { advancedChosen = true },
                onEditSimple = { simpleChosen = true },
            )
        }
        rule.onNodeWithContentDescription("Edit").performClick()
        rule.onNodeWithText(str(R.string.action_edit_simple)).assertIsDisplayed().performClick()
        assertTrue(simpleChosen)
        assertFalse(advancedChosen)

        rule.onNodeWithContentDescription("Edit").performClick()
        rule.onNodeWithText(str(R.string.action_edit_advanced)).assertIsDisplayed().performClick()
        assertTrue(advancedChosen)
    }

    @Test
    fun simpleEditPhotoControlsSelectsFilterAndSlider() {
        var chosenFilter: SimplePhotoFilterPreset? = null
        var chosenSlider: SimplePhotoSlider? = null
        rule.setContent {
            SimpleEditPhotoControls(
                state = SimplePhotoEditState(),
                selectedSlider = SimplePhotoSlider.Brightness,
                baseBitmap = null,
                onSelectFilter = { chosenFilter = it },
                onSelectSlider = { chosenSlider = it },
                onSliderChange = {},
            )
        }
        rule.onNodeWithText(str(R.string.simple_filter_vivid)).performClick()
        rule.onNodeWithText(str(R.string.adj_warmth)).performClick()
        assertEquals(SimplePhotoFilterPreset.Vivid, chosenFilter)
        assertEquals(SimplePhotoSlider.Warmth, chosenSlider)
    }

    @Test
    fun simpleEditVideoControlsPlayToggleAndAspectChips() {
        var toggledPlay = false
        var chosenAspect: VideoCropAspect? = null
        rule.setContent {
            SimpleEditVideoControls(
                state = VideoEditState(durationMs = 15_000L, trimStartMs = 2_000L, trimEndMs = 12_000L),
                isPlaying = true,
                positionMs = 5_000L,
                selectedAspect = VideoCropAspect.Free,
                thumbnails = emptyList(),
                onTogglePlay = { toggledPlay = true },
                onTrimCommit = { _, _ -> },
                onSelectAspect = { chosenAspect = it },
            )
        }
        rule.onNodeWithText("0:03 / 0:10").assertIsDisplayed()
        rule.onNodeWithContentDescription(str(R.string.action_play_pause_video)).performClick()
        rule.onNodeWithText("1:1").performClick()
        assertTrue(toggledPlay)
        assertEquals(VideoCropAspect.Square, chosenAspect)
    }

    @Test
    fun videoEditViewModelSpeedResolutionNudgeAspectAndReset() {
        val vm = VideoEditViewModel(app, PhotosRepository.get(app))
        vm.setDuration(10_000L)
        vm.setTrim(1_000L, 8_000L)
        vm.nudgeTrimStart(VIDEO_TRIM_NUDGE_MS)
        vm.nudgeTrimEnd(-VIDEO_TRIM_NUDGE_MS)
        assertEquals(1_100L, vm.state.value.trimStartMs)
        assertEquals(7_900L, vm.state.value.trimEndMs)

        vm.applyCropAspect(VideoCropAspect.Square, 16f / 9f)
        assertTrue(vm.state.value.isCropped)
        vm.applyCropAspect(VideoCropAspect.Free, 16f / 9f)
        assertFalse(vm.state.value.isCropped)
        assertNull(vm.state.value.cropLeft)

        vm.setPlaybackSpeed(1.5f)
        vm.setExportResolution(VideoExportResolution.P1080)
        assertEquals(1.5f, vm.state.value.playbackSpeed)
        assertEquals(VideoExportResolution.P1080, vm.state.value.exportResolution)

        val unmutedExport = vm.buildExportEffects(vm.state.value)
        assertEquals(1, unmutedExport.audioProcessors.size)
        assertEquals(2, unmutedExport.videoEffects.size) // Presentation + SpeedChangeEffect

        val mutedExport = vm.buildExportEffects(vm.state.value.copy(muted = true))
        assertEquals(0, mutedExport.audioProcessors.size)
        assertEquals(2, mutedExport.videoEffects.size)

        vm.resetAll()
        assertEquals(10_000L, vm.state.value.durationMs)
        assertEquals(0L, vm.state.value.trimStartMs)
        assertEquals(10_000L, vm.state.value.trimEndMs)
        assertEquals(1f, vm.state.value.playbackSpeed)
        assertEquals(VideoExportResolution.Original, vm.state.value.exportResolution)
        assertFalse(vm.state.value.hasEdits)
    }

    @Test
    fun layerCompositorHorizontalFlipMirrorsPixels() {
        val bmp = Bitmap.createBitmap(2, 1, Bitmap.Config.ARGB_8888)
        bmp.setPixel(0, 0, 0xFFFF0000.toInt())
        bmp.setPixel(1, 0, 0xFF0000FF.toInt())
        val doc = EditDocument.fromBackground(BitmapReference(bmp), 2, 1).copy(flipHorizontal = true)
        val out = LayerCompositor().composite(doc)
        assertEquals(0xFF0000FF.toInt(), out.getPixel(0, 0))
        assertEquals(0xFFFF0000.toInt(), out.getPixel(1, 0))
    }
}
