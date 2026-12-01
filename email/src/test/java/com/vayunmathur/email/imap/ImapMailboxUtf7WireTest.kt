package com.vayunmathur.email.imap

import com.vayunmathur.email.network.imap.ImapClient
import com.vayunmathur.email.network.imap.RawImapConnection
import com.vayunmathur.email.platform.EmailManager
import com.vayunmathur.email.platform.ServerConfig
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression: LIST decodes modified UTF-7 mailbox names (RFC 3501 §5.1.3),
 * e.g. wire `Caf&AOk-` is stored/displayed as `Café`. SELECT/EXAMINE must
 * re-encode that stored name on the wire; sending it raw through the
 * US-ASCII wire writer turned `é` into `?` (`SELECT "Caf?"`), so every
 * sync of a non-ASCII folder failed with NO on real servers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImapMailboxUtf7WireTest {

    private lateinit var server: FakeImapServer

    @BeforeTest
    fun startServer() {
        server = FakeImapServer()
        server.start()
    }

    @AfterTest
    fun stopServer() = server.close()

    private fun config() = ServerConfig("127.0.0.1", server.port, useSsl = false)
    private val auth = EmailManager.AuthType.Password("secret")

    @Test
    fun `select and examine re-encode non-ascii mailbox as modified utf7`() {
        RawImapConnection(config()).use { conn ->
            conn.connect()
            conn.login("me@x.com", "secret")
            conn.select("Café")
            conn.examine("Café")
            conn.select("A&B")
            conn.select("INBOX")
        }
        val commands = synchronized(server.receivedCommands) { server.receivedCommands.toList() }
        assertTrue(commands.any { it.contains("SELECT \"Caf&AOk-\"") }, commands.toString())
        assertTrue(commands.any { it.contains("EXAMINE \"Caf&AOk-\"") }, commands.toString())
        assertTrue(commands.any { it.contains("SELECT \"A&-B\"") }, commands.toString())
        // ASCII names are sent untouched.
        assertTrue(commands.any { it.contains("SELECT \"INBOX\"") }, commands.toString())
        assertTrue(commands.none { it.contains("Caf?") }, commands.toString())
    }

    @Test
    fun `client sync of a utf7 folder selects the encoded name`() = runBlocking {
        val (messages, _) = ImapClient.fetchMessages(config(), "me@x.com", auth, "Café", limit = 10)
        assertEquals(listOf(102L, 101L), messages.map { it.id })
        assertTrue(messages.all { it.folderName == "Café" })
        val commands = synchronized(server.receivedCommands) { server.receivedCommands.toList() }
        assertTrue(commands.any { it.contains("SELECT \"Caf&AOk-\"") }, commands.toString())
    }
}
