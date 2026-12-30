package com.vayunmathur.communicate.service

/**
 * Pure-bytes protocol store interface bridging the main process's SQLCipher/Room database to the
 * isolated `libsignal` worker process without importing any `org.signal.libsignal.*` types.
 */
interface RawProtocolStore {
    // -- Identity --

    /** Save [keyBytes] for [name]; returns true when an existing different key was replaced. */
    fun saveIdentity(name: String, keyBytes: ByteArray): Boolean

    /** Trust-on-first-use check; returns false when [name] already holds a different key. */
    fun isTrustedIdentity(name: String, keyBytes: ByteArray, isSending: Boolean): Boolean

    /** Stored serialized identity key for [name], or null if unknown. */
    fun getIdentity(name: String): ByteArray?

    // -- Session --

    fun loadSession(name: String, deviceId: Int): ByteArray?

    /** Raw device ids present in storage for [name] (without checking sender-chain state). */
    fun listSessionDeviceIds(name: String): List<Int>

    /** Sub-device ids (excluding device 1) with an active sender chain. */
    fun getSubDeviceSessions(name: String): List<Int>

    fun storeSession(name: String, deviceId: Int, recordBytes: ByteArray)

    fun containsSession(name: String, deviceId: Int): Boolean

    fun deleteSession(name: String, deviceId: Int)

    fun deleteAllSessions(name: String)

    // -- PreKey --

    fun loadPreKey(preKeyId: Int): ByteArray?

    fun storePreKey(preKeyId: Int, recordBytes: ByteArray)

    fun containsPreKey(preKeyId: Int): Boolean

    fun removePreKey(preKeyId: Int)

    // -- SignedPreKey --

    fun loadSignedPreKey(signedPreKeyId: Int): ByteArray?

    fun loadSignedPreKeys(): List<ByteArray>

    fun storeSignedPreKey(signedPreKeyId: Int, recordBytes: ByteArray)

    fun containsSignedPreKey(signedPreKeyId: Int): Boolean

    fun removeSignedPreKey(signedPreKeyId: Int)

    // -- KyberPreKey --

    fun loadKyberPreKey(kyberPreKeyId: Int): ByteArray?

    fun loadKyberPreKeys(): List<ByteArray>

    fun storeKyberPreKey(kyberPreKeyId: Int, recordBytes: ByteArray, lastResort: Boolean = false)

    fun containsKyberPreKey(kyberPreKeyId: Int): Boolean

    /**
     * Consume a one-time Kyber pre-key or record `(kyberPreKeyId, signedPreKeyId, baseKeySerialized)`
     * for a last-resort key; throws [ReusedKyberBaseKeyException] on replay.
     */
    fun markKyberPreKeyUsed(kyberPreKeyId: Int, signedPreKeyId: Int, baseKeySerialized: ByteArray)

    // -- SenderKey --

    fun storeSenderKey(name: String, deviceId: Int, distributionId: String, recordBytes: ByteArray)

    fun loadSenderKey(name: String, deviceId: Int, distributionId: String): ByteArray?
}
