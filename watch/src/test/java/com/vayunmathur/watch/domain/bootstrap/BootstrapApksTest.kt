package com.vayunmathur.watch.domain.bootstrap

import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals

class BootstrapApksTest {
    @Test
    fun `resolves the newest watch and appstore apks`() {
        val index =
            """
            {"packages":{
              "com.vayunmathur.watch":{"versions":{
                "1":{"manifest":{"versionCode":10},"file":{"name":"/watch-watch-release.apk","sha256":"aa"}},
                "2":{"manifest":{"versionCode":12},"file":{"name":"/watch-watch-release.apk","sha256":"bb"}}
              }},
              "com.vayunmathur.appstore":{"versions":{
                "1":{"manifest":{"versionCode":9},"file":{"name":"/appstore-watch-release.apk","sha256":"cc"}}
              }}
            }}
            """.trimIndent()
        val resolved = BootstrapApks.resolve(index)
        assertEquals(2, resolved.size)
        assertEquals(12, resolved[0].versionCode)
        assertEquals("watch-watch-release.apk", resolved[0].fileName)
        assertEquals("appstore-watch-release.apk", resolved[1].fileName)
    }

    @Test
    fun `extracts the pinned index hash from entry jar and entry json`() {
        assertEquals(
            "abc123",
            BootstrapApks.entryIndexSha256("""{"index":{"sha256":"abc123"}}"""),
        )
        val jarBytes = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(jarBytes).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("entry.json"))
            zip.write("""{"index":{"sha256":"def456"}}""".toByteArray())
            zip.closeEntry()
        }
        assertEquals("def456", BootstrapApks.entryIndexSha256FromJar(jarBytes.toByteArray()))
    }

    @Test
    fun `verifier extracts a synthetic v2 certificate and hashes files`() {
        val certDer = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x05)
        val apk = File.createTempFile("signing-test", ".apk")
        apk.writeBytes(syntheticApk(certDer))
        assertEquals(certDer.toList(), ApkSigningVerifier.firstV2Certificate(apk)?.toList())
        assertEquals(
            MessageDigest.getInstance("SHA-256").digest(certDer).toHex(),
            ApkSigningVerifier.signingCertificateSha256(apk),
        )
        assertEquals(ApkSigningVerifier.sha256(apk), ApkSigningVerifier.sha256(apk))
        apk.delete()
    }

    @Test
    fun `verifier rejects a foreign signer`() {
        val certDer = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x05)
        val apk = File.createTempFile("signing-test", ".apk")
        apk.writeBytes(syntheticApk(certDer))
        // The synthetic certificate is not the pinned release certificate.
        assertEquals(false, ApkSigningVerifier.verify(apk, ApkSigningVerifier.sha256(apk)))
        apk.delete()
    }

    private fun syntheticApk(certDer: ByteArray): ByteArray {
        fun u32(value: Int): ByteArray =
            byteArrayOf(
                value.toByte(),
                (value ushr 8).toByte(),
                (value ushr 16).toByte(),
                (value ushr 24).toByte(),
            )

        fun u64(value: Long): ByteArray = u32(value.toInt()) + u32((value ushr 32).toInt())

        fun prefixed(content: ByteArray): ByteArray = u32(content.size) + content
        val certs = prefixed(prefixed(certDer))
        val digests = prefixed(prefixed(byteArrayOf(1, 2, 3)))
        val signedData = prefixed(digests + certs + prefixed(ByteArray(0)))
        val signer = prefixed(signedData + prefixed(ByteArray(0)) + prefixed(ByteArray(0)))
        val signers = prefixed(signer)
        val pair = u64((4 + signers.size).toLong()) + u32(0x7109871a) + signers
        val blockSize = (pair.size + 8 + 16).toLong()
        val signingBlock = u64(blockSize) + pair + u64(blockSize) + "APK Sig Block 42".toByteArray()
        val centralDirOffset = signingBlock.size
        val eocd = ByteArray(22)
        System.arraycopy(u32(0x06054b50), 0, eocd, 0, 4)
        System.arraycopy(u32(centralDirOffset), 0, eocd, 16, 4)
        return signingBlock + eocd
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02X".format(it) }
}
