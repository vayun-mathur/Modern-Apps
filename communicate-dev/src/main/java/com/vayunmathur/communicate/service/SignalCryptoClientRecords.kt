package com.vayunmathur.communicate.service

import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_ARCHIVE_SESSION_RECORD
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_BUILD_DECRYPTION_ERROR_PLAINTEXT
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_BUILD_KYBER_PRE_KEY_RECORD
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_BUILD_PRE_KEY_RECORD
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_BUILD_SIGNED_PRE_KEY_RECORD
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_DERIVE_GROUP_SECRET_PARAMS
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_PARSE_PRE_KEY_MESSAGE_HEADER
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_PARSE_SENDER_CERTIFICATE
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_SESSION_HAS_SENDER_CHAIN
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_SESSION_REMOTE_REGISTRATION_ID
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_SIGNED_PRE_KEY_RECORD_PUBLIC_KEY
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_ZK_BUILD_GROUP_AUTH
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_ZK_DECRYPT_GROUP_BLOB
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_ZK_DECRYPT_GROUP_UUID
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_ZK_ENCRYPT_GROUP_BLOB
import com.vayunmathur.communicate.service.SignalCryptoProtocol.TX_ZK_ENCRYPT_SERVICE_ID

/**
 * GroupsV2 (zkgroup), certificate, and record IPC methods on [SignalCryptoClient] (split for file length).
 */

fun SignalCryptoClient.deriveGroupSecretParams(masterKey32: ByteArray): GroupParamsBytes =
    if (!shouldUseBinder()) SignalCryptoEngine.deriveGroupSecretParams(masterKey32)
    else invokeBinder(TX_DERIVE_GROUP_SECRET_PARAMS, { it.writeByteArray(masterKey32) }) {
        GroupParamsBytes(it.createByteArray() ?: ByteArray(0), it.createByteArray() ?: ByteArray(0))
    }

fun SignalCryptoClient.zkEncryptServiceId(secretParamsBytes: ByteArray, aci: String): ByteArray =
    if (!shouldUseBinder()) SignalCryptoEngine.zkEncryptServiceId(secretParamsBytes, aci)
    else invokeBinder(TX_ZK_ENCRYPT_SERVICE_ID, { it.writeByteArray(secretParamsBytes); it.writeString(aci) }) {
        it.createByteArray() ?: ByteArray(0)
    }

fun SignalCryptoClient.zkEncryptGroupBlob(secretParamsBytes: ByteArray, plaintext: ByteArray): ByteArray =
    if (!shouldUseBinder()) SignalCryptoEngine.zkEncryptGroupBlob(secretParamsBytes, plaintext)
    else invokeBinder(
        TX_ZK_ENCRYPT_GROUP_BLOB,
        { it.writeByteArray(secretParamsBytes); it.writeByteArray(plaintext) },
    ) { it.createByteArray() ?: ByteArray(0) }

fun SignalCryptoClient.zkDecryptGroupBlob(secretParamsBytes: ByteArray, ciphertext: ByteArray): ByteArray =
    if (!shouldUseBinder()) SignalCryptoEngine.zkDecryptGroupBlob(secretParamsBytes, ciphertext)
    else invokeBinder(
        TX_ZK_DECRYPT_GROUP_BLOB,
        { it.writeByteArray(secretParamsBytes); it.writeByteArray(ciphertext) },
    ) { it.createByteArray() ?: ByteArray(0) }

fun SignalCryptoClient.zkDecryptGroupUuid(secretParamsBytes: ByteArray, uuidCiphertext: ByteArray): String? =
    if (!shouldUseBinder()) SignalCryptoEngine.zkDecryptGroupUuid(secretParamsBytes, uuidCiphertext)
    else invokeBinder(
        TX_ZK_DECRYPT_GROUP_UUID,
        { it.writeByteArray(secretParamsBytes); it.writeByteArray(uuidCiphertext) },
    ) { it.readString() }

@Suppress("LongParameterList")
fun SignalCryptoClient.zkBuildGroupAuth(
    serverPublicParams: ByteArray,
    secretParamsBytes: ByteArray,
    aci: String,
    pni: String,
    redemptionTimeSeconds: Long,
    credentialBytes: ByteArray,
): String =
    if (!shouldUseBinder()) {
        SignalCryptoEngine.zkBuildGroupAuth(
            serverPublicParams,
            secretParamsBytes,
            aci,
            pni,
            redemptionTimeSeconds,
            credentialBytes,
        )
    } else {
        invokeBinder(
            TX_ZK_BUILD_GROUP_AUTH,
            {
                it.writeByteArray(serverPublicParams)
                it.writeByteArray(secretParamsBytes)
                it.writeString(aci)
                it.writeString(pni)
                it.writeLong(redemptionTimeSeconds)
                it.writeByteArray(credentialBytes)
            },
        ) { it.readString().orEmpty() }
    }

fun SignalCryptoClient.parseSenderCertificate(certBytes: ByteArray): ParsedCertData =
    if (!shouldUseBinder()) SignalCryptoEngine.parseSenderCertificate(certBytes)
    else invokeBinder(TX_PARSE_SENDER_CERTIFICATE, { it.writeByteArray(certBytes) }) {
        ParsedCertData(it.createByteArray() ?: ByteArray(0), it.readLong(), it.readInt() != 0)
    }

fun SignalCryptoClient.buildDecryptionErrorPlaintext(
    originalContent: ByteArray,
    envelopeType: Int,
    timestamp: Long,
    senderDevice: Int,
): ByteArray =
    if (!shouldUseBinder()) {
        SignalCryptoEngine.buildDecryptionErrorPlaintext(originalContent, envelopeType, timestamp, senderDevice)
    } else {
        invokeBinder(
            TX_BUILD_DECRYPTION_ERROR_PLAINTEXT,
            {
                it.writeByteArray(originalContent)
                it.writeInt(envelopeType)
                it.writeLong(timestamp)
                it.writeInt(senderDevice)
            },
        ) { it.createByteArray() ?: ByteArray(0) }
    }

fun SignalCryptoClient.parsePreKeyMessageHeader(ciphertext: ByteArray): PreKeyHeaderData =
    if (!shouldUseBinder()) SignalCryptoEngine.parsePreKeyMessageHeader(ciphertext)
    else invokeBinder(TX_PARSE_PRE_KEY_MESSAGE_HEADER, { it.writeByteArray(ciphertext) }) {
        PreKeyHeaderData(it.readInt(), it.readInt(), it.readInt().takeIf { v -> v >= 0 }, it.readInt())
    }

fun SignalCryptoClient.sessionHasSenderChain(recordBytes: ByteArray): Boolean =
    if (!shouldUseBinder()) SignalCryptoEngine.sessionHasSenderChain(recordBytes)
    else invokeBinder(TX_SESSION_HAS_SENDER_CHAIN, { it.writeByteArray(recordBytes) }) { it.readInt() != 0 }

fun SignalCryptoClient.sessionRemoteRegistrationId(recordBytes: ByteArray): Int =
    if (!shouldUseBinder()) SignalCryptoEngine.sessionRemoteRegistrationId(recordBytes)
    else invokeBinder(TX_SESSION_REMOTE_REGISTRATION_ID, { it.writeByteArray(recordBytes) }) { it.readInt() }

fun SignalCryptoClient.archiveSessionRecord(recordBytes: ByteArray): ByteArray =
    if (!shouldUseBinder()) SignalCryptoEngine.archiveSessionRecord(recordBytes)
    else invokeBinder(TX_ARCHIVE_SESSION_RECORD, { it.writeByteArray(recordBytes) }) {
        it.createByteArray() ?: ByteArray(0)
    }

fun SignalCryptoClient.buildPreKeyRecord(id: Int, pub33: ByteArray, priv32: ByteArray): ByteArray =
    if (!shouldUseBinder()) SignalCryptoEngine.buildPreKeyRecord(id, pub33, priv32)
    else invokeBinder(
        TX_BUILD_PRE_KEY_RECORD,
        { it.writeInt(id); it.writeByteArray(pub33); it.writeByteArray(priv32) },
    ) { it.createByteArray() ?: ByteArray(0) }

fun SignalCryptoClient.buildSignedPreKeyRecord(
    id: Int,
    timestamp: Long,
    pub33: ByteArray,
    priv32: ByteArray,
    signature: ByteArray,
): ByteArray =
    if (!shouldUseBinder()) SignalCryptoEngine.buildSignedPreKeyRecord(id, timestamp, pub33, priv32, signature)
    else invokeBinder(
        TX_BUILD_SIGNED_PRE_KEY_RECORD,
        {
            it.writeInt(id)
            it.writeLong(timestamp)
            it.writeByteArray(pub33)
            it.writeByteArray(priv32)
            it.writeByteArray(signature)
        },
    ) { it.createByteArray() ?: ByteArray(0) }

fun SignalCryptoClient.signedPreKeyRecordPublicKey(recordBytes: ByteArray): ByteArray =
    if (!shouldUseBinder()) SignalCryptoEngine.signedPreKeyRecordPublicKey(recordBytes)
    else invokeBinder(TX_SIGNED_PRE_KEY_RECORD_PUBLIC_KEY, { it.writeByteArray(recordBytes) }) {
        it.createByteArray() ?: ByteArray(0)
    }

fun SignalCryptoClient.buildKyberPreKeyRecord(
    id: Int,
    timestamp: Long,
    pub1569: ByteArray,
    secret: ByteArray,
    signature: ByteArray,
): ByteArray =
    if (!shouldUseBinder()) SignalCryptoEngine.buildKyberPreKeyRecord(id, timestamp, pub1569, secret, signature)
    else invokeBinder(
        TX_BUILD_KYBER_PRE_KEY_RECORD,
        {
            it.writeInt(id)
            it.writeLong(timestamp)
            it.writeByteArray(pub1569)
            it.writeByteArray(secret)
            it.writeByteArray(signature)
        },
    ) { it.createByteArray() ?: ByteArray(0) }
