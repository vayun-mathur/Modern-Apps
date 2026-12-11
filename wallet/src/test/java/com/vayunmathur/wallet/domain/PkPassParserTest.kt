package com.vayunmathur.wallet.domain

import com.vayunmathur.library.wearlink.wallet.WalletWearSnapshot
import com.vayunmathur.library.wearlink.wallet.WearPass
import com.vayunmathur.wallet.data.PkPassFiles
import com.vayunmathur.wallet.data.WearWalletStore
import com.vayunmathur.wallet.ui.encodeBarcodeMatrix
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PkPassParserTest {
    private fun passJson(
        kind: String = "boardingPass",
        serial: String = "ABC123",
        typeId: String = "pass.org.maproj.boarding",
    ): ByteArray =
        """
        {
          "formatVersion": 1,
          "passTypeIdentifier": "$typeId",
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

    @Test fun `barcodes array fallback parses when legacy barcode object is absent`() {
        val json =
            """
            {
              "passTypeIdentifier": "pass.org.maproj.event",
              "serialNumber": "EV9",
              "organizationName": "Maproj Hall",
              "eventTicket": {},
              "barcodes": [{"format":"PKBarcodeFormatAztec","message":"AZTEC-9"}]
            }
            """.trimIndent().encodeToByteArray()
        val parsed = assertNotNull(PkPassParser.parse(mapOf("pass.json" to json)))
        assertEquals("PKBarcodeFormatAztec", parsed.barcode?.format)
        assertEquals("AZTEC-9", parsed.barcode?.message)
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

    @Test fun `zip preserves safe subdirectories for manifest verification`() {
        val files = mutableMapOf("pass.json" to passJson(), "en.lproj/pass.strings" to "a=b".encodeToByteArray())
        files["manifest.json"] = manifestFor(files)
        files["signature"] = byteArrayOf(1)
        val unzipped = assertNotNull(PkPassFiles.unzip(zipOf(files)))
        assertTrue(unzipped.containsKey("en.lproj/pass.strings"))
        assertEquals(PassTrust.VERIFIED_MANIFEST, PkPassParser.verifyManifest(unzipped))
    }

    @Test fun `zip rejects traversal and unsafe entry paths`() {
        assertNull(PkPassFiles.sanitizeEntryPath("../pass.json"))
        assertNull(PkPassFiles.sanitizeEntryPath("a/../../pass.json"))
        assertNull(PkPassFiles.sanitizeEntryPath("/etc/passwd"))
        assertNull(PkPassFiles.sanitizeEntryPath("en.lproj\\pass.json"))
        assertNull(PkPassFiles.sanitizeEntryPath("pass.json\u0000.png"))
        assertNull(PkPassFiles.unzip(zipOf(mapOf("../pass.json" to passJson()))))
    }

    @Test fun `zip rejects archives exceeding entry cap`() {
        val tooMany = (1..(PkPassFiles.MAX_ENTRIES + 1)).associate { "f$it.txt" to byteArrayOf(1) }
        assertNull(PkPassFiles.unzip(zipOf(tooMany)))
    }

    @Test fun `bounded stream reader stops at cap`() {
        val bytes = PkPassFiles.readBoundedBytes(ByteArray(100).inputStream(), maxBytes = 32)
        assertEquals(33, bytes.size)
    }

    @Test fun `sanitized filename avoids collisions across pass types and bounds length`() {
        val passA = assertNotNull(PkPassParser.parse(mapOf("pass.json" to passJson(serial = "123", typeId = "pass.a"))))
        val passB = assertNotNull(PkPassParser.parse(mapOf("pass.json" to passJson(serial = "123", typeId = "pass.b"))))
        val longPass =
            assertNotNull(
                PkPassParser.parse(mapOf("pass.json" to passJson(serial = "S".repeat(300), typeId = "pass.long"))),
            )
        assertNotEquals(PkPassFiles.sanitizedFileName(passA), PkPassFiles.sanitizedFileName(passB))
        assertTrue(PkPassFiles.sanitizedFileName(longPass).length <= 80)
    }

    @Test fun `missing pass json does not parse`() {
        assertNull(PkPassParser.parse(mapOf("manifest.json" to byteArrayOf(1))))
    }

    @Test fun `expired and colour and ordering helpers`() {
        assertTrue(isExpired("2026-01-02T08:00:00Z", 1_800_000_000_000L))
        assertEquals(0xFF1450A0L, parseRgbColor("rgb(20, 80, 160)"))
        assertEquals(0xFFFF0000L, parseRgbColor("rgb(999, 0, 0)"))
        assertNull(parseRgbColor("rgb(99999999999999999999999999, 0, 0)"))
        assertNull(parseRgbColor("rgb(10, 20)"))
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

    @Test fun `all supported barcode formats encode without error`() {
        for (format in listOf(
            "PKBarcodeFormatQR",
            "PKBarcodeFormatAztec",
            "PKBarcodeFormatPDF417",
            "PKBarcodeFormatCode128",
        )) {
            val matrix = assertNotNull(encodeBarcodeMatrix(format, "M1BOARDING/SFOJFK"), "failed for $format")
            assertTrue(matrix.width > 0 && matrix.height > 0, "empty matrix for $format")
        }
        assertNull(encodeBarcodeMatrix("PKBarcodeFormatQR", ""))
    }

    @Test fun `wear wallet store recovers from corrupt snapshot and persists latest generation`() =
        runBlocking {
            val dir = Files.createTempDirectory("wear-wallet-store-test").toFile()
            try {
                File(dir, "wear-wallet-snapshot.json").writeText("{not valid json")
                val store = WearWalletStore(dir)
                assertTrue(store.passes.value.isEmpty())
                val first =
                    WalletWearSnapshot(
                        generatedAtMillis = 200L,
                        passes = listOf(WearPass(id = "p:1", kind = "GENERIC", organizationName = "Maproj")),
                    )
                assertTrue(store.setSnapshot(first))
                assertFalse(store.setSnapshot(WalletWearSnapshot(generatedAtMillis = 100L)))
                store.awaitPersisted()
                store.close()

                val reloaded = WearWalletStore(dir)
                assertEquals(200L, reloaded.appliedGeneratedAtMillis)
                assertEquals(listOf("p:1"), reloaded.passes.value.map { it.id })
                reloaded.close()
            } finally {
                dir.deleteRecursively()
            }
        }
}
