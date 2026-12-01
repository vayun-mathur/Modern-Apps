package com.vayunmathur.email.mime

import com.vayunmathur.email.network.imap.MimeParser
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * RFC 2231 parameter encodings: the form MUAs use for non-ASCII and long
 * attachment filenames, where RFC 2047 encoding is not allowed inside a
 * parameter. Before the fix the parser keyed these as `filename*` /
 * `filename*0*`, so [MimeParser.DispositionInfo.filename] found nothing
 * and every such attachment was stored as "unnamed".
 */
class MimeRfc2231Test {

    @Test
    fun `single segment extended filename is charset and percent decoded`() {
        val disp = MimeParser.parseDisposition(
            "attachment; filename*=UTF-8''%E2%82%AC%20rates.pdf",
        )
        assertEquals("€ rates.pdf", disp?.filename)
    }

    @Test
    fun `extended continuations reassemble a split utf8 filename`() {
        val disp = MimeParser.parseDisposition(
            "attachment; filename*0*=UTF-8''%E2%82%AC%20rates; filename*1*=%20final.pdf",
        )
        assertEquals("€ rates final.pdf", disp?.filename)
    }

    @Test
    fun `plain continuations reassemble a long ascii filename`() {
        val disp = MimeParser.parseDisposition(
            "attachment; filename*0=\"quarterly results \"; filename*1=\"2026 final.pdf\"",
        )
        assertEquals("quarterly results 2026 final.pdf", disp?.filename)
    }

    @Test
    fun `extended content type name decodes too`() {
        val ct = MimeParser.parseContentType(
            "application/pdf; name*=UTF-8''caf%C3%A9%20menu.pdf",
        )
        assertEquals("café menu.pdf", ct.params["name"])
    }

    @Test
    fun `plain filename with a literal percent is untouched`() {
        val disp = MimeParser.parseDisposition(
            "attachment; filename=\"100% legit.pdf\"",
        )
        assertEquals("100% legit.pdf", disp?.filename)
    }

    @Test
    fun `parsed attachment carries the decoded rfc2231 filename`() {
        val raw = "Content-Type: multipart/mixed; boundary=m\r\n\r\n" +
            "--m\r\nContent-Type: application/pdf\r\n" +
            "Content-Disposition: attachment; filename*=UTF-8''%E2%82%AC%20rates.pdf\r\n\r\n12345\r\n" +
            "--m--\r\n"
        val root = MimeParser.parsePart(raw.toByteArray(Charsets.UTF_8), "")
        val (_, _, attachments) = MimeParser.collectBodyAndAttachments(root, 7L, "a@b", "INBOX")
        assertEquals(1, attachments.size)
        assertEquals("€ rates.pdf", attachments[0].fileName)
    }
}
