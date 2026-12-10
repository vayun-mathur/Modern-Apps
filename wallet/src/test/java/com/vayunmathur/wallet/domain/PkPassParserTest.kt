
package com.vayunmathur.wallet.domain

import com.vayunmathur.wallet.data.PkPassFiles
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PkPassParserTest {
    private fun passJson(
        kind: String = "boardingPass",
        serial: String = "ABC123",
    ): ByteArray =
        """
        {
          "formatVersion": 1,
          "passTypeIdentifier": "pass.org.maproj.boarding",
          "teamIdentifier": "MAPROJ00001",
          "organizationName": "Maproj Air",
          "description": "Flight to New York",
          "serialNumber": "$serial",
          "logoText": "Maproj Air",
          "backgroundColor": "rgb(20, 80, 160)",
          "foregroundColor": "rgb(255, 255, 255)",
          "relevantDate": "2027-01-01T08:00:00Z",
          "expirationDate": "2027-01-02T08:00:00Z",
          "$kind": {
            "primaryFields": [{"key":"from","label":"From","value":"SFO"}],
            "secondaryFields": [{"key":"seat","label":"Seat","value":"14A"}],
            "auxiliaryFields": [],
            "backFields": [{"key":"terms","label":"Terms","value":"Non-refundable"}]
          },
          "barcode": {"format":"PKBarcodeFormatQR","message":"M1TEST","messageEncoding":"iso-8859-1"}
        }
        """.trimIndent().encodeToByteArray()

    private fun manifestFor(files: Map<String, ByteArray>): ByteArray {
        val entries =
            files.entries.joinToString(",") { (name, bytes) ->
                "\"" + name + "\":\"" + PkPassParser.sha1Hex(bytes) + "\""
            }
        return "{$entries}".encodeToByteArray()
    }

    private fun validFiles(): MutableMap<String, ByteArray> {
        val files = mutableMapOf("pass.json" to passJson(), "icon.png" to byteArrayOf(1, 2, 3))
        files["manifest.json"] = manifestFor(files)
        files["signature"] = byteArrayOf(9, 9, 9)
        // Re-sign the manifest itself is not in the manifest; Apple manifests list content files.
        return files
    }

    private fun zipOf(files: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test fun `valid manifest verifies and boarding fields parse`() {
        val parsed = assertNotNull(PkPassParser.parse(validFiles()))
        assertEquals(PassTrust.VERIFIED_MANIFEST, parsed.trust)
        assertEquals(PassKind.BOARDING_PASS, parsed.kind)
        assertEquals("ABC123", parsed.serialNumber)
        assertEquals("SFO", parsed.primaryFields.single().value)
        assertEquals("M1TEST", parsed.barcode?.message)
        assertEquals(listOf("from", "seat"), parsed.flattenedFrontFields().map { it.key })
    }

    @Test fun `tampered file fails manifest verification`() {
        val files = validFiles()
        files["icon.png"] = byteArrayOf(7, 7, 7)
        assertEquals(PassTrust.UNSIGNED_OR_INVALID, PkPassParser.verifyManifest(files))
        assertEquals(PassTrust.UNSIGNED_OR_INVALID, assertNotNull(PkPassParser.parse(files)).trust)
    }

    @Test fun `missing signature is unverified`() {
        val files = validFiles()
        files.remove("signature")
        assertEquals(PassTrust.UNSIGNED_OR_INVALID, PkPassParser.verifyManifest(files))
    }

    @Test fun `missing manifest is unverified`() {
        val files = validFiles()
        files.remove("manifest.json")
        assertEquals(PassTrust.UNSIGNED_OR_INVALID, PkPassParser.verifyManifest(files))
    }

    @Test fun `synthetic zip unzips and parses`() {
        val unzipped = assertNotNull(PkPassFiles.unzip(zipOf(validFiles())))
        assertEquals(PassKind.BOARDING_PASS, assertNotNull(PkPassParser.parse(unzipped)).kind)
    }

    @Test fun `missing pass json does not parse`() {
        assertNull(PkPassParser.parse(mapOf("manifest.json" to byteArrayOf(1))))
    }

    @Test fun `expired and colour and ordering helpers`() {
        assertTrue(isExpired("2026-01-02T08:00:00Z", 1_800_000_000_000L))
        assertEquals(0xFF1450A0L, parseRgbColor("rgb(20, 80, 160)"))
        val ordered =
            orderPasses(
                listOf("old" to "2026-01-01T08:00:00Z", "soon" to "2027-01-01T08:00:00Z"),
                { it.second },
                { if (it.first == "old") "2026-01-02T08:00:00Z" else "" },
                1_786_500_000_000L,
            )
        assertEquals(listOf("soon", "old"), ordered.map { it.first })
    }

    @Test fun `sha1 of empty bytes matches known digest`() {
        assertEquals("da39a3ee5e6b4b0d3255bfef95601890afd80709", PkPassParser.sha1Hex(ByteArray(0)))
    }
}
