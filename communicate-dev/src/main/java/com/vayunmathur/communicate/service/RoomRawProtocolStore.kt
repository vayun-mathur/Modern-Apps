package com.vayunmathur.communicate.service

import android.util.Base64
import com.vayunmathur.communicate.data.signal.SignalDatabase
import com.vayunmathur.communicate.data.signal.SignalE2EIdentity
import com.vayunmathur.communicate.data.signal.SignalE2EKyberPreKey
import com.vayunmathur.communicate.data.signal.SignalE2EKyberUsedBaseKey
import com.vayunmathur.communicate.data.signal.SignalE2EPreKey
import com.vayunmathur.communicate.data.signal.SignalE2ESenderKey
import com.vayunmathur.communicate.data.signal.SignalE2ESession
import com.vayunmathur.communicate.data.signal.SignalE2ESignedPreKey
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.runBlocking

/**
 * Room-backed [RawProtocolStore] running in the main process with zero `libsignal` imports.
 *
 * Session sender-chain checks delegate to [SignalCryptoClient.sessionHasSenderChain] so the main
 * process never loads `libsignal_jni.so`.
 */
class RoomRawProtocolStore(
    private val db: SignalDatabase,
    private val onIdentityChanged: (String, ByteArray) -> Unit = { _, _ -> },
) : RawProtocolStore {

    private val replayLock = Any()

    // Required non-main blocking bridge for synchronous Binder callback / store reads.
    private fun <T> runDao(block: suspend () -> T): T = runBlocking { block() }

    // -- Identity --

    override fun saveIdentity(name: String, keyBytes: ByteArray): Boolean = runDao {
        val existing = db.e2eIdentityDao().get(name)
        val changed = existing != null && !existing.identityKey.contentEquals(keyBytes)
        db.e2eIdentityDao().insert(SignalE2EIdentity(address = name, identityKey = keyBytes))
        changed
    }

    override fun isTrustedIdentity(name: String, keyBytes: ByteArray, isSending: Boolean): Boolean {
        val stored = runDao { db.e2eIdentityDao().get(name) } ?: return true
        if (stored.identityKey.contentEquals(keyBytes)) return true
        onIdentityChanged(name, keyBytes)
        return false
    }

    override fun getIdentity(name: String): ByteArray? =
        runDao { db.e2eIdentityDao().get(name) }?.identityKey

    // -- Session --

    override fun loadSession(name: String, deviceId: Int): ByteArray? =
        runDao { db.e2eSessionDao().get(name, deviceId) }?.record

    override fun listSessionDeviceIds(name: String): List<Int> =
        runDao { db.e2eSessionDao().getSubDeviceIds(name) }

    override fun getSubDeviceSessions(name: String): List<Int> =
        listSessionDeviceIds(name).filter { it != 1 && containsSession(name, it) }

    override fun storeSession(name: String, deviceId: Int, recordBytes: ByteArray) {
        runDao {
            db.e2eSessionDao().insert(
                SignalE2ESession(address = name, deviceId = deviceId, record = recordBytes),
            )
        }
    }

    override fun containsSession(name: String, deviceId: Int): Boolean {
        val record = loadSession(name, deviceId) ?: return false
        if (record.isEmpty()) return false
        return try {
            SignalCryptoClient.sessionHasSenderChain(record)
        } catch (expected: Exception) {
            Log.status(TAG, "unreadable session record during containsSession for $name:$deviceId", expected)
            false
        }
    }

    override fun deleteSession(name: String, deviceId: Int) {
        runDao { db.e2eSessionDao().delete(name, deviceId) }
    }

    override fun deleteAllSessions(name: String) {
        runDao { db.e2eSessionDao().deleteAll(name) }
    }

    // -- PreKey --

    override fun loadPreKey(preKeyId: Int): ByteArray? =
        runDao { db.e2ePreKeyDao().get(preKeyId) }?.record

    override fun storePreKey(preKeyId: Int, recordBytes: ByteArray) {
        runDao { db.e2ePreKeyDao().insert(SignalE2EPreKey(id = preKeyId, record = recordBytes)) }
    }

    override fun containsPreKey(preKeyId: Int): Boolean =
        runDao { db.e2ePreKeyDao().exists(preKeyId) }

    override fun removePreKey(preKeyId: Int) {
        runDao { db.e2ePreKeyDao().delete(preKeyId) }
    }

    // -- SignedPreKey --

    override fun loadSignedPreKey(signedPreKeyId: Int): ByteArray? =
        runDao { db.e2eSignedPreKeyDao().get(signedPreKeyId) }?.record

    override fun loadSignedPreKeys(): List<ByteArray> =
        runDao { db.e2eSignedPreKeyDao().getAll() }.map { it.record }

    override fun storeSignedPreKey(signedPreKeyId: Int, recordBytes: ByteArray) {
        runDao {
            db.e2eSignedPreKeyDao().insert(SignalE2ESignedPreKey(id = signedPreKeyId, record = recordBytes))
        }
    }

    override fun containsSignedPreKey(signedPreKeyId: Int): Boolean =
        runDao { db.e2eSignedPreKeyDao().exists(signedPreKeyId) }

    override fun removeSignedPreKey(signedPreKeyId: Int) {
        runDao { db.e2eSignedPreKeyDao().delete(signedPreKeyId) }
    }

    // -- KyberPreKey --

    override fun loadKyberPreKey(kyberPreKeyId: Int): ByteArray? =
        runDao { db.e2eKyberPreKeyDao().get(kyberPreKeyId) }?.record

    override fun loadKyberPreKeys(): List<ByteArray> =
        runDao { db.e2eKyberPreKeyDao().getAll() }.map { it.record }

    override fun storeKyberPreKey(kyberPreKeyId: Int, recordBytes: ByteArray, lastResort: Boolean) {
        runDao {
            db.e2eKyberPreKeyDao().insert(
                SignalE2EKyberPreKey(id = kyberPreKeyId, record = recordBytes, lastResort = lastResort),
            )
        }
    }

    override fun containsKyberPreKey(kyberPreKeyId: Int): Boolean =
        runDao { db.e2eKyberPreKeyDao().exists(kyberPreKeyId) }

    override fun markKyberPreKeyUsed(kyberPreKeyId: Int, signedPreKeyId: Int, baseKeySerialized: ByteArray) {
        synchronized(replayLock) {
            runDao {
                val stored = db.e2eKyberPreKeyDao().get(kyberPreKeyId) ?: return@runDao
                if (!stored.lastResort) {
                    db.e2eKyberPreKeyDao().delete(kyberPreKeyId)
                    db.e2eKyberUsedBaseKeyDao().deleteForKyberPreKey(kyberPreKeyId)
                    return@runDao
                }
                val baseKeyB64 = Base64.encodeToString(baseKeySerialized, Base64.NO_WRAP)
                val seen = db.e2eKyberUsedBaseKeyDao().exists(kyberPreKeyId, signedPreKeyId, baseKeyB64)
                if (seen) {
                    throw ReusedKyberBaseKeyException(
                        "kyber pre-key $kyberPreKeyId already used with signed pre-key $signedPreKeyId " +
                            "and this base key",
                    )
                }
                db.e2eKyberUsedBaseKeyDao().insert(
                    SignalE2EKyberUsedBaseKey(
                        kyberPreKeyId = kyberPreKeyId,
                        signedPreKeyId = signedPreKeyId,
                        baseKeyB64 = baseKeyB64,
                    ),
                )
            }
        }
    }

    // -- SenderKey --

    override fun storeSenderKey(name: String, deviceId: Int, distributionId: String, recordBytes: ByteArray) {
        runDao {
            db.e2eSenderKeyDao().insert(
                SignalE2ESenderKey(
                    address = name,
                    deviceId = deviceId,
                    distributionId = distributionId,
                    record = recordBytes,
                ),
            )
        }
    }

    override fun loadSenderKey(name: String, deviceId: Int, distributionId: String): ByteArray? =
        runDao { db.e2eSenderKeyDao().get(name, deviceId, distributionId) }?.record

    private companion object {
        const val TAG = "RoomRawProtocolStore"
    }
}
