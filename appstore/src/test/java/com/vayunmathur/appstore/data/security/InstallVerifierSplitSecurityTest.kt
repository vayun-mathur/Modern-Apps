package com.vayunmathur.appstore.data.security

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.FeatureInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/**
 * Regression tests for split-APK verification bypasses and TV feature reporting
 * in [InstallVerifier].
 */
@RunWith(RobolectricTestRunner::class)
class InstallVerifierSplitSecurityTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun signingInfo(): SigningInfo {
        val der = android.util.Base64.decode(CERT_A, android.util.Base64.DEFAULT)
        val info = SigningInfo()
        val setSignatures = Shadows.shadowOf(info).javaClass
            .getDeclaredMethod("setSignatures", Array<Signature>::class.java)
        setSignatures.isAccessible = true
        setSignatures.invoke(Shadows.shadowOf(info), arrayOf(Signature(der)))
        return info
    }

    private fun registerArchive(
        fileName: String,
        pkg: String,
        features: List<String> = emptyList(),
        splitName: String? = null,
    ): File {
        val file = File(context.cacheDir, fileName).apply { writeText("apk-$fileName") }
        val info = PackageInfo().apply {
            packageName = pkg
            @Suppress("DEPRECATION")
            versionCode = 10
            if (splitName != null) splitNames = arrayOf(splitName)
            applicationInfo = ApplicationInfo().apply {
                packageName = pkg
                sourceDir = file.absolutePath
                targetSdkVersion = 35
            }
            signingInfo = signingInfo()
            if (features.isNotEmpty()) {
                reqFeatures = features.map { FeatureInfo().apply { name = it } }.toTypedArray()
            }
        }
        val shadow = Shadows.shadowOf(context.packageManager)
        val setter = shadow.javaClass.methods.first { it.name == "setPackageArchiveInfo" }
        setter.invoke(shadow, file.absolutePath, info)
        return file
    }

    @Test
    fun `split set containing a foreign package apk is rejected`() {
        val base = registerArchive("mixed-base.apk", pkg = "com.example.expected")
        val rogue = registerArchive("mixed-rogue.apk", pkg = "com.example.evil", splitName = "config.arm64")

        val result = InstallVerifier.verify(
            context,
            listOf(base, rogue),
            InstallRequirement(expectedPackage = "com.example.expected"),
        )
        val rejected = assertIs<VerificationResult.Rejected>(result)
        assertTrue(rejected.reason.contains("com.example.evil"), rejected.reason)
    }

    @Test
    fun `split set containing an unreadable split apk is rejected`() {
        val base = registerArchive("good-base.apk", pkg = "com.example.splitcheck")
        val corrupt = File(context.cacheDir, "corrupt-split.apk").apply { writeText("not-a-valid-apk") }

        val result = InstallVerifier.verify(
            context,
            listOf(base, corrupt),
            InstallRequirement(expectedPackage = "com.example.splitcheck"),
        )
        val rejected = assertIs<VerificationResult.Rejected>(result)
        assertTrue(rejected.reason.contains("corrupt-split.apk"), rejected.reason)
        assertTrue(rejected.reason.contains("not a valid"), rejected.reason)
    }

    @Test
    fun `tv phone hardware rejection reports the offending feature rather than the first feature`() {
        val apk = registerArchive(
            "tv-mixed-features.apk",
            pkg = "com.example.tvfeatmsg",
            features = listOf("android.hardware.wifi", "android.hardware.telephony"),
        )

        val result = InstallVerifier.verify(
            context,
            listOf(apk),
            InstallRequirement(expectedPackage = "com.example.tvfeatmsg", requireTvCompatible = true),
        )
        val rejected = assertIs<VerificationResult.Rejected>(result)
        assertTrue(rejected.reason.contains("android.hardware.telephony"), rejected.reason)
    }

    private companion object {
        const val CERT_A = "MIICvTCCAaWgAwIBAgIED3lFmDANBgkqhkiG9w0BAQsFADAPMQ0wCwYDVQQDEwRUZXN0MB4XDTI2MTEwNzAyNTAyNFoXDTM2MTEwNDAyNTAyNFowDzENMAsGA1UEAxMEVGVzdDCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBALS7Wkz9gUndEJscrbEZgQHPQh7aVHnWFIXpw7yMZpLlI7QUBg8x8jZPJeHbWJXws/IW66dod0/QmqrG4y21i1KIQW5xwIPo3s3Igrs9ZnO05kd9Um9sgrcagAd4CjnUI0Um10AIogP6Bz6rUFL8WGDNvACq22bJDRaKVVIno7FuwgGQY+7Jrn73B4rQjyOM+PJtAnxNGBcDUVXa6CCGhU9DT/eYCtnjKlOVF8Pmflwe4LlrfYRqq7wJm2d+I6cZHwMX2coH9BwymuRCT4s6NnYkQZVYAvy8BFVI3jvK+Q259oDKDDZBLp+fHs9cUHJQ2TwnKH5rFH7tYXIwvkHgG5ECAwEAAaMhMB8wHQYDVR0OBBYEFM8ej83GSYbEXAs4JDW/shyQY5x1MA0GCSqGSIb3DQEBCwUAA4IBAQCboZxi2u+lovXniEQCy31XZhU+vKXr+u1lyHKREgy88rcDrXquapNJX0XpaJBSLFEc180j3Fr6vWst0JynJxjq7dFHqf7wDSLJQDysXEDEUr2+H6Edkjbw8Lju88uXrD7v7BgHSxsn1ffZ02FfzFKF6zC4M7pp2FkJj/1CdtW4JbfcH2RWqht8k7YSAvWgPm2hzroQzMHe3BxGsSj0t9+9F5GdBtZdnG+/i8iBcOvmk+r7p0xkWuH7qaZmcGqNrX9m31FnZMp9OWkwkCqc8yncKDJ89P810JAcVL6Fp0cBrUMACkNAH5nIpDxAfV1mDp0FW8mDYuW1qnNxg0zdPfWX"
    }
}
