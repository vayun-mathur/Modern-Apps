package com.vayunmathur.communicate.service

/**
 * Exception-safe JNI callback bridge passed into `communicate_signal_pq` so Rust protocol
 * operations read and persist E2EE state in [RawProtocolStore] (Room) without letting Java
 * exceptions escape across JNI.
 */
@Suppress("unused")
internal class SignalStoreCallback(
    private val store: RawProtocolStore,
) {
    fun saveIdentity(name: String, keyBytes: ByteArray): Boolean =
        store.saveIdentity(name, keyBytes)

    fun isTrustedIdentity(name: String, keyBytes: ByteArray, isSending: Boolean): Boolean =
        store.isTrustedIdentity(name, keyBytes, isSending)

    fun getIdentity(name: String): ByteArray? =
        store.getIdentity(name)

    fun loadSession(name: String, deviceId: Int): ByteArray? =
        store.loadSession(name, deviceId)

    fun storeSession(name: String, deviceId: Int, recordBytes: ByteArray) =
        store.storeSession(name, deviceId, recordBytes)

    fun loadPreKey(preKeyId: Int): ByteArray? =
        store.loadPreKey(preKeyId)

    fun storePreKey(preKeyId: Int, recordBytes: ByteArray) =
        store.storePreKey(preKeyId, recordBytes)

    fun removePreKey(preKeyId: Int) =
        store.removePreKey(preKeyId)

    fun loadSignedPreKey(signedPreKeyId: Int): ByteArray? =
        store.loadSignedPreKey(signedPreKeyId)

    fun storeSignedPreKey(signedPreKeyId: Int, recordBytes: ByteArray) =
        store.storeSignedPreKey(signedPreKeyId, recordBytes)

    fun loadKyberPreKey(kyberPreKeyId: Int): ByteArray? =
        store.loadKyberPreKey(kyberPreKeyId)

    fun storeKyberPreKey(kyberPreKeyId: Int, recordBytes: ByteArray) =
        store.storeKyberPreKey(kyberPreKeyId, recordBytes)

    fun markKyberPreKeyUsed(kyberPreKeyId: Int, signedPreKeyId: Int, baseKeySerialized: ByteArray): Int =
        try {
            store.markKyberPreKeyUsed(kyberPreKeyId, signedPreKeyId, baseKeySerialized)
            RC_OK
        } catch (_: ReusedKyberBaseKeyException) {
            RC_REUSED_BASE_KEY
        } catch (_: ReusedBaseKeyException) {
            RC_REUSED_BASE_KEY
        } catch (_: Throwable) {
            RC_ERROR
        }

    fun storeSenderKey(name: String, deviceId: Int, distributionId: String, recordBytes: ByteArray) =
        store.storeSenderKey(name, deviceId, distributionId, recordBytes)

    fun loadSenderKey(name: String, deviceId: Int, distributionId: String): ByteArray? =
        store.loadSenderKey(name, deviceId, distributionId)

    private companion object {
        const val RC_OK = 0
        const val RC_REUSED_BASE_KEY = 1
        const val RC_ERROR = 2
    }
}
