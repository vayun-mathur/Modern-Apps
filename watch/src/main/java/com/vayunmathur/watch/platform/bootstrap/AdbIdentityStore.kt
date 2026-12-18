package com.vayunmathur.watch.platform.bootstrap

import android.content.Context
import com.vayunmathur.watch.domain.bootstrap.AdbIdentity
import com.vayunmathur.watch.domain.bootstrap.SelfSignedCert
import java.io.File
import java.security.KeyFactory
import java.security.KeyPair
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

/**
 * Persists the bootstrap ADB identity in app-private files (DER key material,
 * never preferences): adbd trusts this key after pairing once, so regenerating
 * it would require re-pairing on every bootstrap. Writes are atomic via a
 * sibling `.tmp` file, and [loadOrCreateCertificate] verifies that any loaded
 * certificate matches [identity]'s public key so a regenerated keypair can
 * never pair with a stale certificate.
 */
object AdbIdentityStore {
    fun loadOrCreate(context: Context): AdbIdentity {
        val dir = File(context.applicationContext.filesDir, "bootstrap").apply { mkdirs() }
        val privateFile = File(dir, "adb_key.pkcs8")
        val publicFile = File(dir, "adb_key.pub")
        if (privateFile.isFile && publicFile.isFile) {
            runCatching {
                val factory = KeyFactory.getInstance("RSA")
                val privateKey =
                    factory.generatePrivate(PKCS8EncodedKeySpec(privateFile.readBytes())) as RSAPrivateKey
                val publicKey =
                    factory.generatePublic(X509EncodedKeySpec(publicFile.readBytes())) as RSAPublicKey
                return AdbIdentity(KeyPair(publicKey, privateKey))
            }
        }
        val identity = AdbIdentity.generate()
        writeAtomically(privateFile, identity.keyPair.private.encoded)
        writeAtomically(publicFile, identity.keyPair.public.encoded)
        File(dir, "adb_cert.der").delete()
        return identity
    }

    /**
     * The TLS certificate for the ADB identity key, created once and persisted
     * beside the key: adbd pairs the certificate's public key, so rotating it
     * would read as a new, unpaired phone.
     */
    fun loadOrCreateCertificate(
        context: Context,
        identity: AdbIdentity,
    ): X509Certificate {
        val dir = File(context.applicationContext.filesDir, "bootstrap").apply { mkdirs() }
        val certFile = File(dir, "adb_cert.der")
        if (certFile.isFile) {
            runCatching {
                val loaded =
                    CertificateFactory
                        .getInstance("X.509")
                        .generateCertificate(certFile.readBytes().inputStream()) as X509Certificate
                if (loaded.publicKey == identity.keyPair.public) return loaded
            }
        }
        val certificate = SelfSignedCert.create(identity.keyPair)
        writeAtomically(certFile, certificate.encoded)
        return certificate
    }

    private fun writeAtomically(
        target: File,
        bytes: ByteArray,
    ) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
    }
}
