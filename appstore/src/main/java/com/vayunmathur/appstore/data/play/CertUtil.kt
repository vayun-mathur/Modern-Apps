package com.vayunmathur.appstore.data.play

import android.content.Context
import android.content.pm.PackageManager
import android.util.Base64
import java.security.MessageDigest

/**
 * Certificate and delivery hash utilities for Play Store key-rotation purchases and file verification.
 */
object CertUtil {
    private const val HEX_CHARS = "0123456789abcdef"
    private const val NIBBLE_SHIFT = 4
    private const val NIBBLE_MASK = 0x0F

    /**
     * Returns base64-encoded SHA-1 hashes of the signing certificates installed for [packageName].
     */
    fun getEncodedCertificateHashes(
        context: Context,
        packageName: String,
    ): List<String> =
        try {
            val certs = getCertificateHashes(context, packageName)
            certs.map { hash ->
                Base64.encodeToString(hash, Base64.NO_WRAP)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }

    /**
     * Decodes a URL-safe base64 hash from Play's delivery protobuf into lowercase hex.
     * Returns empty string when [base64UrlHash] is blank or malformed.
     */
    fun decodeHash(base64UrlHash: String): String {
        if (base64UrlHash.isBlank()) return ""
        val decoded =
            try {
                Base64.decode(base64UrlHash, Base64.URL_SAFE)
            } catch (_: IllegalArgumentException) {
                return ""
            }
        val chars = CharArray(decoded.size * 2)
        for (i in decoded.indices) {
            val b = decoded[i].toInt()
            chars[i * 2] = HEX_CHARS[(b ushr NIBBLE_SHIFT) and NIBBLE_MASK]
            chars[i * 2 + 1] = HEX_CHARS[b and NIBBLE_MASK]
        }
        return String(chars)
    }

    private fun getCertificateHashes(
        context: Context,
        packageName: String,
    ): List<ByteArray> {
        val pm = context.packageManager
        val packageInfo = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val signingInfo = packageInfo.signingInfo

        val signatures =
            if (signingInfo == null) {
                emptyArray()
            } else if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners.orEmpty()
            } else {
                signingInfo.signingCertificateHistory ?: signingInfo.apkContentsSigners.orEmpty()
            }

        return signatures.mapNotNull { sig ->
            val md = MessageDigest.getInstance("SHA-1")
            md.digest(sig.toByteArray())
        }
    }
}
