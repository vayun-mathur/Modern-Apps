package com.vayunmathur.watch.wear.intents

import android.content.Intent
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.mediacontrols.MediaOpKind
import com.vayunmathur.library.wearlink.watchfaces.PickerCandidate
import com.vayunmathur.library.wearlink.watchfaces.WearWatchFacesProtocol
import com.vayunmathur.watch.wear.platform.FacePickerOpener
import com.vayunmathur.watch.wear.platform.MediaControlReceiver
import com.vayunmathur.watch.wear.ui.FacePickerActivity
import com.vayunmathur.watch.wear.ui.WearMainActivity
import com.vayunmathur.watch.wear.ui.WearRoute
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class WatchWearEntryIntentsTest {
    private fun moduleFile(path: String): File {
        val direct = File(path)
        if (direct.exists()) return direct
        return File("watch-wear/$path")
    }

    @Test
    fun `parseMainLaunch handles valid, missing, and mistyped extras safely`() {
        assertEquals(WearRoute.Status, WatchWearEntryIntents.parseMainLaunch(null))
        assertEquals(WearRoute.Status, WatchWearEntryIntents.parseMainLaunch(Intent()))
        assertEquals(
            WearRoute.Status,
            WatchWearEntryIntents.parseMainLaunch(
                Intent().putExtra(WearMainActivity.EXTRA_SHOW_FACES, false),
            ),
        )
        assertEquals(
            WearRoute.Faces,
            WatchWearEntryIntents.parseMainLaunch(
                Intent().putExtra(WearMainActivity.EXTRA_SHOW_FACES, true),
            ),
        )
        assertEquals(
            WearRoute.Status,
            WatchWearEntryIntents.parseMainLaunch(
                Intent().putExtra(WearMainActivity.EXTRA_SHOW_FACES, "not-a-boolean"),
            ),
        )
    }

    @Test
    fun `isBootOrReplaceIntent accepts only boot and package replacement broadcasts`() {
        assertTrue(WatchWearEntryIntents.isBootOrReplaceIntent(Intent(Intent.ACTION_BOOT_COMPLETED)))
        assertTrue(WatchWearEntryIntents.isBootOrReplaceIntent(Intent(Intent.ACTION_MY_PACKAGE_REPLACED)))
        assertFalse(WatchWearEntryIntents.isBootOrReplaceIntent(Intent("com.example.SPOOF")))
        assertFalse(WatchWearEntryIntents.isBootOrReplaceIntent(null))
    }

    @Test
    fun `parseMediaControlOp maps known actions and rejects unknown actions`() {
        assertEquals(
            MediaOpKind.PLAY_PAUSE,
            WatchWearEntryIntents.parseMediaControlOp(Intent(MediaControlReceiver.ACTION_PLAY_PAUSE))?.kind,
        )
        assertEquals(
            MediaOpKind.SKIP_NEXT,
            WatchWearEntryIntents.parseMediaControlOp(Intent(MediaControlReceiver.ACTION_NEXT))?.kind,
        )
        assertEquals(
            MediaOpKind.SKIP_PREVIOUS,
            WatchWearEntryIntents.parseMediaControlOp(Intent(MediaControlReceiver.ACTION_PREVIOUS))?.kind,
        )
        assertNull(WatchWearEntryIntents.parseMediaControlOp(Intent("com.example.UNKNOWN")))
        assertNull(WatchWearEntryIntents.parseMediaControlOp(null))
    }

    @Test
    fun `parseFacePickerComponent accepts valid flattened component and rejects malformed input`() {
        val valid = "com.vayunmathur.watch/com.vayunmathur.watch.wear.service.AnalogWatchFaceService"
        assertEquals(
            valid,
            WatchWearEntryIntents.parseFacePickerComponent(
                Intent().putExtra(FacePickerActivity.EXTRA_COMPONENT, "  $valid  "),
            ),
        )
        assertEquals(
            "",
            WatchWearEntryIntents.parseFacePickerComponent(
                Intent().putExtra(FacePickerActivity.EXTRA_COMPONENT, "not-a-component"),
            ),
        )
        assertEquals(
            "",
            WatchWearEntryIntents.parseFacePickerComponent(
                Intent().putExtra(FacePickerActivity.EXTRA_COMPONENT, 42),
            ),
        )
        assertEquals("", WatchWearEntryIntents.parseFacePickerComponent(null))
    }

    @Test
    fun `conduit and media controls entry validators reject unexpected actions`() {
        assertTrue(WatchWearEntryIntents.isSupportedConduitIntent(null))
        assertTrue(WatchWearEntryIntents.isSupportedConduitIntent(Intent()))
        assertTrue(WatchWearEntryIntents.isSupportedConduitIntent(Intent(ConduitProtocol.ACTION)))
        assertFalse(WatchWearEntryIntents.isSupportedConduitIntent(Intent("com.example.UNEXPECTED")))

        assertTrue(WatchWearEntryIntents.isSupportedMediaControlsIntent(null))
        assertTrue(WatchWearEntryIntents.isSupportedMediaControlsIntent(Intent()))
        assertTrue(WatchWearEntryIntents.isSupportedMediaControlsIntent(Intent(Intent.ACTION_MAIN)))
        assertTrue(
            WatchWearEntryIntents.isSupportedMediaControlsIntent(
                Intent(WatchWearEntryIntents.ACTION_MEDIA_CONTROLS),
            ),
        )
        assertFalse(WatchWearEntryIntents.isSupportedMediaControlsIntent(Intent("com.example.UNEXPECTED")))
    }

    @Test
    fun `FacePickerOpener builds explicit sysui component and leaves invalid explicit null`() {
        val good =
            FacePickerOpener.intentFor(
                PickerCandidate(
                    action = WearWatchFacesProtocol.ACTION_CHANGE_LIVE_WALLPAPER,
                    componentExtra = "com.vayunmathur.watch/.service.AnalogWatchFaceService",
                    explicitComponent = WearWatchFacesProtocol.SYSTEM_PICKER_COMPONENT,
                ),
            )
        assertEquals(WearWatchFacesProtocol.SYSTEM_PICKER_PACKAGE, good.component?.packageName)
        assertEquals(WearWatchFacesProtocol.SYSTEM_PICKER_ACTIVITY, good.component?.className)

        val bad =
            FacePickerOpener.intentFor(
                PickerCandidate(
                    action = WearWatchFacesProtocol.ACTION_CHANGE_LIVE_WALLPAPER,
                    componentExtra = null,
                    explicitComponent = "malformed-without-slash",
                ),
            )
        assertNull(bad.component)
    }

    @Test
    fun `manifest enforces deny-all backup and API 31 data extraction rules`() {
        val manifest = moduleFile("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("""android:allowBackup="false""""))
        assertTrue(manifest.contains("""android:dataExtractionRules="@xml/data_extraction_rules""""))

        val rules = moduleFile("src/main/res/xml/data_extraction_rules.xml").readText()
        assertTrue(rules.contains("<cloud-backup>"))
        assertTrue(rules.contains("<device-transfer>"))
        for (domain in listOf("root", "file", "database", "sharedpref", "external")) {
            val expected = """<exclude domain="$domain" path="." />"""
            assertEquals(2, rules.split(expected).size - 1, "Expected $domain excluded in both sections")
        }
    }
}
