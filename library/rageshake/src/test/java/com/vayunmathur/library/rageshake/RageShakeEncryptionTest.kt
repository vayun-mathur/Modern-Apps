package com.vayunmathur.library.rageshake

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.e2ee.Pqc
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
class RageShakeEncryptionTest {
    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun embeddedRecipientPublicKeyMatchesConfiguredKeyId() {
        val pubDer = RageshakeEncryption.defaultRecipientPublicKeyDer()
        assertEquals(1206, pubDer.size)
        assertEquals(RageshakeEncryption.RECIPIENT_KEY_ID, RageshakeEncryption.keyId(pubDer))
    }

    @Test
    fun defaultEncryptReportProducesMinimalOuterZipWithoutSensitiveData() {
        val secretDescription = "secret user description token-991827"
        val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val attachment =
            RageShakeAttachment(
                id = "att-1",
                displayName = "private_photo.png",
                mimeType = "image/png",
                bytes = byteArrayOf(1, 2, 3, 4, 5),
            )
        val options =
            RageShakeOptions(
                description = secretDescription,
                category = RageShakeCategory.CRASH,
                screenshotPng = fakePng,
                includeScreenshot = true,
                attachments = listOf(attachment),
            )
        assertTrue("encryptReport must default to true", options.encryptReport)

        val entries = RageShake.reportByteEntries(app, options, nowMillis = FIXED_NOW_MS)
        assertEquals(setOf("manifest.json", "payload.enc", "README.txt"), entries.keys)

        val manifest = entries.getValue("manifest.json").toString(Charsets.UTF_8)
        assertTrue(manifest.contains("\"format\": \"2\""))
        assertTrue(manifest.contains("\"encrypted\": \"true\""))
        assertTrue(manifest.contains("\"encryptionScheme\": \"${RageshakeEncryption.SCHEME_NAME}\""))
        assertTrue(manifest.contains("\"recipientKeyId\": \"${RageshakeEncryption.RECIPIENT_KEY_ID}\""))
        assertTrue(manifest.contains("\"appPackage\": \"${app.packageName}\""))
        assertTrue(manifest.contains("\"category\": \"crash\""))
        assertTrue(manifest.contains("\"upload\": \"${RageShake.UPLOAD_URL}\""))

        // Sensitive fields and user contents must never appear in outer plaintext manifest.
        assertFalse(manifest.contains(secretDescription))
        assertFalse(manifest.contains("\"description\""))
        assertFalse(manifest.contains("\"deviceManufacturer\""))
        assertFalse(manifest.contains("\"deviceModel\""))
        assertFalse(manifest.contains("\"buildFingerprint\""))
        assertFalse(manifest.contains("\"androidRelease\""))
        assertFalse(manifest.contains("\"androidSdk\""))
        assertFalse(manifest.contains("private_photo.png"))

        val payload = entries.getValue("payload.enc")
        assertTrue(payload.size > 1100)
        assertEquals(
            RageshakeEncryption.MAGIC_STRING,
            payload.copyOfRange(0, 8).toString(Charsets.US_ASCII),
        )

        val readme = entries.getValue("README.txt").toString(Charsets.UTF_8)
        assertTrue(readme.contains("ML-KEM-768"))
        assertTrue(readme.contains("AES-256-GCM"))
    }

    @Test
    fun roundTripEncryptDecryptRecoversExactInnerZipAndAllEntries() {
        val (kemPub, kemPriv) = Pqc.generateKem()
        val expectedKeyId = RageshakeEncryption.keyId(kemPub)
        val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x11, 0x22, 0x33)
        val attachmentBytes = "sensitive attachment payload".toByteArray(Charsets.UTF_8)
        val options =
            RageShakeOptions(
                description = "repro steps with secret info",
                category = RageShakeCategory.UI,
                screenshotPng = fakePng,
                includeScreenshot = true,
                attachments =
                    listOf(
                        RageShakeAttachment(
                            id = "att-1",
                            displayName = "clip.bin",
                            mimeType = "application/octet-stream",
                            bytes = attachmentBytes,
                        ),
                    ),
                encryptReport = true,
            )

        val outerEntries =
            RageShake.reportByteEntries(
                context = app,
                options = options,
                nowMillis = FIXED_NOW_MS,
                recipientPubDer = kemPub,
            )
        assertEquals(setOf("manifest.json", "payload.enc", "README.txt"), outerEntries.keys)
        val outerManifest = outerEntries.getValue("manifest.json").toString(Charsets.UTF_8)
        assertTrue(outerManifest.contains("\"recipientKeyId\": \"$expectedKeyId\""))

        val innerZipBytes = RageshakeEncryption.decryptPayload(outerEntries.getValue("payload.enc"), kemPriv)
        val innerEntries = readZipEntries(innerZipBytes)

        assertTrue(innerEntries.containsKey("manifest.json"))
        assertTrue(innerEntries.containsKey("description.txt"))
        assertTrue(innerEntries.containsKey("screenshot.png"))
        assertTrue(innerEntries.containsKey("attachments/clip.bin"))
        assertTrue(innerEntries.containsKey("logs.txt"))
        assertTrue(innerEntries.containsKey("system.json"))
        assertTrue(innerEntries.containsKey("ui_state.json"))

        assertArrayEquals(fakePng, innerEntries.getValue("screenshot.png"))
        assertArrayEquals(attachmentBytes, innerEntries.getValue("attachments/clip.bin"))
        val innerDesc = innerEntries.getValue("description.txt").toString(Charsets.UTF_8)
        assertTrue(innerDesc.contains("category: ui"))
        assertTrue(innerDesc.contains("repro steps with secret info"))
        val innerManifest = innerEntries.getValue("manifest.json").toString(Charsets.UTF_8)
        assertTrue(innerManifest.contains("\"description\": \"repro steps with secret info\""))
        assertTrue(innerManifest.contains("\"deviceModel\""))
    }

    @Test
    fun tamperedPayloadAndWrongKeyFailAuthentication() {
        val (kemPub, kemPriv) = Pqc.generateKem()
        val (_, wrongPriv) = Pqc.generateKem()
        val innerZip =
            ByteArrayOutputStream()
                .also { RageShake.writeReportZip(it, mapOf("description.txt" to "hello")) }
                .toByteArray()

        val encrypted = RageshakeEncryption.encryptPayload(innerZip, kemPub)
        assertArrayEquals(innerZip, RageshakeEncryption.decryptPayload(encrypted, kemPriv))

        // Flip a bit in the AES-GCM ciphertext/tag -> must fail authentication.
        val tampered = encrypted.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0x01).toByte()
        assertThrowsAny { RageshakeEncryption.decryptPayload(tampered, kemPriv) }

        // Wrong recipient private key -> must fail authentication.
        assertThrowsAny { RageshakeEncryption.decryptPayload(encrypted, wrongPriv) }

        // Corrupted magic header -> must fail cleanly.
        val badMagic = encrypted.copyOf()
        badMagic[0] = 'X'.code.toByte()
        assertThrowsAny { RageshakeEncryption.decryptPayload(badMagic, kemPriv) }
    }

    @Test
    fun encryptReportFalseProducesPlaintextEntries() {
        val options =
            RageShakeOptions(
                description = "unencrypted report",
                category = RageShakeCategory.SYNC,
                encryptReport = false,
            )
        val entries = RageShake.reportByteEntries(app, options, nowMillis = FIXED_NOW_MS)

        assertFalse(entries.containsKey("payload.enc"))
        assertFalse(entries.containsKey("README.txt"))
        assertTrue(entries.containsKey("manifest.json"))
        assertTrue(entries.containsKey("description.txt"))
        assertTrue(entries.containsKey("logs.txt"))
        assertTrue(entries.containsKey("system.json"))
        assertTrue(entries.containsKey("ui_state.json"))

        val manifest = entries.getValue("manifest.json").toString(Charsets.UTF_8)
        assertFalse(manifest.contains("\"encrypted\": \"true\""))
        assertTrue(manifest.contains("\"description\": \"unencrypted report\""))
    }

    private fun readZipEntries(zipBytes: ByteArray): Map<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                result[entry.name] = zis.readBytes()
                zis.closeEntry()
            }
        }
        return result
    }

    private fun assertThrowsAny(block: () -> Unit) {
        try {
            block()
            fail("Expected decryption to fail")
        } catch (_: Throwable) {
            // Expected.
        }
    }

    private companion object {
        const val FIXED_NOW_MS = 1_700_000_000_000L
    }
}
