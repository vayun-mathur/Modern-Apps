package com.vayunmathur.email.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins the platform-backup secret handling: the payload that leaves the
 * device must carry account config with no secret material, and a
 * restored account must come back present-but-credential-less
 * ([needsReauth]) rather than holding a transferred sealed blob that
 * this device's Keystore cannot decrypt.
 */
class EmailBackupTest {

    private fun liveAccount() = EmailAccount(
        email = "me@example.com",
        accessToken = "ACCESS_TOKEN_SECRET",
        refreshToken = "REFRESH_TOKEN_SECRET",
        expiresAt = 999L,
        provider = "custom",
        imapHost = "imap.example.com",
        imapPort = 993,
        imapUseSsl = true,
        smtpHost = "smtp.example.com",
        smtpPort = 465,
        smtpUseSsl = true,
        username = "me-login",
        authType = "password",
        passwordEncrypted = byteArrayOf(1, 2, 3, 4),
        passwordIv = byteArrayOf(5, 6, 7, 8),
        signature = "-- Me",
        allowInsecureCertificates = true,
    )

    @Test
    fun `encoded payload contains no secrets`() {
        val payload = EmailBackupPayload(
            accounts = listOf(liveAccount().toBackupAccount()),
            folders = listOf(EmailFolder("me@example.com", "INBOX", "INBOX")),
            blockedSenders = listOf("spam@example.com"),
        )
        val encoded = EmailBackupCodec.encode(payload)
        assertFalse(encoded.contains("ACCESS_TOKEN_SECRET"), encoded)
        assertFalse(encoded.contains("REFRESH_TOKEN_SECRET"), encoded)
        assertFalse(encoded.contains("passwordEncrypted"), encoded)
        assertFalse(encoded.contains("passwordIv"), encoded)
        assertFalse(encoded.contains("accessToken"), encoded)
        assertFalse(encoded.contains("refreshToken"), encoded)
    }

    @Test
    fun `round trip preserves config and clears credentials`() {
        val payload = EmailBackupPayload(
            accounts = listOf(liveAccount().toBackupAccount()),
            folders = listOf(EmailFolder("me@example.com", "INBOX", "INBOX")),
            blockedSenders = listOf("spam@example.com"),
        )
        val decoded = EmailBackupCodec.decode(EmailBackupCodec.encode(payload))
        assertEquals(payload, decoded)

        val restored = decoded!!.accounts.single().toRestoredAccount()
        assertEquals("me@example.com", restored.email)
        assertEquals("imap.example.com", restored.imapHost)
        assertEquals(993, restored.imapPort)
        assertEquals("smtp.example.com", restored.smtpHost)
        assertEquals("me-login", restored.username)
        assertEquals("-- Me", restored.signature)
        assertTrue(restored.allowInsecureCertificates)
        assertEquals("", restored.accessToken)
        assertNull(restored.refreshToken)
        assertEquals(0L, restored.expiresAt)
        assertNull(restored.passwordEncrypted)
        assertNull(restored.passwordIv)
        assertTrue(restored.needsReauth())
        assertEquals("INBOX", decoded.folders.single().fullName)
        assertEquals(listOf("spam@example.com"), decoded.blockedSenders)
    }

    @Test
    fun `live password account does not need reauth`() {
        assertFalse(liveAccount().needsReauth())
    }

    @Test
    fun `live oauth account with tokens does not need reauth`() {
        val oauth = liveAccount().copy(
            authType = "oauth2",
            passwordEncrypted = null,
            passwordIv = null,
        )
        assertFalse(oauth.needsReauth())
        assertTrue(oauth.copy(accessToken = "", refreshToken = null).needsReauth())
    }

    @Test
    fun `corrupt payload decodes to null`() {
        assertNull(EmailBackupCodec.decode("not json"))
        assertNull(EmailBackupCodec.decode(""))
    }
}
