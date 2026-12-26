package com.vayunmathur.pdf.ui

/**
 * Deterministic in-memory PDF fixture builders for `:pdf` instrumented E2E tests.
 */
internal object PdfTestFixtures {
    /**
     * Builds a valid 3-page PDF 1.4 document exercising:
     * - Standard-14 fonts (`/Times-Roman`, `/Times-Bold`, `/Helvetica`, `/Helvetica-BoldOblique`, `/Courier`)
     *   resolved through the bundled Liberation substitute fonts (#1018).
     * - `/PageLabels` (`i`, `ii`, `1`) displayed in the floating overlay top bar pill (#1020).
     * - `/Outlines` (3 chapter bookmarks pointing at pages 1, 2, 3) for the outline drawer.
     * - Repeating searchable tokens across pages for in-document search & match navigation.
     */
    fun threePageStandard14PdfBytes(): ByteArray {
        val s1 =
            buildString {
                append("BT /F1 22 Tf 72 720 Td (Chapter One Times Roman Alpha) Tj ")
                append("/F2 16 Tf 0 -32 Td (Bold Serif Sample Keyword) Tj ")
                append("/F3 14 Tf 0 -28 Td (Helvetica Sans Paragraph) Tj ET")
            }
        val s2 =
            buildString {
                append("BT /F3 22 Tf 72 720 Td (Chapter Two Helvetica Beta) Tj ")
                append("/F4 16 Tf 0 -32 Td (Bold Oblique Sample Keyword) Tj ")
                append("/F5 14 Tf 0 -28 Td (Courier Mono Line) Tj ET")
            }
        val s3 =
            buildString {
                append("BT /F1 22 Tf 72 720 Td (Chapter Three Times Gamma) Tj ")
                append("/F5 16 Tf 0 -32 Td (Final Monospace Keyword) Tj ET")
            }
        val objects =
            listOf(
                // 1: Catalog
                "<< /Type /Catalog /Pages 2 0 R /Outlines 13 0 R /PageLabels << /Nums [0 << /S /r >> 2 << /S /D >>] >> >>",
                // 2: Pages
                "<< /Type /Pages /Kids [3 0 R 5 0 R 7 0 R] /Count 3 >>",
                // 3: Page 1
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R " +
                    "/Resources << /Font << /F1 9 0 R /F2 10 0 R /F3 11 0 R /F4 12 0 R /F5 17 0 R >> >> >>",
                // 4: Stream 1
                "<< /Length ${s1.length} >>\nstream\n$s1\nendstream",
                // 5: Page 2
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 6 0 R " +
                    "/Resources << /Font << /F1 9 0 R /F2 10 0 R /F3 11 0 R /F4 12 0 R /F5 17 0 R >> >> >>",
                // 6: Stream 2
                "<< /Length ${s2.length} >>\nstream\n$s2\nendstream",
                // 7: Page 3
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 8 0 R " +
                    "/Resources << /Font << /F1 9 0 R /F2 10 0 R /F3 11 0 R /F4 12 0 R /F5 17 0 R >> >> >>",
                // 8: Stream 3
                "<< /Length ${s3.length} >>\nstream\n$s3\nendstream",
                // 9..12, 17: Standard-14 fonts
                "<< /Type /Font /Subtype /Type1 /BaseFont /Times-Roman >>",
                "<< /Type /Font /Subtype /Type1 /BaseFont /Times-Bold >>",
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-BoldOblique >>",
                // 13: Outlines root
                "<< /Type /Outlines /First 14 0 R /Last 16 0 R /Count 3 >>",
                // 14: Bookmark 1 -> Page 1 (obj 3)
                "<< /Title (Chapter One) /Parent 13 0 R /Next 15 0 R /Dest [3 0 R /Fit] >>",
                // 15: Bookmark 2 -> Page 2 (obj 5)
                "<< /Title (Chapter Two) /Parent 13 0 R /Prev 14 0 R /Next 16 0 R /Dest [5 0 R /Fit] >>",
                // 16: Bookmark 3 -> Page 3 (obj 7)
                "<< /Title (Chapter Three) /Parent 13 0 R /Prev 15 0 R /Dest [7 0 R /Fit] >>",
                // 17: Courier
                "<< /Type /Font /Subtype /Type1 /BaseFont /Courier >>",
            )
        val sb = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Long>()
        objects.forEachIndexed { index, body ->
            offsets += sb.length.toLong()
            sb.append("${index + 1} 0 obj\n$body\nendobj\n")
        }
        val xref = sb.length
        sb.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { offset ->
            sb.append(offset.toString().padStart(10, '0')).append(" 00000 n \n")
        }
        sb.append("trailer << /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return sb.toString().toByteArray(Charsets.US_ASCII)
    }
}
