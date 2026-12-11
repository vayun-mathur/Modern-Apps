package com.vayunmathur.uniflix.data

@kotlinx.serialization.Serializable
internal data class WidevineResponse(
    val keyRequest: String,
    val provisionRequest: String,
    val duid: String,
    val sessionId: String,
    val securityLevel: String,
)

/**
 * Platform Widevine CDM access for `__udrm_widevine_keyrequest`.
 *
 * Returns a *key* request (`MediaDrm.getKeyRequest`, streaming type), never
 * a provision request: provisioning asks the CDM to (re)provision the device
 * and its payload is a certificate request, not the challenge providers
 * (WidevineAppIdAuthData) sign. The whole CDM lifecycle is serialized on
 * [lock] — MediaDrm is not safe for concurrent use across engine workers —
 * and the session is always closed, then the CDM released. Where no CDM
 * exists the call fails with a clean "unavailable" message, not a host
 * stack, so plugins can catch it and fall back.
 */
object WidevineBridge {
    private val widevineUuid = java.util.UUID(-0x121074568629b532L, -0x5c37d8232ae2de13L)
    private val lock = Any()

    private class Session(
        val drm: android.media.MediaDrm,
        val sessionId: ByteArray,
    ) {
        var crypto: android.media.MediaDrm.CryptoSession? = null
    }

    private val sessions = mutableMapOf<String, Session>()

    /** Open-session count, for tests and diagnostics. */
    internal fun openSessionCount(): Int = synchronized(lock) { sessions.size }

    private fun sessionKey(sessionId: ByteArray): String =
        android.util.Base64.encodeToString(sessionId, android.util.Base64.NO_WRAP)

    private fun session(sessionId: ByteArray): Session = synchronized(lock) {
        sessions[sessionKey(sessionId)]
            ?: throw IllegalStateException("Widevine CDM session is not open (key request first)")
    }

    internal fun cryptoSession(sessionId: ByteArray): android.media.MediaDrm.CryptoSession {
        val session = session(sessionId)
        return session.crypto ?: synchronized(lock) {
            session.crypto ?: session.drm.getCryptoSession(
                session.sessionId, "AES/CBC/PKCS5Padding", "HmacSHA256",
            ).also { session.crypto = it }
        }
    }

    internal fun provideKeyResponse(sessionId: ByteArray, keyResponse: ByteArray) {
        val session = session(sessionId)
        synchronized(lock) { session.drm.provideKeyResponse(session.sessionId, keyResponse) }
    }

    internal fun closeSession(sessionId: ByteArray) {
        val session = synchronized(lock) { sessions.remove(sessionKey(sessionId)) } ?: return
        runCatching { session.drm.closeSession(session.sessionId) }
        @Suppress("DEPRECATION")
        runCatching { session.drm.release() }
    }

    fun keyRequestJson(): String = synchronized(lock) {
        if (sessions.size >= MAX_WIDEVINE_SESSIONS_GLOBAL) {
            throw IllegalStateException(
                "Widevine CDM session limit reached ($MAX_WIDEVINE_SESSIONS_GLOBAL open)",
            )
        }
        val drm = runCatching { android.media.MediaDrm(widevineUuid) }.getOrElse {
            throw IllegalStateException("Widevine CDM unavailable: ${it.message}")
        }
        var openedSessionId: ByteArray? = null
        var registered = false
        try {
            val level = runCatching { drm.getPropertyString("securityLevel") }.getOrDefault("")
            val systemId = runCatching {
                drm.getPropertyByteArray("deviceUniqueId")
            }.getOrDefault(ByteArray(0))
            val sessionId = runCatching { drm.openSession() }.getOrElse {
                throw IllegalStateException("Widevine CDM unavailable: ${it.message}")
            }
            openedSessionId = sessionId
            // A provisioning request and a streaming key request are
            // different CDM byte strings (provisioning proves the device;
            // a key request asks for content keys). Return both, plus the
            // session id, so callers never substitute one for another.
            val provisionRequest = runCatching { drm.getProvisionRequest().data }
                .getOrDefault(ByteArray(0))
            val keyRequest = runCatching {
                drm.getKeyRequest(
                    sessionId,
                    null,
                    "",
                    android.media.MediaDrm.KEY_TYPE_STREAMING,
                    null,
                ).data
            }.getOrElse {
                throw IllegalStateException("Widevine key request failed: ${it.message}")
            }
            val b64 = android.util.Base64.NO_WRAP
            val encoded = bridgeJson.encodeToString(
                WidevineResponse.serializer(),
                WidevineResponse(
                    keyRequest = android.util.Base64.encodeToString(keyRequest, b64),
                    provisionRequest = android.util.Base64.encodeToString(provisionRequest, b64),
                    duid = android.util.Base64.encodeToString(systemId, b64),
                    sessionId = android.util.Base64.encodeToString(sessionId, b64),
                    securityLevel = level,
                ),
            )
            // Keep the session open: a following __uwv_provide loads the
            // key response into this session and __uwv_* crypto runs on
            // it. Register only after encoding succeeds so a serialization
            // failure cannot leave a released MediaDrm in the global map.
            sessions[sessionKey(sessionId)] = Session(drm, sessionId)
            registered = true
            encoded
        } finally {
            if (!registered) {
                openedSessionId?.let { sid -> runCatching { drm.closeSession(sid) } }
                @Suppress("DEPRECATION")
                runCatching { drm.release() }
            }
        }
    }
}

/** Production [WidevineCrypto] over the sessions [WidevineBridge] keeps open. */
object WidevineBridgeCrypto : WidevineCrypto {
    override fun provideKeyResponse(sessionId: ByteArray, keyResponse: ByteArray) =
        WidevineBridge.provideKeyResponse(sessionId, keyResponse)

    override fun encrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, plain: ByteArray): ByteArray =
        WidevineBridge.cryptoSession(sessionId).encrypt(keyId, plain, iv)

    override fun decrypt(sessionId: ByteArray, keyId: ByteArray, iv: ByteArray, cipher: ByteArray): ByteArray =
        WidevineBridge.cryptoSession(sessionId).decrypt(keyId, cipher, iv)

    override fun sign(sessionId: ByteArray, keyId: ByteArray, data: ByteArray): ByteArray =
        WidevineBridge.cryptoSession(sessionId).sign(keyId, data)

    override fun verify(sessionId: ByteArray, keyId: ByteArray, data: ByteArray, signature: ByteArray): Boolean =
        WidevineBridge.cryptoSession(sessionId).verify(keyId, data, signature)

    override fun closeSession(sessionId: ByteArray) = WidevineBridge.closeSession(sessionId)
}
