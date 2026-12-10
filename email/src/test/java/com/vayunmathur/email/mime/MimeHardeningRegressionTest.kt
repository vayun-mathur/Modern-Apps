package com.vayunmathur.email.mime

import android.app.Application
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.email.network.imap.MimeParser
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Regression tests for MIME decoding, boundary framing, RFC 2047/2231, and CID/filename path traversal. */
@RunWith(RobolectricTestRunner::class)
class MimeHardeningRegressionTest {

    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `extractCidMap cannot escape cache directory via traversal cid or dotdot filename`() {
        val png = Base64.encodeToString("DATA".toByteArray(), Base64.NO_WRAP)
        val raw = "Content-Type: image/png\r\n" +
            "Content-Id: <../../../escaped_meta>\r\n" +
            "Content-Disposition: inline; filename=\"..\"\r\n" +
            "Content-Transfer-Encoding: base64\r\n\r\n$png"
        val uid = 777L
        val cidDir = File(context.cacheDir, "cid/$uid")
        cidDir.deleteRecursively()
        val escapedMeta = File(context.cacheDir, "escaped_meta.meta")
        escapedMeta.delete()

        val map = MimeParser.extractCidMap(context, raw.toByteArray(Charsets.UTF_8), uid)
        assertFalse(escapedMeta.exists(), "traversal Content-Id must not write outside cid dir")
        val target = map["../../../escaped_meta"]
        assertTrue(target != null && target.parentFile?.canonicalFile == cidDir.canonicalFile)
    }

    @Test
    fun `sanitizeFilename neutralizes dot segments and control characters`() {
        assertEquals("attachment", MimeParser.sanitizeFilename(".."))
        assertEquals("attachment", MimeParser.sanitizeFilename("."))
        assertEquals("attachment", MimeParser.sanitizeFilename("dir/.."))
        assertEquals("report.pdf", MimeParser.sanitizeFilename("report\u0000.pdf"))
    }

    @Test
    fun `lf header separator is chosen before crlfcrlf appearing later in body`() {
        val raw = "Subject: LF Mail\nContent-Type: text/plain\n\nFirst para\r\n\r\nSecond para"
        val part = MimeParser.parsePart(raw.toByteArray(Charsets.UTF_8), "")
        assertEquals("LF Mail", part.headers["subject"])
        assertEquals("First para\r\n\r\nSecond para", part.bodyText)
    }

    @Test
    fun `rfc2231 handles overflowing segment index and escaped quotes in header params`() {
        val ct = MimeParser.parseContentType(
            "application/pdf; filename*99999999999999999=bad.pdf; name=\"my \\\"quoted\\\".pdf\"",
        )
        assertEquals("my \"quoted\".pdf", ct.params["name"])
    }

    @Test
    fun `splitMultipart ignores prefix-matching nested boundaries and mid-line markers`() {
        val body = "--part1\r\n" +
            "Content-Type: multipart/alternative; boundary=\"part1_inner\"\r\n\r\n" +
            "--part1_inner\r\n" +
            "Content-Type: text/plain\r\n\r\n" +
            "inline mention --part1 inside text\r\n" +
            "--part1_inner--\r\n" +
            "--part1--\r\n"
        val parts = MimeParser.splitMultipart(body.toByteArray(Charsets.ISO_8859_1), "part1")
        assertEquals(1, parts.size, "nested --part1_inner must not split outer --part1")
        val parsed = MimeParser.parsePart(parts.single(), "0")
        assertEquals(1, parsed.children.size)
        assertEquals("inline mention --part1 inside text", parsed.children.single().bodyText)
    }

    @Test
    fun `decodeHeader removes linear whitespace between adjacent RFC 2047 words`() {
        val w1 = Base64.encodeToString("Hello".toByteArray(), Base64.NO_WRAP)
        val w2 = Base64.encodeToString("World".toByteArray(), Base64.NO_WRAP)
        assertEquals("HelloWorld", MimeParser.decodeHeader("=?UTF-8?B?$w1?= =?UTF-8?B?$w2?="))
        assertEquals("abc", MimeParser.decodeHeader("=?UTF-8?Q?a?= =?UTF-8?Q?b?= =?UTF-8?Q?c?="))
    }

    @Test
    fun `quoted printable does not interpret signed hex prefixes as escapes`() {
        val decoded = String(MimeParser.decodeQuotedPrintable("=+A =-1 =41".toByteArray()), Charsets.UTF_8)
        assertEquals("=+A =-1 A", decoded)
    }

    @Test
    fun `parseDateToMillis parses ISO-8601 Z timestamps in UTC`() {
        val zMillis = MimeParser.parseDateToMillis("2026-10-21T18:24:12Z")
        val offsetMillis = MimeParser.parseDateToMillis("2026-10-21T18:24:12+0000")
        assertEquals(offsetMillis, zMillis)
    }

    @Test
    fun `parsePart caps deeply nested multipart recursion`() {
        val depth = 60
        var payload = "Content-Type: text/plain\r\n\r\ndeep"
        for (i in depth downTo 1) {
            val b = "b$i"
            payload = "Content-Type: multipart/mixed; boundary=$b\r\n\r\n--$b\r\n$payload\r\n--$b--\r\n"
        }
        val root = MimeParser.parsePart(payload.toByteArray(Charsets.UTF_8), "")
        assertTrue(root.contentType.isMultipart)
    }
}
