package com.vayunmathur.library.wearlink

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom

/** Handshake message stage, domain-separated into each handshake token. */
enum class HandshakeStage(val wire: String) {
    /** Initiator -> Acceptor initial HELLO. */
    INIT_HELLO("init_hello"),

    /** Acceptor -> Initiator challenge/response HELLO_ACK. */
    ACCEPT_ACK("accept_ack"),

    /** Initiator -> Acceptor confirmation proving liveness against the acceptor's nonce. */
    INIT_CONFIRM("init_confirm"),
}

/**
 * Capability/presence discovery + trust handshake.
 *
 * Discovery replaces CapabilityClient: a bonded peer is a candidate merely
 * by accepting our RFCOMM UUID; presence is only proven when the handshake
 * completes for our [appId]. The string that used to be a GMS capability
 * (`appstore_wear_store`, `calendar_wear_companion`, …) is reused verbatim as
 * the WearLink appId, so per-app isolation is unchanged.
 *
 * Trust model (honest): Bluetooth bonding proves *this paired device* and
 * encrypts the link; it does not prove which app is on the other end. So the
 * handshake additionally requires (a) equal appId, (b) a 3-way token exchange
 * bound to the APK signing certificate, sender role, handshake stage, appId,
 * and fixed-size session nonces. Each side derives its expected token from
 * *its own* PackageManager signing certificate, so a peer signed by a
 * different key (or unsigned/spoofed with no knowledge of the session nonce)
 * fails. The 3-way challenge-confirmation stops replay of a captured hello
 * into a later session. Limitation, stated plainly: an APK's certificate is
 * public, so a malicious app already installed on the already-bonded watch
 * could compute a token — the handshake is app identity + anti-cross-talk /
 * anti-replay, not a substitute for the bonded, user-paired device trust
 * underneath it. No stronger proof is available to a third-party app: the APK
 * signing *private* key is not accessible to app code, so challenge-signing
 * is impossible.
 */
object WearLinkHandshake {
    const val NONCE_BYTES = 16

    fun newNonce(random: SecureRandom = SecureRandom()): ByteArray =
        ByteArray(NONCE_BYTES).also { random.nextBytes(it) }

    /** SHA-256 hex of the DER signing certificate. */
    fun certHashHex(certBytes: ByteArray): String = sha256Hex(certBytes)

    fun token(
        certHashHex: String,
        peerNonce: ByteArray,
        appId: String,
        role: WearLinkRole? = null,
        stage: HandshakeStage = HandshakeStage.INIT_HELLO,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        updateField(digest, hexToBytes(certHashHex))
        updateField(digest, stage.wire.encodeToByteArray())
        updateField(digest, (role?.wire ?: "").encodeToByteArray())
        updateField(digest, appId.encodeToByteArray())
        updateField(digest, peerNonce)
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun updateField(digest: MessageDigest, bytes: ByteArray) {
        val len = bytes.size
        digest.update(((len ushr 24) and 0xFF).toByte())
        digest.update(((len ushr 16) and 0xFF).toByte())
        digest.update(((len ushr 8) and 0xFF).toByte())
        digest.update((len and 0xFF).toByte())
        digest.update(bytes)
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.lowercase()
        require(clean.length % 2 == 0) { "odd hex" }
        return ByteArray(clean.length / 2) {
            clean.substring(it * 2, it * 2 + 2).toInt(16).toByte()
        }
    }
}

/** Bounded LRU of recently accepted HELLO nonces to reject immediate replays. */
class SeenNonces(private val capacity: Int = 256) {
    private val seen = object : LinkedHashMap<String, Boolean>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) =
            size > capacity
    }

    /** True when [nonce] has not been seen recently (and is now recorded). */
    @Synchronized
    fun markIfNew(nonce: ByteArray): Boolean {
        val key = WearLinkHandshake.bytesToHex(nonce)
        if (seen.containsKey(key)) return false
        seen[key] = true
        return true
    }
}

/** HELLO / HELLO_ACK body. */
data class HelloMessage(
    val version: Int,
    val appId: String,
    val packageName: String,
    /** Random per-process id, kept for peer diagnostics. */
    val instanceId: String,
    val nonce: ByteArray,
    val token: String,
    /** Sender's conduit role; the receiver requires its counterpart role. */
    val role: WearLinkRole? = null,
) {
    fun encode(): ByteArray {
        val app = appId.encodeToByteArray()
        val pkg = packageName.encodeToByteArray()
        val inst = instanceId.encodeToByteArray()
        val tok = token.encodeToByteArray()
        val rol = (role?.wire ?: "").encodeToByteArray()
        val out = java.io.ByteArrayOutputStream()
        out.write(version)
        writeField(out, app); writeField(out, pkg); writeField(out, inst)
        writeField(out, nonce); writeField(out, tok); writeField(out, rol)
        return out.toByteArray()
    }

    override fun equals(other: Any?): Boolean {
        if (other !is HelloMessage) return false
        return version == other.version && appId == other.appId &&
            packageName == other.packageName && instanceId == other.instanceId &&
            nonce.contentEquals(other.nonce) && token == other.token && role == other.role
    }

    override fun hashCode(): Int = appId.hashCode() * 31 + nonce.contentHashCode()

    companion object {
        fun decode(bytes: ByteArray): HelloMessage? = runCatching {
            val input = java.io.ByteArrayInputStream(bytes)
            val version = input.read()
            val app = readField(input) ?: return null
            val pkg = readField(input) ?: return null
            val inst = readField(input) ?: return null
            val nonce = readField(input) ?: return null
            if (nonce.size != WearLinkHandshake.NONCE_BYTES) return null
            val tok = readField(input) ?: return null
            // Trailing role field; absent in a pre-role hello, which the
            // verifier then rejects wherever a role is required.
            val rol = readField(input)
            HelloMessage(
                version, app.decodeToString(), pkg.decodeToString(),
                inst.decodeToString(), nonce, tok.decodeToString(),
                rol?.decodeToString()?.let { WearLinkRole.fromWire(it) },
            )
        }.getOrNull()

        private fun writeField(out: java.io.ByteArrayOutputStream, bytes: ByteArray) {
            out.write((bytes.size ushr 8) and 0xFF); out.write(bytes.size and 0xFF)
            out.write(bytes)
        }

        private fun readField(input: java.io.ByteArrayInputStream): ByteArray? {
            val hi = input.read(); val lo = input.read()
            if (hi < 0 || lo < 0) return null
            val size = (hi shl 8) or lo
            if (size > 4096) return null
            val bytes = ByteArray(size)
            var off = 0
            while (off < size) {
                val n = input.read(bytes, off, size - off)
                if (n < 0) return null
                off += n
            }
            return bytes
        }
    }
}

/** Pure handshake verification. */
object HandshakeVerifier {
    sealed interface Result {
        data class Accepted(val peer: HelloMessage) : Result
        data class Rejected(val reason: String) : Result
    }

    /**
     * Verify a peer HELLO against our identity. [peerNonceForToken] is the
     * nonce *we* sent (for HELLO_ACK) or the peer's own nonce (for HELLO):
     * HELLO token binds the sender's nonce, ACK token binds both — here the
     * caller supplies the nonce the token was computed over. When
     * [expectedPeerRole] is given, the peer must declare exactly that role:
     * the phone accepts only a watch, the watch only a phone.
     */
    fun verify(
        hello: HelloMessage,
        expectedAppId: String,
        ownCertHashHex: String,
        tokenNonce: ByteArray,
        expectedPeerRole: WearLinkRole? = null,
        expectedStage: HandshakeStage = HandshakeStage.INIT_HELLO,
    ): Result {
        if (hello.version != WearLinkProtocol.PROTOCOL_VERSION) {
            return Result.Rejected("protocol version ${hello.version}")
        }
        if (hello.appId != expectedAppId) return Result.Rejected("app mismatch")
        if (hello.nonce.size != WearLinkHandshake.NONCE_BYTES) {
            return Result.Rejected("invalid nonce length ${hello.nonce.size}")
        }
        val expectedTokenNonceBytes = if (expectedStage == HandshakeStage.INIT_HELLO) {
            WearLinkHandshake.NONCE_BYTES
        } else {
            WearLinkHandshake.NONCE_BYTES * 2
        }
        if (tokenNonce.size != expectedTokenNonceBytes) {
            return Result.Rejected("invalid token nonce length ${tokenNonce.size}")
        }
        if (expectedPeerRole != null && hello.role != expectedPeerRole) {
            return Result.Rejected(
                "role mismatch: expected $expectedPeerRole, got ${hello.role ?: "none"}",
            )
        }
        val expected = WearLinkHandshake.token(
            ownCertHashHex,
            tokenNonce,
            expectedAppId,
            hello.role,
            expectedStage,
        )
        val ok = MessageDigest.isEqual(
            expected.encodeToByteArray(),
            hello.token.encodeToByteArray(),
        )
        return if (ok) Result.Accepted(hello) else Result.Rejected("signing token mismatch")
    }
}

/**
 * 3-way cert- and role-bound handshake wire exchange over a [WearLinkSocket]:
 *   1. Initiator -> Acceptor: `HELLO` (`INIT_HELLO`, initiator nonce)
 *   2. Acceptor -> Initiator: `HELLO_ACK` (`ACCEPT_ACK`, acceptor nonce + combined token)
 *   3. Initiator -> Acceptor: `HELLO_ACK` (`INIT_CONFIRM`, acceptor nonce + combined token)
 */
internal object HandshakeExchange {
    suspend fun performInitiator(
        socket: WearLinkSocket,
        appId: String,
        packageName: String,
        instanceId: String,
        role: WearLinkRole,
        cert: String,
    ): HelloMessage {
        val expectedPeerRole = WearLinkRolePolicy.expectedPeerRole(role)
        val nonce = WearLinkHandshake.newNonce()
        val hello = HelloMessage(
            WearLinkProtocol.PROTOCOL_VERSION,
            appId,
            packageName,
            instanceId,
            nonce,
            WearLinkHandshake.token(cert, nonce, appId, role, HandshakeStage.INIT_HELLO),
            role,
        )
        withContext(Dispatchers.IO) {
            FrameCodec.encode(WearLinkFrame(FrameType.HELLO, 0, "", hello.encode()), socket.output)
        }
        val ackFrame = withContext(Dispatchers.IO) { FrameCodec.decode(socket.input) }
            ?: throw IOException("eof in handshake")
        if (ackFrame.type != FrameType.HELLO_ACK) {
            throw IOException("unexpected frame type ${ackFrame.type} in handshake")
        }
        val ack = HelloMessage.decode(ackFrame.body) ?: throw IOException("bad hello ack")
        val combined = nonce + ack.nonce
        when (
            val result = HandshakeVerifier.verify(
                ack,
                appId,
                cert,
                combined,
                expectedPeerRole,
                HandshakeStage.ACCEPT_ACK,
            )
        ) {
            is HandshakeVerifier.Result.Rejected ->
                throw IOException("handshake rejected: ${result.reason}")
            is HandshakeVerifier.Result.Accepted -> Unit
        }
        val confirm = HelloMessage(
            WearLinkProtocol.PROTOCOL_VERSION,
            appId,
            packageName,
            instanceId,
            ack.nonce,
            WearLinkHandshake.token(cert, combined, appId, role, HandshakeStage.INIT_CONFIRM),
            role,
        )
        withContext(Dispatchers.IO) {
            FrameCodec.encode(
                WearLinkFrame(FrameType.HELLO_ACK, 0, "", confirm.encode()),
                socket.output,
            )
        }
        return ack
    }

    suspend fun performAcceptor(
        socket: WearLinkSocket,
        appId: String,
        packageName: String,
        instanceId: String,
        role: WearLinkRole,
        cert: String,
        seenHelloNonces: SeenNonces,
        reconcileBeforeAck: suspend () -> Boolean,
        isRunning: () -> Boolean,
    ): HelloMessage {
        val expectedPeerRole = WearLinkRolePolicy.expectedPeerRole(role)
        val helloFrame = withContext(Dispatchers.IO) { FrameCodec.decode(socket.input) }
            ?: throw IOException("eof in handshake")
        if (helloFrame.type != FrameType.HELLO) {
            throw IOException("unexpected frame type ${helloFrame.type} in handshake")
        }
        val hello = HelloMessage.decode(helloFrame.body) ?: throw IOException("bad hello")
        when (
            val result = HandshakeVerifier.verify(
                hello,
                appId,
                cert,
                hello.nonce,
                expectedPeerRole,
                HandshakeStage.INIT_HELLO,
            )
        ) {
            is HandshakeVerifier.Result.Rejected ->
                throw IOException("handshake rejected: ${result.reason}")
            is HandshakeVerifier.Result.Accepted -> Unit
        }
        if (!seenHelloNonces.markIfNew(hello.nonce)) {
            throw IOException("handshake rejected: replayed hello nonce")
        }
        if (!reconcileBeforeAck()) {
            throw IOException("active session still alive")
        }
        if (!isRunning()) throw IOException("node stopped")
        val ackNonce = WearLinkHandshake.newNonce()
        val combined = hello.nonce + ackNonce
        val ack = HelloMessage(
            WearLinkProtocol.PROTOCOL_VERSION,
            appId,
            packageName,
            instanceId,
            ackNonce,
            WearLinkHandshake.token(cert, combined, appId, role, HandshakeStage.ACCEPT_ACK),
            role,
        )
        withContext(Dispatchers.IO) {
            FrameCodec.encode(
                WearLinkFrame(FrameType.HELLO_ACK, 0, "", ack.encode()),
                socket.output,
            )
        }
        val confirmFrame = withContext(Dispatchers.IO) { FrameCodec.decode(socket.input) }
            ?: throw IOException("eof in handshake confirm")
        if (confirmFrame.type != FrameType.HELLO_ACK) {
            throw IOException("unexpected frame type ${confirmFrame.type} in handshake confirm")
        }
        val confirm = HelloMessage.decode(confirmFrame.body) ?: throw IOException("bad hello confirm")
        if (!confirm.nonce.contentEquals(ackNonce)) {
            throw IOException("handshake confirm nonce mismatch")
        }
        when (
            val result = HandshakeVerifier.verify(
                confirm,
                appId,
                cert,
                combined,
                expectedPeerRole,
                HandshakeStage.INIT_CONFIRM,
            )
        ) {
            is HandshakeVerifier.Result.Rejected ->
                throw IOException("handshake confirm rejected: ${result.reason}")
            is HandshakeVerifier.Result.Accepted -> Unit
        }
        return hello
    }
}
