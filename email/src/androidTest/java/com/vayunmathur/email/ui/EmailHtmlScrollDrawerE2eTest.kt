package com.vayunmathur.email.ui

import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.email.data.EmailFolder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression E2E test for GitHub issue #1050: angled vertical thumb scrolls
 * inside a long HTML email on `Route.MessageThread` must scroll the email body
 * smoothly without opening the navigation drawer.
 */
@RunWith(AndroidJUnit4::class)
class EmailHtmlScrollDrawerE2eTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName

    @Before
    fun setUp() {
        EmailTestHarness.grantAllRequestedPermissions(instrumentation, targetContext)
        EmailTestHarness.resetAppState(targetContext)
    }

    @After
    fun tearDown() {
        EmailTestHarness.resetAppState(targetContext)
    }

    @Test
    fun angledThumbScroll_inLongHtmlEmail_scrollsWithoutOpeningDrawer() {
        EmailTestHarness.seedDeadAccount(targetContext, ACCOUNT_EMAIL)
        EmailTestHarness.seedDeadAccount(targetContext, SECONDARY_ACCOUNT_EMAIL)
        EmailTestHarness.seedFolders(
            targetContext,
            listOf(
                EmailFolder(ACCOUNT_EMAIL, EmailTestHarness.INBOX_FOLDER, EmailTestHarness.INBOX_FOLDER),
                EmailFolder(ACCOUNT_EMAIL, "Sent", "Sent"),
                EmailFolder(ACCOUNT_EMAIL, "Archive", "Archive"),
            ),
        )
        EmailTestHarness.seedMessages(
            targetContext,
            listOf(
                EmailTestHarness.deadMessage(
                    accountEmail = ACCOUNT_EMAIL,
                    uid = 1050L,
                    subject = NEWSLETTER_SUBJECT,
                    from = "Design Weekly <digest@example.com>",
                    body = buildLongNewsletterHtml(),
                    isHtml = true,
                    isRead = false,
                ),
            ),
        )

        EmailTestHarness.launchToInbox(device, targetContext, expectedTitle = EmailTestHarness.INBOX_FOLDER)
        val row = device.wait(Until.findObject(By.text(NEWSLETTER_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS)
        assertNotNull("HTML newsletter row missing in inbox", row)
        EmailTestHarness.clickCenter(device, row!!)

        // Wait for Route.MessageThread and its internal WebView to render Section 1.
        assertNotNull(
            "Thread subject missing on MessageThread",
            device.wait(Until.findObject(By.text(NEWSLETTER_SUBJECT)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "HTML WebView never appeared on MessageThread",
            device.wait(Until.findObject(By.clazz(WEBVIEW_CLASS)), EmailTestHarness.CONTENT_TIMEOUT_MS),
        )
        SystemClock.sleep(WEBVIEW_SETTLE_MS)

        sendPhase("READY_TO_SCROLL")
        SystemClock.sleep(500L)

        val width = device.displayWidth
        val height = device.displayHeight
        val initialScrollY = readWebViewScrollY()

        // Four deterministic angled thumb-scroll drags (natural ~16-20 deg right-hand thumb arc,
        // strongly vertical-dominant with |dy| ~= 2.7x-3.5x |dx|).
        val drags =
            listOf(
                intArrayOf(
                    (width * 0.24f).toInt(),
                    (height * 0.74f).toInt(),
                    (width * 0.52f).toInt(),
                    (height * 0.30f).toInt(),
                ),
                intArrayOf(
                    (width * 0.22f).toInt(),
                    (height * 0.72f).toInt(),
                    (width * 0.54f).toInt(),
                    (height * 0.28f).toInt(),
                ),
                intArrayOf(
                    (width * 0.24f).toInt(),
                    (height * 0.70f).toInt(),
                    (width * 0.56f).toInt(),
                    (height * 0.28f).toInt(),
                ),
                intArrayOf(
                    (width * 0.22f).toInt(),
                    (height * 0.72f).toInt(),
                    (width * 0.58f).toInt(),
                    (height * 0.28f).toInt(),
                ),
            )

        for (drag in drags) {
            device.swipe(drag[0], drag[1], drag[2], drag[3], THUMB_DRAG_STEPS)
            SystemClock.sleep(BETWEEN_DRAGS_MS)
        }

        SystemClock.sleep(POST_SCROLL_SETTLE_MS)
        sendPhase("AFTER_SCROLL")
        SystemClock.sleep(CAPTURE_HOLD_MS)

        EmailTestHarness.clearA11yCache()
        assertNull(
            "Navigation drawer unexpectedly opened while scrolling a long HTML email (#1050)",
            device.findObject(By.text(EmailTestHarness.ALL_ACCOUNTS_LABEL)),
        )
        assertNotNull(
            "Thread subject disappeared after scrolling",
            device.findObject(By.text(NEWSLETTER_SUBJECT)),
        )
        val finalScrollY = readWebViewScrollY()
        assertTrue(
            "HTML email WebView did not scroll down (initial=$initialScrollY, final=$finalScrollY)",
            finalScrollY > initialScrollY,
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun sendPhase(phase: String) {
        val bundle = Bundle().apply { putString("phase", phase) }
        instrumentation.sendStatus(0, bundle)
    }

    private fun readWebViewScrollY(): Int {
        var scrollY = -1
        instrumentation.runOnMainSync {
            val resumed = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
            for (activity in resumed) {
                val root = activity.window?.decorView ?: continue
                val webView = findWebView(root)
                if (webView != null) {
                    scrollY = webView.scrollY
                    break
                }
            }
        }
        return scrollY
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findWebView(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private companion object {
        private const val ACCOUNT_EMAIL = "reader.e2e@example.com"
        private const val SECONDARY_ACCOUNT_EMAIL = "work.e2e@example.com"
        private const val NEWSLETTER_SUBJECT = "Weekly Design Digest"
        private const val WEBVIEW_CLASS = "android.webkit.WebView"

        private const val WEBVIEW_SETTLE_MS = 3_500L
        private const val BETWEEN_DRAGS_MS = 700L
        private const val POST_SCROLL_SETTLE_MS = 800L
        private const val CAPTURE_HOLD_MS = 1_500L
        private const val THUMB_DRAG_STEPS = 12

        private val SECTION_COLORS =
            listOf(
                "#D32F2F",
                "#1976D2",
                "#388E3C",
                "#F57C00",
                "#7B1FA2",
                "#0097A7",
                "#C2185B",
                "#303F9F",
                "#00796B",
                "#E64A19",
                "#512DA8",
                "#0288D1",
                "#689F38",
                "#FFA000",
                "#455A64",
            )

        private fun buildLongNewsletterHtml(): String {
            val sections =
                (1..SECTION_COLORS.size).joinToString(separator = "\n") { index ->
                    val color = SECTION_COLORS[index - 1]
                    """
                    <div style="margin: 14px 0; border-radius: 12px; overflow: hidden; border: 2px solid $color; background: #FFFFFF;">
                      <div style="background: $color; color: #FFFFFF; padding: 14px 16px; font-size: 22px; font-weight: 700; font-family: sans-serif;">
                        Section $index — Featured Story #$index
                      </div>
                      <div style="padding: 14px 16px; color: #222222; font-size: 16px; line-height: 1.5; font-family: sans-serif;">
                        <p style="margin: 0 0 10px 0;">
                          This is colorful newsletter block <strong>Section $index</strong> of 15.
                          Long HTML newsletters with rich multi-section cards must scroll smoothly
                          vertically without the navigation sidebar stealing diagonal thumb drags.
                        </p>
                        <p style="margin: 0; color: #555555;">
                          Highlights for Section $index: layout ergonomics, touch slop handling,
                          and uninterrupted reading across tall screens.
                        </p>
                      </div>
                    </div>
                    """.trimIndent()
                }
            return """
                <!DOCTYPE html>
                <html>
                  <body style="margin: 0; padding: 12px; background: #F5F7FA;">
                    <div style="background: #1A237E; color: #FFFFFF; padding: 18px 16px; border-radius: 12px; font-family: sans-serif; margin-bottom: 14px;">
                      <div style="font-size: 24px; font-weight: 800;">Weekly Design Digest</div>
                      <div style="font-size: 14px; opacity: 0.9; margin-top: 4px;">15-Section Long HTML Issue</div>
                    </div>
                    $sections
                  </body>
                </html>
                """.trimIndent()
        }
    }
}
