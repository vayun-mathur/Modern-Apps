package com.vayunmathur.email.imap

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.email.network.imap.ImapAuthException
import com.vayunmathur.email.network.imap.ImapClient
import com.vayunmathur.email.network.imap.ImapParser
import com.vayunmathur.email.network.imap.ImapWireIo
import com.vayunmathur.email.network.imap.RawImapConnection
import com.vayunmathur.email.network.smtp.MimeBuilder
import com.vayunmathur.email.network.smtp.RawSmtpConnection
import com.vayunmathur.email.network.smtp.SmtpClient
import com.vayunmathur.email.platform.EmailManager
import com.vayunmathur.email.platform.SendRequest
import com.vayunmathur.email.platform.ServerConfig
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Regression tests for IMAP/SMTP wire framing, auth, STARTTLS, EXPUNGE, and MIME builder hardening. */
@RunWith(RobolectricTestRunner::class)
class ImapSmtpProtocolRegressionTest {

    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    private class OneShotServer(
        private val handler: (BufferedReader, BufferedWriter, MutableList<String>) -> Unit,
    ) : AutoCloseable {
        private val serverSocket = ServerSocket(0)
        val port: Int get() = serverSocket.localPort
        val received = mutableListOf<String>()

        fun start() {
            thread(isDaemon = true) {
                try {
                    serverSocket.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                        val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
                        handler(reader, writer, received)
                    }
                } catch (_: Exception) {
                } finally {
                    runCatching { serverSocket.close() }
                }
            }
        }

        override fun close() {
            runCatching { serverSocket.close() }
        }
    }

    private fun writeLine(w: BufferedWriter, line: String) {
        w.write(line)
        w.write("\r\n")
        w.flush()
    }

    @Test
    fun `uidExpunge sets Deleted flag before UID EXPUNGE per RFC 4315`() {
        val server = OneShotServer { reader, writer, received ->
            writeLine(writer, "* OK ready")
            while (true) {
                val line = reader.readLine() ?: break
                synchronized(received) { received.add(line) }
                val tag = line.substringBefore(' ')
                writeLine(writer, "$tag OK done")
            }
        }
        server.start()
        server.use {
            RawImapConnection(ServerConfig("127.0.0.1", server.port, useSsl = false)).use { conn ->
                conn.connect()
                conn.fetch.uidExpunge(55L)
            }
        }
        val cmds = synchronized(server.received) { server.received.toList() }
        assertEquals(2, cmds.size, cmds.toString())
        assertTrue(cmds[0].contains("UID STORE 55 +FLAGS (\\Deleted)"), cmds[0])
        assertTrue(cmds[1].contains("UID EXPUNGE 55"), cmds[1])
    }

    @Test
    fun `startTls rejects NO response whose text contains substring ok`() {
        val server = OneShotServer { reader, writer, _ ->
            writeLine(writer, "* OK ready")
            val line = reader.readLine() ?: return@OneShotServer
            val tag = line.substringBefore(' ')
            // Contains "broken" and "token" (both contain "OK" when uppercased).
            writeLine(writer, "$tag NO STARTTLS broken token")
        }
        server.start()
        server.use {
            RawImapConnection(ServerConfig("127.0.0.1", server.port, useSsl = false)).use { conn ->
                conn.connect()
                assertFailsWith<IOException> { conn.startTls() }
            }
        }
    }

    @Test
    fun `imap xoauth2 answers error continuation with empty line and throws promptly`() {
        val server = OneShotServer { reader, writer, received ->
            writeLine(writer, "* OK ready")
            val authLine = reader.readLine() ?: return@OneShotServer
            synchronized(received) { received.add(authLine) }
            val tag = authLine.substringBefore(' ')
            writeLine(writer, "+ eyJzdGF0dXMiOiI0MDAifQ==")
            val ack = reader.readLine() ?: return@OneShotServer
            synchronized(received) { received.add(ack) }
            writeLine(writer, "$tag NO invalid_grant")
        }
        server.start()
        server.use {
            RawImapConnection(ServerConfig("127.0.0.1", server.port, useSsl = false)).use { conn ->
                conn.connect()
                assertFailsWith<ImapAuthException> { conn.authenticateXoauth2("me@x.com", "expired") }
            }
        }
        val cmds = synchronized(server.received) { server.received.toList() }
        assertEquals(2, cmds.size, cmds.toString())
        assertEquals("", cmds[1], "client must answer SASL error challenge with empty line")
    }

    @Test
    fun `list literal mailbox does not add a duplicate placeholder entry`() {
        val mbox = "Archive 2026"
        val server = OneShotServer { reader, writer, _ ->
            writeLine(writer, "* OK ready")
            val line = reader.readLine() ?: return@OneShotServer
            val tag = line.substringBefore(' ')
            writer.write("* LIST (\\HasNoChildren) \"/\" {${mbox.length}}\r\n")
            writer.write(mbox)
            writer.write("\r\n")
            writer.write("$tag OK LIST done\r\n")
            writer.flush()
        }
        server.start()
        server.use {
            RawImapConnection(ServerConfig("127.0.0.1", server.port, useSsl = false)).use { conn ->
                conn.connect()
                val entries = conn.list("", "*")
                assertEquals(listOf(mbox), entries.map { it.mailbox })
            }
        }
    }

    @Test
    fun `wire io rejects integer-overflow literal size and bounds oversized lines`() {
        val overflowStream = ByteArrayInputStream("* 1 FETCH (BODY[] {999999999999}\r\n".toByteArray())
        val overflowIo = ImapWireIo(input = { overflowStream }, onSendLine = {}, maxLine = 64)
        assertFailsWith<IOException> { overflowIo.readLineWithLiteral() }

        val hugeLine = ("A".repeat(200) + "\r\n* OK next\r\n").toByteArray()
        val boundedStream = ByteArrayInputStream(hugeLine)
        val boundedIo = ImapWireIo(input = { boundedStream }, onSendLine = {}, maxLine = 32)
        val first = boundedIo.readLineWithLiteral()
        val second = boundedIo.readLineWithLiteral()
        assertTrue((first?.first?.length ?: 0) <= 33, "oversized line must be bounded")
        assertEquals("* OK next", second?.first)
    }

    @Test
    fun `fetchMessages with offset beyond total returns empty instead of refetching seq 1`() = runBlocking {
        val server = FakeImapServer()
        server.start()
        server.use {
            val (msgs, _) = ImapClient.fetchMessages(
                server = ServerConfig("127.0.0.1", server.port, useSsl = false),
                user = "me@x.com",
                auth = EmailManager.AuthType.Password("secret"),
                folderName = "INBOX",
                limit = 10,
                offset = 5,
            )
            assertTrue(msgs.isEmpty(), "expected empty page past mailbox end, got $msgs")
        }
    }

    @Test
    fun `encodeModifiedUtf7 never base64-encodes ampersand`() {
        assertEquals("&-&-", ImapParser.encodeModifiedUtf7("&&"))
        assertEquals("&-&AOk-", ImapParser.encodeModifiedUtf7("&é"))
        assertEquals("&AOk-&-", ImapParser.encodeModifiedUtf7("é&"))
        assertEquals("&&", ImapParser.decodeModifiedUtf7(ImapParser.encodeModifiedUtf7("&&")))
        assertEquals("&é", ImapParser.decodeModifiedUtf7(ImapParser.encodeModifiedUtf7("&é")))
    }

    @Test
    fun `smtp xoauth2 handles 334 error challenge and rejects crlf injection`() {
        val server = OneShotServer { reader, writer, received ->
            writeLine(writer, "220 ready")
            synchronized(received) { received.add(reader.readLine() ?: "") }
            writeLine(writer, "250-localhost")
            writeLine(writer, "250-EXPLAIN")
            writeLine(writer, "250 AUTH XOAUTH2")
            synchronized(received) { received.add(reader.readLine() ?: "") }
            writeLine(writer, "334 eyJzdGF0dXMiOiI0MDAifQ==")
            synchronized(received) { received.add(reader.readLine() ?: "") }
            writeLine(writer, "535 5.7.8 auth failed")
        }
        server.start()
        server.use {
            RawSmtpConnection(ServerConfig("127.0.0.1", server.port, useSsl = false)).use { conn ->
                conn.connect()
                conn.ehlo()
                assertFalse(conn.hasCap("PLAIN"), "EXPLAIN must not satisfy hasCap(PLAIN)")
                assertFailsWith<IOException> { conn.authXoauth2("me@x.com", "bad") }
                assertFailsWith<IOException> { conn.mailFrom("a@b.com\r\nRCPT TO:<evil@x.com>") }
            }
        }
        val cmds = synchronized(server.received) { server.received.toList() }
        assertEquals("", cmds[2], "client must answer 334 error challenge with empty line")
    }

    @Test
    fun `smtp rejects empty recipients and MimeBuilder strips header crlf`() = runBlocking {
        val server = FakeSmtpServer()
        server.start()
        server.use {
            assertFailsWith<IOException> {
                SmtpClient.sendMessage(
                    context = context,
                    server = ServerConfig("127.0.0.1", server.port, useSsl = false),
                    user = "me@x.com",
                    auth = EmailManager.AuthType.Password("secret"),
                    request = SendRequest(to = "not-an-address", subject = "Hi", body = "Body"),
                )
            }
        }
        val mime = MimeBuilder.buildMessage(
            context = context,
            from = "me@x.com\r\nBcc: leak@evil.com",
            to = "you@y.com",
            subject = "Hello",
            body = "Body",
            asHtml = false,
            inReplyTo = "<id@x>\r\nX-Injected: yes",
        )
        assertFalse(mime.contains("\r\nBcc:"), mime)
        assertFalse(mime.contains("\r\nX-Injected:"), mime)
    }
}
