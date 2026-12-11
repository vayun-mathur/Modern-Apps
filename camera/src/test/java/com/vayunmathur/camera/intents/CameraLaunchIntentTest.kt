package com.vayunmathur.camera.intents

import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Validation contract tests for [CameraLaunchIntent]. */
@RunWith(RobolectricTestRunner::class)
class CameraLaunchIntentTest {
    private val ownPkg = "com.vayunmathur.camera"

    @Test
    fun acceptsExternalContentUri() {
        assertNull(CameraLaunchIntent.validateOutputUri("content", "com.example.provider", ownPkg))
        assertNull(CameraLaunchIntent.validateOutputUri("CONTENT", "media", ownPkg))
    }

    @Test
    fun rejectsFileAndNonContentSchemes() {
        assertNotNull(CameraLaunchIntent.validateOutputUri("file", "", ownPkg))
        assertNotNull(CameraLaunchIntent.validateOutputUri("android.resource", "com.example", ownPkg))
        assertNotNull(CameraLaunchIntent.validateOutputUri(null, "com.example", ownPkg))
    }

    @Test
    fun rejectsOwnAuthorityAndBlankAuthority() {
        assertNotNull(CameraLaunchIntent.validateOutputUri("content", ownPkg, ownPkg))
        assertNotNull(CameraLaunchIntent.validateOutputUri("content", "$ownPkg.fileprovider", ownPkg))
        assertNotNull(CameraLaunchIntent.validateOutputUri("content", "", ownPkg))
        assertNotNull(CameraLaunchIntent.validateOutputUri("content", null, ownPkg))
    }

    @Test
    fun parsesImageCaptureWithValidAndInvalidOutputUris() {
        val noOutput = CameraLaunchIntent.parse(Intent(MediaStore.ACTION_IMAGE_CAPTURE), ownPkg)
        assertEquals(CameraLaunchRequest.ImageCapture(null), noOutput)

        val validUri = Uri.parse("content://com.caller.app.files/photo.jpg")
        val validIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, validUri)
        assertEquals(CameraLaunchRequest.ImageCapture(validUri), CameraLaunchIntent.parse(validIntent, ownPkg))

        val fileUri = Uri.parse("file:///data/data/$ownPkg/files/datastore_default.preferences_pb")
        val fileIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, fileUri)
        assertIs<CameraLaunchRequest.InvalidOutputUri>(CameraLaunchIntent.parse(fileIntent, ownPkg))

        val selfUri = Uri.parse("content://$ownPkg.provider/private")
        val selfIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, selfUri)
        assertIs<CameraLaunchRequest.InvalidOutputUri>(CameraLaunchIntent.parse(selfIntent, ownPkg))
    }

    @Test
    fun parsesVideoCaptureAndSecureCameraIntents() {
        val validUri = Uri.parse("content://com.caller.app.files/clip.mp4")
        val videoIntent = Intent(MediaStore.ACTION_VIDEO_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, validUri)
        assertEquals(CameraLaunchRequest.VideoCapture(validUri), CameraLaunchIntent.parse(videoIntent, ownPkg))

        val badVideoIntent =
            Intent(MediaStore.ACTION_VIDEO_CAPTURE)
                .putExtra(MediaStore.EXTRA_OUTPUT, Uri.parse("file:///tmp/evil.mp4"))
        assertIs<CameraLaunchRequest.InvalidOutputUri>(CameraLaunchIntent.parse(badVideoIntent, ownPkg))

        val secure =
            CameraLaunchIntent.parse(
                Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE),
                ownPkg,
            )
        assertEquals(CameraLaunchRequest.SecureCamera, secure)

        assertEquals(CameraLaunchRequest.Normal, CameraLaunchIntent.parse(Intent(Intent.ACTION_MAIN), ownPkg))
        assertEquals(CameraLaunchRequest.Normal, CameraLaunchIntent.parse(null, ownPkg))
    }
}
