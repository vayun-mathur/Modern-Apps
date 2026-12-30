package com.vayunmathur.library.rageshake

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.style.TextDecoration
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class RageShakeDialogTest {
    @get:Rule
    val rule = createComposeRule()

    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun dialogRendersOnlyClickableUploadLinkWithoutRemovedSections() {
        rule.setContent {
            MaterialTheme {
                RageShakeDialog(onDismiss = {})
            }
        }
        rule.waitForIdle()

        rule.onNodeWithText("Report a problem").assertIsDisplayed()
        rule.onNodeWithText("Upload at git.maproj.org/rageshake").assertIsDisplayed()
        rule.onNodeWithText("What went wrong?").assertIsDisplayed()
        rule.onNodeWithText("Encrypt report").assertIsDisplayed()
        rule.onNode(isToggleable()).assertIsOn()
        rule.onNodeWithText("Attachments").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Add image, video, or audio").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Share").assertIsDisplayed()
        rule.onNodeWithText("Save").assertIsDisplayed()

        // Toggling the Encrypt report row updates the checkbox state.
        rule.onNodeWithText("Encrypt report").performClick()
        rule.waitForIdle()
        rule.onNode(isToggleable()).assertIsOff()

        rule.onNodeWithText("Logs, crashes, and device info", substring = true).assertDoesNotExist()
        rule.onNodeWithText("•", substring = true).assertDoesNotExist()
        rule.onNodeWithText("View contents", substring = true).assertDoesNotExist()
        for (chip in listOf("Crash", "Freeze", "UI", "Sync", "Other")) {
            rule.onNodeWithText(chip).assertDoesNotExist()
        }
    }

    @Test
    fun uploadLinkAnnotationStylesOnlyUrlAndTriggersCallback() {
        var clicks = 0
        val annotated =
            buildUploadLinkText(
                fullText = "Upload at git.maproj.org/rageshake",
                linkText = RageShake.UPLOAD_DISPLAY,
                url = RageShake.UPLOAD_URL,
                linkColor = Color.Blue,
                onOpenUpload = { clicks++ },
            )

        assertEquals("Upload at git.maproj.org/rageshake", annotated.text)
        val links = annotated.getLinkAnnotations(0, annotated.length)
        assertEquals(1, links.size)
        val range = links.single()
        assertEquals("Upload at ".length, range.start)
        assertEquals(annotated.length, range.end)
        val urlLink = range.item as LinkAnnotation.Url
        assertEquals(RageShake.UPLOAD_URL, urlLink.url)
        assertEquals(Color.Blue, urlLink.styles?.style?.color)
        assertEquals(TextDecoration.Underline, urlLink.styles?.style?.textDecoration)

        urlLink.linkInteractionListener?.onClick(urlLink)
        assertEquals(1, clicks)
    }

    @Test
    fun clickingUploadLinkInDialogOpensUploadUrlInBrowser() {
        rule.setContent {
            MaterialTheme {
                RageShakeDialog(onDismiss = {})
            }
        }
        rule.waitForIdle()

        rule.onNodeWithText("Upload at git.maproj.org/rageshake").performClick()
        rule.waitForIdle()

        val launched = Shadows.shadowOf(app).nextStartedActivity
        assertNotNull("Expected clicking upload link to launch browser intent", launched)
        assertEquals(Intent.ACTION_VIEW, launched!!.action)
        assertEquals(Uri.parse(RageShake.UPLOAD_URL), launched.data)
        assertTrue((launched.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }

    @Test
    fun openUploadPageDoesNotCrashWhenNoBrowserIsInstalled() {
        val noBrowserContext =
            object : ContextWrapper(app) {
                override fun startActivity(intent: Intent?) = throw ActivityNotFoundException("No browser installed")
            }

        openUploadPage(noBrowserContext)
    }

    @Test
    fun reportEntriesPreserveFormat2WithCategory() {
        val entries =
            RageShake.reportByteEntries(
                context = app,
                options =
                    RageShakeOptions(
                        description = "something failed",
                        category = RageShakeCategory.CRASH,
                        encryptReport = false,
                    ),
                nowMillis = 1_700_000_000_000L,
            )

        val manifest = entries.getValue("manifest.json").toString(Charsets.UTF_8)
        val description = entries.getValue("description.txt").toString(Charsets.UTF_8)
        assertTrue(manifest.contains("\"format\": \"2\""))
        assertTrue(manifest.contains("\"category\": \"crash\""))
        assertTrue(manifest.contains("\"upload\": \"${RageShake.UPLOAD_URL}\""))
        assertTrue(description.contains("category: crash"))
        assertTrue(description.contains("something failed"))
        assertTrue(entries.containsKey("logs.txt"))
        assertTrue(entries.containsKey("system.json"))
        assertTrue(entries.containsKey("ui_state.json"))
    }
}
