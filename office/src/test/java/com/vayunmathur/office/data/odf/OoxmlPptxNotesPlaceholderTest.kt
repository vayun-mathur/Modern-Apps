package com.vayunmathur.office.data.odf

import com.vayunmathur.library.ui.odf.OdfDocument
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Regression: a PPTX notes page carries several placeholder shapes besides the
 * notes body (date, footer, slide number). Only the body placeholder
 * (<p:ph type="body"/>) is the speaker notes; the other placeholders' text must
 * not be imported as notes.
 */
class OoxmlPptxNotesPlaceholderTest {

    private fun notesShape(phType: String?, phIdx: String?, text: String, field: Boolean = false): String {
        val ph = if (phType == null) "" else {
            val idx = if (phIdx == null) "" else " idx=\"$phIdx\""
            "<p:nvSpPr><p:nvPr><p:ph type=\"$phType\"$idx/></p:nvPr></p:nvSpPr>"
        }
        val run = if (field) {
            "<a:fld type=\"x\"><a:t>$text</a:t></a:fld>"
        } else {
            "<a:r><a:t>$text</a:t></a:r>"
        }
        return "<p:sp>$ph<p:txBody><a:bodyPr/><a:p>$run</a:p></p:txBody></p:sp>"
    }

    private fun pptxWithNotes(vararg notesShapes: String): OdfDocument.Presentation {
        val notes = "<p:notes xmlns:p=\"p\" xmlns:a=\"a\"><p:cSld><p:spTree>" +
            notesShapes.joinToString("") +
            "</p:spTree></p:cSld></p:notes>"
        val entries = mapOf(
            "ppt/slides/slide1.xml" to
                "<p:sld xmlns:p=\"p\" xmlns:a=\"a\"><p:cSld><p:spTree/></p:cSld></p:sld>",
            "ppt/slides/_rels/slide1.xml.rels" to
                ("<Relationships xmlns=\"p\">" +
                    "<Relationship Id=\"n1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesSlide\" " +
                    "Target=\"../notesSlides/notesSlide1.xml\"/></Relationships>"),
            "ppt/notesSlides/notesSlide1.xml" to notes,
        )
        val bos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bos).use { zos ->
            for ((n, c) in entries) {
                zos.putNextEntry(java.util.zip.ZipEntry(n))
                zos.write(c.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return OoxmlImporter.import(bos.toByteArray(), "n.pptx") as OdfDocument.Presentation
    }

    private fun noteTexts(doc: OdfDocument.Presentation): List<String> =
        doc.slides[0].notes.map { p -> p.spans.joinToString("") { it.text } }

    @Test
    fun notes_only_body_placeholder_is_imported() {
        val doc = pptxWithNotes(
            notesShape("body", "1", "remember this"),
            notesShape("dt", null, "2026-12-01", field = true),
            notesShape("ftr", null, "Confidential footer"),
            notesShape("sldNum", null, "7", field = true),
        )
        assertEquals(listOf("remember this"), noteTexts(doc))
    }

    @Test
    fun notes_body_found_regardless_of_placeholder_order() {
        val doc = pptxWithNotes(
            notesShape("dt", null, "2026-12-01", field = true),
            notesShape("sldNum", null, "7", field = true),
            notesShape("body", "1", "remember this"),
        )
        assertEquals(listOf("remember this"), noteTexts(doc))
    }

    @Test
    fun notes_without_placeholder_marking_still_imported() {
        // Producers that omit <p:ph> entirely keep the old behaviour (every
        // text body on the notes page is treated as notes).
        val doc = pptxWithNotes(notesShape(null, null, "loose notes"))
        assertEquals(listOf("loose notes"), noteTexts(doc))
    }
}
