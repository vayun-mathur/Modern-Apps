package com.vayunmathur.everysync.core.network

import com.vayunmathur.everysync.core.crypto.AesGcm
import com.vayunmathur.everysync.core.crypto.BundleFraming

/**
 * Production `PqcCrypto` on desktop JVM: JDK Panama FFM binding to the
 * `e2ee_pqc` C ABI ([PqcPanamaLib]) for keygen/encaps/decaps/sign/verify,
 * Kotlin-side seal framing on the shared `AesGcm` actual.
 *
 * Seal layout (byte-identical to Android `Pqc.encryptTo`):
 * `[4B encapLen BE][encap(1088)][aes]` where `aes = [12B iv][ct||tag]`.
 * The AES key is the 32B shared secret straight from `pqc_kem_encaps`
 * (the Rust `concat_kdf_sha256` already ran inside `mlkem_encaps_der`).
 */
class JvmPqcCrypto(
    private val native: PqcPanamaLib = PqcPanamaLib.load(),
) : PqcCrypto {

    override fun generateKem(): Pair<ByteArray, ByteArray> = native.kemKeygen()

    override fun generateDsa(): Pair<ByteArray, ByteArray> = native.dsaKeygen()

    override fun bundle(kemPub: ByteArray, dsaPub: ByteArray): ByteArray =
        BundleFraming.prefix(kemPub, dsaPub)

    override fun splitBundle(bundle: ByteArray): Pair<ByteArray, ByteArray>? =
        BundleFraming.unprefix(bundle)

    override fun seal(bundle: ByteArray, data: ByteArray): ByteArray {
        val (kemPub, _) = BundleFraming.unprefix(bundle) ?: error("malformed bundle")
        val (encap, ss) = native.kemEncaps(kemPub)
        try {
            val aes = AesGcm.encrypt(ss, data)
            return BundleFraming.prefix(encap, aes)
        } finally {
            ss.fill(0)
        }
    }

    override fun decrypt(kemPrivate: ByteArray, data: ByteArray): ByteArray {
        val (encap, aes) = BundleFraming.unprefix(data) ?: error("malformed sealed blob")
        val ss = native.kemDecaps(kemPrivate, encap)
        try {
            return AesGcm.decrypt(ss, aes)
        } finally {
            ss.fill(0)
        }
    }

    override fun sign(dsaPrivate: ByteArray, data: ByteArray): ByteArray =
        native.dsaSign(dsaPrivate, data)

    override fun verify(publicBundle: ByteArray, data: ByteArray, signature: ByteArray): Boolean =
        runCatching {
            val (_, dsaPub) = BundleFraming.unprefix(publicBundle) ?: return false
            native.dsaVerify(dsaPub, data, signature) == 1
        }.getOrDefault(false)
}
