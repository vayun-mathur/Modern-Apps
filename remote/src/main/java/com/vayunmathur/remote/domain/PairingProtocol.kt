package com.vayunmathur.remote.domain

import java.math.BigInteger
import java.security.MessageDigest

/**
 * Android TV Remote Protocol v2 pairing wire contract (port 6467).
 *
 * Pure JVM implementation of `pairingmessage.proto` and the Polo alpha-hex
 * certificate-bound SHA-256 secret derivation.
 */
object PairingProtocol {
    const val PROTOCOL_VERSION = 2
    const val DEFAULT_PAIRING_PORT = 6467
    const val SERVICE_NAME = "com.vayunmathur.remote"

    const val STATUS_OK = 200
    const val STATUS_ERROR = 400
    const val STATUS_BAD_CONFIGURATION = 401
    const val STATUS_BAD_SECRET = 402

    const val ENCODING_TYPE_HEXADECIMAL = 3
    const val CODE_HEX_LENGTH = 6
    const val ROLE_TYPE_INPUT = 1

    private const val FIELD_PROTOCOL_VERSION = 1
    private const val FIELD_STATUS = 2
    private const val FIELD_PAIRING_REQUEST = 10
    private const val FIELD_PAIRING_REQUEST_ACK = 11
    private const val FIELD_PAIRING_OPTION = 20
    private const val FIELD_PAIRING_CONFIGURATION = 30
    private const val FIELD_PAIRING_CONFIGURATION_ACK = 31
    private const val FIELD_PAIRING_SECRET = 40
    private const val FIELD_PAIRING_SECRET_ACK = 41

    data class Encoding(
        val type: Int = ENCODING_TYPE_HEXADECIMAL,
        val symbolLength: Int = CODE_HEX_LENGTH,
    )

    sealed interface Payload {
        data class PairingRequest(
            val serviceName: String,
            val clientName: String,
        ) : Payload

        data class PairingRequestAck(
            val serverName: String,
        ) : Payload

        data class PairingOption(
            val inputEncodings: List<Encoding>,
            val outputEncodings: List<Encoding> = emptyList(),
            val preferredRole: Int = ROLE_TYPE_INPUT,
        ) : Payload

        data class PairingConfiguration(
            val encoding: Encoding,
            val clientRole: Int = ROLE_TYPE_INPUT,
        ) : Payload

        data object PairingConfigurationAck : Payload

        data class PairingSecret(
            val secret: ByteArray,
        ) : Payload {
            override fun equals(other: Any?): Boolean = other is PairingSecret && secret.contentEquals(other.secret)

            override fun hashCode(): Int = secret.contentHashCode()
        }

        data class PairingSecretAck(
            val secret: ByteArray,
        ) : Payload {
            override fun equals(other: Any?): Boolean = other is PairingSecretAck && secret.contentEquals(other.secret)

            override fun hashCode(): Int = secret.contentHashCode()
        }

        data object Unknown : Payload
    }

    data class Message(
        val protocolVersion: Int = PROTOCOL_VERSION,
        val status: Int = STATUS_OK,
        val payload: Payload = Payload.Unknown,
    )

    /** Result of verifying a user-entered 6-character hex pairing code against both RSA keys. */
    sealed interface SecretResult {
        data class Valid(
            val secret: ByteArray,
        ) : SecretResult {
            override fun equals(other: Any?): Boolean = other is Valid && secret.contentEquals(other.secret)

            override fun hashCode(): Int = secret.contentHashCode()
        }

        data object InvalidFormat : SecretResult

        data object CheckByteMismatch : SecretResult
    }

    /** Strips whitespace/hyphens and uppercases a pairing code candidate. */
    fun normalizeCode(raw: String): String =
        raw
            .trim()
            .replace(" ", "")
            .replace("-", "")
            .uppercase()

    /** True when [raw] normalizes to exactly 6 hexadecimal digits. */
    fun isValidCodeFormat(raw: String): Boolean {
        val code = normalizeCode(raw)
        return code.length == CODE_HEX_LENGTH && code.all { it in '0'..'9' || it in 'A'..'F' }
    }

    /**
     * Computes and verifies the 32-byte Polo SHA-256 pairing secret.
     *
     * Inputs hashed in order:
     * 1. client RSA modulus (unsigned big-endian bytes, no leading 0x00)
     * 2. client RSA exponent (unsigned big-endian bytes)
     * 3. server RSA modulus (unsigned big-endian bytes)
     * 4. server RSA exponent (unsigned big-endian bytes)
     * 5. last 2 bytes of the 3-byte hex pairing code (nonce)
     *
     * The first byte of the digest must match the first byte of the 3-byte code.
     */
    fun computeSecret(
        clientModulus: BigInteger,
        clientExponent: BigInteger,
        serverModulus: BigInteger,
        serverExponent: BigInteger,
        rawCode: String,
    ): SecretResult {
        val code = normalizeCode(rawCode)
        if (!isValidCodeFormat(code)) return SecretResult.InvalidFormat
        val codeBytes = hexToBytes(code)
        val digest =
            MessageDigest.getInstance("SHA-256").run {
                update(clientModulus.toUnsignedBytes())
                update(clientExponent.toUnsignedBytes())
                update(serverModulus.toUnsignedBytes())
                update(serverExponent.toUnsignedBytes())
                update(codeBytes, 1, 2)
                digest()
            }
        if (digest[0] != codeBytes[0]) return SecretResult.CheckByteMismatch
        return SecretResult.Valid(digest)
    }

    fun encode(message: Message): ByteArray =
        ProtoWire
            .Writer()
            .apply {
                writeInt32Field(FIELD_PROTOCOL_VERSION, message.protocolVersion)
                writeInt32Field(FIELD_STATUS, message.status)
                when (val p = message.payload) {
                    is Payload.PairingRequest ->
                        writeMessageField(FIELD_PAIRING_REQUEST, writeEmpty = true) {
                            writeStringField(1, p.serviceName)
                            writeStringField(2, p.clientName)
                        }
                    is Payload.PairingRequestAck ->
                        writeMessageField(FIELD_PAIRING_REQUEST_ACK, writeEmpty = true) {
                            writeStringField(1, p.serverName)
                        }
                    is Payload.PairingOption ->
                        writeMessageField(FIELD_PAIRING_OPTION, writeEmpty = true) {
                            p.inputEncodings.forEach { enc -> writeEncodingField(1, enc) }
                            p.outputEncodings.forEach { enc -> writeEncodingField(2, enc) }
                            writeInt32Field(3, p.preferredRole)
                        }
                    is Payload.PairingConfiguration ->
                        writeMessageField(FIELD_PAIRING_CONFIGURATION, writeEmpty = true) {
                            writeEncodingField(1, p.encoding)
                            writeInt32Field(2, p.clientRole)
                        }
                    Payload.PairingConfigurationAck ->
                        writeMessageField(FIELD_PAIRING_CONFIGURATION_ACK, writeEmpty = true) {}
                    is Payload.PairingSecret ->
                        writeMessageField(FIELD_PAIRING_SECRET, writeEmpty = true) {
                            writeBytesField(1, p.secret, writeEmpty = true)
                        }
                    is Payload.PairingSecretAck ->
                        writeMessageField(FIELD_PAIRING_SECRET_ACK, writeEmpty = true) {
                            writeBytesField(1, p.secret, writeEmpty = true)
                        }
                    Payload.Unknown -> Unit
                }
            }.toByteArray()

    fun decode(bytes: ByteArray): Message {
        val reader = ProtoWire.Reader(bytes)
        var version = 0
        var status = 0
        var payload: Payload = Payload.Unknown
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                FIELD_PROTOCOL_VERSION -> version = reader.readVarint().toInt()
                FIELD_STATUS -> status = reader.readVarint().toInt()
                FIELD_PAIRING_REQUEST -> payload = decodePairingRequest(reader.readBytes())
                FIELD_PAIRING_REQUEST_ACK -> payload = decodePairingRequestAck(reader.readBytes())
                FIELD_PAIRING_OPTION -> payload = decodePairingOption(reader.readBytes())
                FIELD_PAIRING_CONFIGURATION -> payload = decodePairingConfiguration(reader.readBytes())
                FIELD_PAIRING_CONFIGURATION_ACK -> {
                    reader.readBytes()
                    payload = Payload.PairingConfigurationAck
                }
                FIELD_PAIRING_SECRET -> payload = Payload.PairingSecret(decodeSecretBytes(reader.readBytes()))
                FIELD_PAIRING_SECRET_ACK -> payload = Payload.PairingSecretAck(decodeSecretBytes(reader.readBytes()))
                else -> reader.skipField(wire)
            }
        }
        return Message(protocolVersion = version, status = status, payload = payload)
    }

    private fun ProtoWire.Writer.writeEncodingField(
        fieldNumber: Int,
        encoding: Encoding,
    ) {
        writeMessageField(fieldNumber, writeEmpty = true) {
            writeInt32Field(1, encoding.type)
            writeInt32Field(2, encoding.symbolLength)
        }
    }

    private fun decodeEncoding(bytes: ByteArray): Encoding {
        val reader = ProtoWire.Reader(bytes)
        var type = 0
        var symbolLength = 0
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> type = reader.readVarint().toInt()
                2 -> symbolLength = reader.readVarint().toInt()
                else -> reader.skipField(wire)
            }
        }
        return Encoding(type = type, symbolLength = symbolLength)
    }

    private fun decodePairingRequest(bytes: ByteArray): Payload.PairingRequest {
        val reader = ProtoWire.Reader(bytes)
        var service = ""
        var client = ""
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> service = reader.readString()
                2 -> client = reader.readString()
                else -> reader.skipField(wire)
            }
        }
        return Payload.PairingRequest(serviceName = service, clientName = client)
    }

    private fun decodePairingRequestAck(bytes: ByteArray): Payload.PairingRequestAck {
        val reader = ProtoWire.Reader(bytes)
        var server = ""
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> server = reader.readString()
                else -> reader.skipField(wire)
            }
        }
        return Payload.PairingRequestAck(serverName = server)
    }

    private fun decodePairingOption(bytes: ByteArray): Payload.PairingOption {
        val reader = ProtoWire.Reader(bytes)
        val inputs = mutableListOf<Encoding>()
        val outputs = mutableListOf<Encoding>()
        var role = 0
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> inputs += decodeEncoding(reader.readBytes())
                2 -> outputs += decodeEncoding(reader.readBytes())
                3 -> role = reader.readVarint().toInt()
                else -> reader.skipField(wire)
            }
        }
        return Payload.PairingOption(inputs, outputs, role)
    }

    private fun decodePairingConfiguration(bytes: ByteArray): Payload.PairingConfiguration {
        val reader = ProtoWire.Reader(bytes)
        var encoding = Encoding()
        var role = 0
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> encoding = decodeEncoding(reader.readBytes())
                2 -> role = reader.readVarint().toInt()
                else -> reader.skipField(wire)
            }
        }
        return Payload.PairingConfiguration(encoding, role)
    }

    private fun decodeSecretBytes(bytes: ByteArray): ByteArray {
        val reader = ProtoWire.Reader(bytes)
        var secret = ByteArray(0)
        while (reader.hasRemaining()) {
            val (field, wire) = reader.readTag() ?: break
            when (field) {
                1 -> secret = reader.readBytes()
                else -> reader.skipField(wire)
            }
        }
        return secret
    }

    internal fun BigInteger.toUnsignedBytes(): ByteArray {
        val raw = toByteArray()
        return if (raw.size > 1 && raw[0] == 0.toByte()) raw.copyOfRange(1, raw.size) else raw
    }

    private fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
}
