package com.vayunmathur.email.intents

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Pins [EmailIntentContract]: exported URI, header-injection, OAuth, and URL validation. */
@RunWith(RobolectricTestRunner::class)
class EmailIntentContractTest {

    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `rejects file uri pointing inside app private storage`() {
        val privateFile = File(context.filesDir, "secret.eml").apply { writeText("secret") }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.fromFile(privateFile), "message/rfc822")
        }
        assertNull(EmailIntentContract.parseEmlView(context, intent))
    }

    @Test
    fun `rejects content uri from own fileprovider`() {
        val ownUri = "content://${context.packageName}.fileprovider/eml_attachments/a.eml".toUri()
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(ownUri, "message/rfc822")
        }
        assertNull(EmailIntentContract.parseEmlView(context, intent))
    }

    @Test
    fun `strips crlf header injection from mailto and share extras`() {
        val intent = Intent(
            Intent.ACTION_SENDTO,
            "mailto:victim@example.com?subject=Hi%0D%0ABcc:evil@example.com".toUri(),
        ).apply {
            putExtra(Intent.EXTRA_SUBJECT, "Hello\r\nBcc: attacker@example.com")
            putExtra(Intent.EXTRA_TEXT, "Line1\nLine2")
        }
        val parsed = EmailIntentContract.parseDeepLinkOrShare(intent) as? ParsedExternalIntent.ShareCompose
        assertNotNull(parsed)
        assertEquals("victim@example.com", parsed.to)
        assertFalse(parsed.subject.contains('\r'))
        assertFalse(parsed.subject.contains('\n'))
        assertEquals("Line1\nLine2", parsed.body)
    }

    @Test
    fun `oauth redirect requires exact scheme and host`() {
        val valid = Intent(Intent.ACTION_VIEW, "com.vayunmathur.email://oauth?code=123&state=abc".toUri())
        assertNotNull(EmailIntentContract.parseOAuthRedirect(valid))

        val wrongHost = Intent(Intent.ACTION_VIEW, "com.vayunmathur.email://evil?code=123".toUri())
        assertNull(EmailIntentContract.parseOAuthRedirect(wrongHost))

        val wrongScheme = Intent(Intent.ACTION_VIEW, "https://oauth?code=123".toUri())
        assertNull(EmailIntentContract.parseOAuthRedirect(wrongScheme))
    }

    @Test
    fun `safe http url enforces scheme and host`() {
        assertTrue(EmailIntentContract.isSafeHttpUrl("https://example.com/unsub", requireHttps = true))
        assertFalse(EmailIntentContract.isSafeHttpUrl("http://example.com/unsub", requireHttps = true))
        assertTrue(EmailIntentContract.isSafeHttpUrl("http://example.com/unsub", requireHttps = false))
        assertFalse(EmailIntentContract.isSafeHttpUrl("javascript:alert(1)", requireHttps = false))
        assertFalse(EmailIntentContract.isSafeHttpUrl("file:///etc/passwd", requireHttps = false))
    }

    @Test
    fun `search query sanitization strips controls and bounds length`() {
        assertEquals("hello world", EmailIntentContract.sanitizeSearchQuery("  hello\u0000world\r\n "))
        assertEquals("", EmailIntentContract.sanitizeSearchQuery("   \n\t  "))
        assertEquals(256, EmailIntentContract.sanitizeSearchQuery("a".repeat(500)).length)
    }

    @Test
    fun `boot action allowlist rejects unknown actions`() {
        assertTrue(EmailIntentContract.isValidBootAction(Intent.ACTION_BOOT_COMPLETED))
        assertTrue(EmailIntentContract.isValidBootAction(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertFalse(EmailIntentContract.isValidBootAction("com.example.FAKE_BOOT"))
        assertFalse(EmailIntentContract.isValidBootAction(null))
    }
}
