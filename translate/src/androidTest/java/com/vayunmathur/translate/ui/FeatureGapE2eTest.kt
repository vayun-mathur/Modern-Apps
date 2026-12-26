package com.vayunmathur.translate.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.translate.domain.Languages
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Secondary routes and exported intent E2E tests:
 * - Camera route permission-denied gate and granted overlay (Pause/Play,
 *   Flash off/on, missing-model banner, bottom-dock language picker, Back).
 * - Image route via `"Photos"` toolbar action (external picker or honest
 *   unavailable snackbar) and rejected `ACTION_SEND` unreadable `content://`
 *   image intent.
 * - Exported `ACTION_PROCESS_TEXT` cold delivery (with NUL stripping), warm
 *   `onNewIntent` delivery resetting from `History`, and blank-text rejection.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    private lateinit var harness: TranslateE2eHarness

    @Before
    fun setUp() {
        harness = TranslateE2eHarness()
        harness.grantAllPermissions()
        harness.prepareGatePass()
        harness.resetLanguages()
    }

    @After
    fun tearDown() {
        harness.grantAllPermissions()
        harness.resetLanguages()
        harness.cleanup()
    }

    @Test
    fun cameraRoute_withoutCameraPermission_showsPermissionGateAndBackReturns() {
        harness.revokePermission(Manifest.permission.CAMERA)
        harness.launchMain()
        harness.awaitTextScreen()

        val cameraBtn =
            harness.device.wait(
                Until.findObject(By.desc(TranslateE2eHarness.DESC_CAMERA)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Camera toolbar button missing", cameraBtn)
        harness.clickCenter(cameraBtn)

        assertNotNull(
            "AppPermissionsGate title missing on ungranted Camera route",
            harness.device.wait(
                Until.findObject(By.text(TranslateE2eHarness.PERMISSION_GATE_TITLE)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "Grant button missing on Camera permission gate",
            harness.device.wait(
                Until.findObject(By.text(TranslateE2eHarness.PERMISSION_GRANT)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )

        harness.device.pressBack()
        harness.awaitTextScreen()
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun cameraRoute_withPermission_showsOverlayControlsTogglesAndLanguagePicker() {
        harness.launchMain()
        harness.awaitTextScreen()

        val cameraBtn =
            harness.device.wait(
                Until.findObject(By.desc(TranslateE2eHarness.DESC_CAMERA)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Camera toolbar button missing", cameraBtn)
        harness.clickCenter(cameraBtn)

        // Overlay chrome renders even when CameraX has no frames on a headless emulator.
        val backBtn =
            harness.device.wait(
                Until.findObject(By.desc(TranslateE2eHarness.DESC_BACK)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Camera overlay Back button missing", backBtn)
        val pauseBtn =
            harness.device.wait(
                Until.findObject(By.desc(TranslateE2eHarness.DESC_PAUSE)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Camera overlay Pause button missing", pauseBtn)
        val flashOffBtn =
            harness.device.wait(
                Until.findObject(By.desc(TranslateE2eHarness.DESC_FLASH_OFF)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Camera overlay Flash off button missing", flashOffBtn)

        if (!harness.hasRealModelFiles()) {
            assertNotNull(
                "missing-model camera banner did not appear offline",
                harness.device.wait(
                    Until.findObject(By.text(TranslateE2eHarness.CAMERA_MODEL_MISSING_BANNER)),
                    TranslateE2eHarness.SHORT_TIMEOUT_MS,
                ),
            )
        }

        // Toggle Pause -> Play -> Pause.
        harness.clickCenter(pauseBtn)
        val playBtn =
            harness.device.wait(
                Until.findObject(By.desc(TranslateE2eHarness.DESC_PLAY)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Pause did not toggle to Play", playBtn)
        harness.clickCenter(playBtn)
        assertNotNull(
            "Play did not toggle back to Pause",
            harness.device.wait(
                Until.findObject(By.desc(TranslateE2eHarness.DESC_PAUSE)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )

        // Toggle Flash off -> Flash on -> Flash off.
        harness.clickCenter(flashOffBtn)
        val flashOnBtn =
            harness.device.wait(
                Until.findObject(By.desc(TranslateE2eHarness.DESC_FLASH_ON)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Flash off did not toggle to Flash on", flashOnBtn)
        harness.clickCenter(flashOnBtn)
        assertNotNull(
            "Flash on did not toggle back to Flash off",
            harness.device.wait(
                Until.findObject(By.desc(TranslateE2eHarness.DESC_FLASH_OFF)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )

        // Open target language picker from camera bottom dock and pick German.
        val targetDockBtn =
            harness.device.wait(
                Until.findObject(By.text(SPANISH_NAME)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("target language button missing from camera bottom dock", targetDockBtn)
        harness.clickCenter(targetDockBtn)
        assertNotNull(
            "language picker did not open from camera dock",
            harness.device.wait(
                Until.findObject(By.clazz(TranslateE2eHarness.EDIT_TEXT_CLASS)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )
        harness.typeInPickerSearch(GERMAN.englishName)
        val germanRow = harness.waitNodeWithLine(GERMAN_NAME)
        assertNotNull("German not found in picker from camera", germanRow)
        harness.clickCenter(germanRow!!)
        assertNotNull(
            "camera bottom dock did not update to German",
            harness.device.wait(
                Until.findObject(By.text(GERMAN_NAME)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )

        // Back button returns to TextTranslateScreen with the new target language.
        val overlayBack =
            harness.device.wait(
                Until.findObject(By.desc(TranslateE2eHarness.DESC_BACK)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Camera overlay Back button missing after picker return", overlayBack)
        harness.clickCenter(overlayBack)
        harness.awaitTextScreen()
        harness.assertLanguageBarBecomes(AUTO_NAME, GERMAN_NAME)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun imageRoute_photosPickerOrHonestUnavailable_andRejectedSharedImage() {
        harness.launchMain()
        harness.awaitTextScreen()

        // IconPhotoLibrary contentDescription is "Photos" (not "Image").
        val photosBtn =
            harness.device.wait(
                Until.findObject(By.desc(TranslateE2eHarness.DESC_PHOTOS)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            )
        assertNotNull("Photos toolbar button missing", photosBtn)
        harness.clickCenter(photosBtn)

        val pickerOutcome =
            harness.waitUntil(TranslateE2eHarness.SHORT_TIMEOUT_MS) {
                when {
                    harness.device.currentPackageName != harness.packageName -> "external_picker"
                    harness.device.findObject(By.text(TranslateE2eHarness.NO_IMAGE_PICKER)) != null -> "unavailable"
                    else -> null
                }
            }
        assertNotNull("tapping Photos neither opened a system picker nor showed unavailable feedback", pickerOutcome)
        if (harness.device.currentPackageName != harness.packageName) {
            harness.device.pressBack()
            harness.awaitTextScreen()
        }

        // Exported ACTION_SEND with an unreadable content:// image URI is rejected gracefully.
        val badImageIntent =
            Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, Uri.parse(UNREADABLE_CONTENT_URI))
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        harness.launchIntent(badImageIntent)
        harness.awaitTextScreen()
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun processTextIntent_coldWarmAndBlankDelivery() {
        // Cold launch with ACTION_PROCESS_TEXT strips NUL bytes and populates the input field.
        val coldIntent =
            Intent(Intent.ACTION_PROCESS_TEXT).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_PROCESS_TEXT, PROCESS_TEXT_COLD_RAW)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        harness.launchIntent(coldIntent)
        harness.awaitTextScreen()
        assertNotNull(
            "sanitized cold ACTION_PROCESS_TEXT did not populate input field",
            harness.device.wait(
                Until.findObject(By.text(PROCESS_TEXT_COLD_CLEAN)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "Clear button missing after ACTION_PROCESS_TEXT prefill",
            harness.device.findObject(By.desc(TranslateE2eHarness.DESC_CLEAR)),
        )

        // Navigate away to History, then deliver a warm ACTION_PROCESS_TEXT via onNewIntent.
        val historyBtn = harness.device.findObject(By.desc(TranslateE2eHarness.DESC_HISTORY))
        assertNotNull("History toolbar button missing", historyBtn)
        harness.clickCenter(historyBtn)
        assertNotNull(
            "History screen did not open before warm intent",
            harness.device.wait(
                Until.findObject(By.text(TranslateE2eHarness.HISTORY)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )

        val warmIntent =
            Intent(Intent.ACTION_PROCESS_TEXT).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_PROCESS_TEXT, PROCESS_TEXT_WARM)
                addFlags(
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_NEW_TASK,
                )
            }
        harness.launchIntent(warmIntent)
        harness.awaitTextScreen()
        assertNotNull(
            "warm ACTION_PROCESS_TEXT did not reset back to Text screen with updated text",
            harness.device.wait(
                Until.findObject(By.text(PROCESS_TEXT_WARM)),
                TranslateE2eHarness.SHORT_TIMEOUT_MS,
            ),
        )

        // Blank ACTION_PROCESS_TEXT is ignored and leaves the input empty.
        val blankIntent =
            Intent(Intent.ACTION_PROCESS_TEXT).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_PROCESS_TEXT, "   \u0000  ")
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        harness.launchIntent(blankIntent)
        harness.awaitTextScreen()
        assertNull(
            "blank ACTION_PROCESS_TEXT should leave input empty (no Clear button)",
            harness.device.findObject(By.desc(TranslateE2eHarness.DESC_CLEAR)),
        )
        assertTrue(
            "app left foreground after process-text tests",
            harness.device.currentPackageName == harness.packageName,
        )
    }

    private companion object {
        private val GERMAN = Languages.byCode("de")
        private val AUTO_NAME = Languages.AUTO.nativeName
        private val SPANISH_NAME = Languages.displayName(TranslateE2eHarness.DEFAULT_TARGET_CODE)
        private val GERMAN_NAME = GERMAN.nativeName

        private const val UNREADABLE_CONTENT_URI = "content://com.vayunmathur.translate.e2e.missing/unreadable.png"
        private const val PROCESS_TEXT_COLD_RAW = "Process\u0000 text E2E"
        private const val PROCESS_TEXT_COLD_CLEAN = "Process text E2E"
        private const val PROCESS_TEXT_WARM = "Warm process text E2E"
    }
}
