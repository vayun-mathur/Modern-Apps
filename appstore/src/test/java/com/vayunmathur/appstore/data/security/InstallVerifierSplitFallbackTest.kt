package com.vayunmathur.appstore.data.security

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import androidx.test.core.app.ApplicationProvider
import com.android.apksig.ApkSigner
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/**
 * Regression tests for issues #967 (Play Store split APKs) and #844 (Proprietary
 * repo split APKs): on Android 14+, PackageManager.getPackageArchiveInfo() returns
 * null on config/feature split APKs (`split="..."`, no `<application>`). These
 * tests build real v2/v3-signed split APKs without registering them in ShadowPM
 * (so archiveInfo returns null) and assert apksig verifies legitimate splits while
 * still rejecting unsigned, corrupt, foreign-package, and differently-signed splits.
 */
@RunWith(RobolectricTestRunner::class)
class InstallVerifierSplitFallbackTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private data class KeyMaterial(val privateKey: PrivateKey, val cert: X509Certificate)

    private fun generateKeyMaterial(alias: String): KeyMaterial {
        val ksFile = File(context.cacheDir, "split-test-$alias.jks").apply { delete() }
        val cmd = listOf(
            "keytool", "-genkeypair", "-keystore", ksFile.absolutePath,
            "-storepass", "testpass", "-alias", alias, "-keypass", "testpass",
            "-keyalg", "RSA", "-keysize", "2048", "-validity", "365",
            "-dname", "CN=$alias",
        )
        val rc = ProcessBuilder(cmd).redirectErrorStream(true).start().waitFor()
        check(rc == 0) { "keytool failed with exit $rc" }
        val ks = KeyStore.getInstance(KeyStore.getDefaultType())
        ksFile.inputStream().use { ks.load(it, "testpass".toCharArray()) }
        val key = ks.getKey(alias, "testpass".toCharArray()) as PrivateKey
        val cert = ks.getCertificate(alias) as X509Certificate
        ksFile.delete()
        return KeyMaterial(key, cert)
    }

    private fun registerBaseApk(fileName: String, pkg: String, cert: X509Certificate): File {
        val file = File(context.cacheDir, fileName).apply { writeText("base-$fileName") }
        val sInfo = SigningInfo()
        val setSigs = Shadows.shadowOf(sInfo).javaClass
            .getDeclaredMethod("setSignatures", Array<Signature>::class.java)
        setSigs.isAccessible = true
        setSigs.invoke(Shadows.shadowOf(sInfo), arrayOf(Signature(cert.encoded)))

        val info = PackageInfo().apply {
            packageName = pkg
            @Suppress("DEPRECATION")
            versionCode = 1158
            applicationInfo = ApplicationInfo().apply {
                packageName = pkg
                sourceDir = file.absolutePath
                targetSdkVersion = 35
            }
            signingInfo = sInfo
        }
        val shadow = Shadows.shadowOf(context.packageManager)
        val setter = shadow.javaClass.methods.first { it.name == "setPackageArchiveInfo" }
        setter.invoke(shadow, file.absolutePath, info)
        return file
    }

    /** Builds a minimal valid binary AXML `<manifest package="..." split="..."/>`. */
    private fun buildBinaryManifest(pkg: String, split: String?): ByteArray {
        val strings = mutableListOf("manifest", "package", pkg)
        val splitAttrIdx: Int
        val splitValIdx: Int
        if (split != null) {
            splitAttrIdx = strings.size
            strings += "split"
            splitValIdx = strings.size
            strings += split
        } else {
            splitAttrIdx = -1
            splitValIdx = -1
        }

        // UTF-8 string pool chunk (type 0x0001)
        val poolData = ByteArrayOutputStream()
        val offsets = IntArray(strings.size)
        for ((i, s) in strings.withIndex()) {
            offsets[i] = poolData.size()
            val utf8 = s.toByteArray(Charsets.UTF_8)
            poolData.write(s.length) // char len (<128)
            poolData.write(utf8.size) // byte len (<128)
            poolData.write(utf8)
            poolData.write(0)
        }
        while (poolData.size() % 4 != 0) poolData.write(0)
        val stringsBytes = poolData.toByteArray()
        val spHeaderSize = 28
        val spStringsStart = spHeaderSize + strings.size * 4
        val spChunkSize = spStringsStart + stringsBytes.size
        val sp = ByteBuffer.allocate(spChunkSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0001) // RES_STRING_POOL_TYPE
            putShort(spHeaderSize.toShort())
            putInt(spChunkSize)
            putInt(strings.size) // stringCount
            putInt(0) // styleCount
            putInt(1 shl 8) // UTF8_FLAG
            putInt(spStringsStart)
            putInt(0) // stylesStart
            for (o in offsets) putInt(o)
            put(stringsBytes)
        }.array()

        // Start-element chunk (type 0x0102) for <manifest package="..." [split="..."]>
        val attrCount = if (split != null) 2 else 1
        val startSize = 16 + 20 + attrCount * 20
        val startElem = ByteBuffer.allocate(startSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0102) // RES_XML_START_ELEMENT_TYPE
            putShort(16)
            putInt(startSize)
            putInt(1) // lineNumber
            putInt(-1) // comment
            putInt(-1) // namespace (none)
            putInt(0) // name = "manifest"
            putShort(20) // attributeStart
            putShort(20) // attributeSize
            putShort(attrCount.toShort())
            putShort(0) // idIndex
            putShort(0) // classIndex
            putShort(0) // styleIndex
            // Attribute 0: package=<pkg>
            putInt(-1) // ns
            putInt(1) // name = "package"
            putInt(2) // rawValue = pkg
            putShort(8) // value size
            put(0) // res0
            put(0x03) // TYPE_STRING
            putInt(2) // data = pkg
            if (split != null) {
                putInt(-1)
                putInt(splitAttrIdx)
                putInt(splitValIdx)
                putShort(8)
                put(0)
                put(0x03)
                putInt(splitValIdx)
            }
        }.array()

        // End-element chunk (type 0x0103)
        val endElem = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0103) // RES_XML_END_ELEMENT_TYPE
            putShort(16)
            putInt(24)
            putInt(2)
            putInt(-1)
            putInt(-1)
            putInt(0)
        }.array()

        val totalSize = 8 + sp.size + startElem.size + endElem.size
        return ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0003) // RES_XML_TYPE
            putShort(8)
            putInt(totalSize)
            put(sp)
            put(startElem)
            put(endElem)
        }.array()
    }

    /** Creates a real v2/v3-signed APK on disk without registering it in ShadowPackageManager. */
    private fun createSignedSplitApk(
        fileName: String,
        pkg: String,
        split: String?,
        km: KeyMaterial?,
    ): File {
        val unsigned = File(context.cacheDir, "unsigned-$fileName").apply { delete() }
        ZipOutputStream(FileOutputStream(unsigned)).use { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(buildBinaryManifest(pkg, split))
            zos.closeEntry()
        }
        if (km == null) {
            val dest = File(context.cacheDir, fileName).apply { delete() }
            unsigned.renameTo(dest)
            return dest
        }
        val signed = File(context.cacheDir, fileName).apply { delete() }
        val signerCfg = ApkSigner.SignerConfig.Builder(
            "test",
            km.privateKey,
            listOf(km.cert),
        ).build()
        ApkSigner.Builder(listOf(signerCfg))
            .setInputApk(unsigned)
            .setOutputApk(signed)
            .setMinSdkVersion(24)
            .setV1SigningEnabled(false)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .build()
            .sign()
        unsigned.delete()
        return signed
    }

    @Test
    fun `signed split apk unparsed by PackageManager verifies via apksig fallback`() {
        val km = generateKeyMaterial("match")
        val base = registerBaseApk("base.apk", "io.ente.auth", km.cert)
        val split = createSignedSplitApk("config.arm64_v8a.apk", "io.ente.auth", "config.arm64_v8a", km)
        val expectedSigner = ApkCertificates.sha256(km.cert.encoded)
        val result = InstallVerifier.verify(
            context,
            listOf(base, split),
            InstallRequirement(
                expectedPackage = "io.ente.auth",
                requiredSigners = setOf(expectedSigner),
                expectedSha256 = mapOf(
                    base.name to ApkCertificates.sha256(base),
                    split.name to ApkCertificates.sha256(split),
                ),
                signerOrigin = "Google",
            ),
        )
        assertIs<VerificationResult.Verified>(result)
    }

    @Test
    fun `unsigned split apk is rejected even with valid base`() {
        val km = generateKeyMaterial("unsigned")
        val base = registerBaseApk("base-u.apk", "io.ente.auth", km.cert)
        val split = createSignedSplitApk("config.arm64_v8a.apk", "io.ente.auth", "config.arm64_v8a", null)
        val result = InstallVerifier.verify(
            context,
            listOf(base, split),
            InstallRequirement(expectedPackage = "io.ente.auth"),
        )
        assertIs<VerificationResult.Rejected>(result)
        assertTrue(result.reason.contains("not a valid signed app file"))
    }

    @Test
    fun `signed split apk for a different package is rejected`() {
        val km = generateKeyMaterial("wrongpkg")
        val base = registerBaseApk("base-p.apk", "io.ente.auth", km.cert)
        val split = createSignedSplitApk("foreign.apk", "com.evil.other", "config.arm64_v8a", km)
        val result = InstallVerifier.verify(
            context,
            listOf(base, split),
            InstallRequirement(expectedPackage = "io.ente.auth"),
        )
        assertIs<VerificationResult.Rejected>(result)
        assertTrue(result.reason.contains("com.evil.other"))
    }

    @Test
    fun `signed split apk with a different signing key is rejected`() {
        val kmA = generateKeyMaterial("keya")
        val kmB = generateKeyMaterial("keyb")
        val base = registerBaseApk("base-k.apk", "io.ente.auth", kmA.cert)
        val split = createSignedSplitApk("config.arm64_v8a.apk", "io.ente.auth", "config.arm64_v8a", kmB)
        val result = InstallVerifier.verify(
            context,
            listOf(base, split),
            InstallRequirement(expectedPackage = "io.ente.auth"),
        )
        assertIs<VerificationResult.Rejected>(result)
        assertTrue(result.reason.contains("same key"))
    }
}
