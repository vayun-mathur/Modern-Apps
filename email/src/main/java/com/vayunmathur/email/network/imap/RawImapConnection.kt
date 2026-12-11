package com.vayunmathur.email.network.imap

import android.util.Base64
import com.vayunmathur.library.log.Log
import com.vayunmathur.email.platform.ServerConfig
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import javax.net.ssl.SSLSocket

/**
 * Raw IMAP connection using Socket / SSLSocket.
 * Implements RFC 3501 + STARTTLS + AUTH (PLAIN/LOGIN/XOAUTH2) + IDLE (RFC 2177).
 *
 * Literal handling: {N} at end of line indicates N raw bytes follow.
 *
 * Wire I/O lives in [ImapWireIo] and the FETCH/STORE pipeline in
 * [ImapFetchPipeline] (see `fetch`); this class keeps connection lifecycle,
 * auth, mailbox selection and IDLE.
 */

data class ImapCapabilities(val caps: Set<String>) {
    fun has(cap: String): Boolean = caps.contains(cap.uppercase())
}

/** One mailbox entry returned by an IMAP LIST response. */
data class ImapListEntry(val flags: List<String>, val delimiter: String?, val mailbox: String)

/** Result of selecting a mailbox, including its message counts and UID validity. */
data class ImapSelectResult(
    val exists: Int,
    val recent: Int = 0,
    val uidValidity: Long = 0,
    val uidNext: Long = 0,
    val flags: List<String> = emptyList(),
)

/** One message result returned by an IMAP FETCH response. */
data class ImapFetchResult(
    val uid: Long,
    val flags: List<String>,
    val internalDate: String?,
    val headerBytes: ByteArray?,
    val bodyBytes: ByteArray?,
    val size: Int = 0,
)

/** A raw socket-level IMAP connection to a single mail server. */
class RawImapConnection(
    val server: ServerConfig,
    val trustAll: Boolean = false,
) : AutoCloseable {

    /** Holds socket timeout and buffer constants for IMAP connections. */
    companion object {
        private const val TAG = "RawImap"
        private const val SOCKET_TIMEOUT_MS = 30_000
        private const val IDLE_SOCKET_TIMEOUT_MS = 25 * 60 * 1000
        private const val MAX_LINE = 8192 * 16
    }

    private var socket: Socket? = null
    private var sslSocket: SSLSocket? = null
    private var input: BufferedInputStream? = null
    private var output: BufferedOutputStream? = null
    internal var tagCounter = 1
    private val inIdle = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun inputStream(): InputStream = input ?: throw IOException("Not connected")
    private fun outputStream(): OutputStream = output ?: throw IOException("Not connected")

    private val wire = ImapWireIo(
        input = { inputStream() },
        onSendLine = { line -> writeLine(line) },
        maxLine = MAX_LINE,
    )

    /** FETCH/STORE/EXPUNGE pipeline over [wire]. */
    internal val fetch: ImapFetchPipeline = ImapFetchPipeline(wire, ::nextTag)

    internal fun nextTag(): String {
        val t = "A%04d".format(tagCounter)
        tagCounter++
        return t
    }

    private fun readLineWithLiteral(): Pair<String, ByteArray?>? = wire.readLineWithLiteral()

    fun connect() {
        Log.dev(TAG, "Connecting to ${server.host}:${server.port} ssl=${server.useSsl} trustAll=$trustAll")
        val s: Socket = if (server.useSsl) {
            TrustAll.createSocket(server.host, server.port, trustAll)
        } else {
            TrustAll.createPlainSocket(server.host, server.port)
        }
        s.soTimeout = SOCKET_TIMEOUT_MS
        socket = s
        if (s is SSLSocket) {
            sslSocket = s
        }
        input = BufferedInputStream(s.getInputStream())
        output = BufferedOutputStream(s.getOutputStream())

        val greeting = readLineWithLiteral()?.first ?: ""
        Log.dev(TAG, "Greeting: $greeting")
        if (greeting.startsWith("* BYE") || greeting.startsWith("* BAD")) {
            throw IOException("IMAP server rejected: $greeting")
        }
    }

    fun startTls() {
        val plain = socket ?: throw IOException("Not connected for STARTTLS")
        val tag = nextTag()
        sendLine("$tag STARTTLS")
        val (resp, _) = readResponse(tag)
        if (!isTaggedOk(resp, tag)) throw IOException("STARTTLS failed: $resp")
        // autoClose=true so closing the upgraded SSLSocket also closes the
        // underlying plain socket (socket is reassigned to upgraded below).
        val upgraded = TrustAll.upgradeToTls(plain, server.host, server.port, trustAll, true)
        sslSocket = upgraded
        socket = upgraded
        upgraded.soTimeout = SOCKET_TIMEOUT_MS
        input = BufferedInputStream(upgraded.inputStream)
        output = BufferedOutputStream(upgraded.outputStream)
        Log.dev(TAG, "STARTTLS upgraded")
    }

    fun capability(): ImapCapabilities {
        val tag = nextTag()
        sendLine("$tag CAPABILITY")
        val lines = mutableListOf<String>()
        var last = ""
        var done = false
        while (!done) {
            val pair = readLineWithLiteral()
            if (pair == null) {
                done = true
            } else {
                val (line, _) = pair
                if (line.startsWith("* CAPABILITY")) lines.add(line)
                if (isTaggedLine(line, tag)) {
                    last = line
                    done = true
                }
            }
        }
        val allCaps = lines.joinToString(" ")
            .uppercase()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .toSet()
        Log.dev(TAG, "CAPABILITY $allCaps final=$last")
        return ImapCapabilities(allCaps)
    }

    fun login(user: String, pass: String): String {
        val tag = nextTag()
        sendLine("$tag LOGIN ${escapeString(user)} ${escapeString(pass)}")
        val (final, _) = readResponse(tag)
        if (!isTaggedOk(final, tag)) throw ImapAuthException("LOGIN failed: $final")
        return final
    }

    fun authenticatePlain(user: String, pass: String): String {
        val authStr = "\u0000$user\u0000$pass"
        val b64 = Base64.encodeToString(authStr.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val tag = nextTag()
        sendLine("$tag AUTHENTICATE PLAIN $b64")
        val (final, _) = readResponse(tag)
        if (!isTaggedOk(final, tag)) throw ImapAuthException("AUTH PLAIN failed: $final")
        return final
    }

    fun authenticateLogin(user: String, pass: String): String {
        val tag = nextTag()
        sendLine("$tag AUTHENTICATE LOGIN")
        var cont = readLineWithLiteral()?.first ?: ""
        requireContinuation(cont, "AUTH LOGIN continuation")
        writeLine(Base64.encodeToString(user.toByteArray(Charsets.UTF_8), Base64.NO_WRAP), redact = true)
        cont = readLineWithLiteral()?.first ?: ""
        requireContinuation(cont, "AUTH LOGIN 2nd continuation")
        writeLine(Base64.encodeToString(pass.toByteArray(Charsets.UTF_8), Base64.NO_WRAP), redact = true)
        val (final, _) = readResponse(tag)
        if (!isTaggedOk(final, tag)) throw ImapAuthException("AUTH LOGIN failed: $final")
        return final
    }

    fun authenticateXoauth2(email: String, token: String): String {
        val sasl = "user=$email\u0001auth=Bearer $token\u0001\u0001"
        val b64 = Base64.encodeToString(sasl.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

        // Try inline first
        var tag = nextTag()
        writeLine("$tag AUTHENTICATE XOAUTH2 $b64", redact = true)
        var accum = readAuthUntilTag(tag)
        if (isTaggedOk(accum.finalLine, tag)) return accum.finalLine
        if (accum.sawErrorChallenge) {
            throw ImapAuthException("XOAUTH2 failed: ${accum.finalLine}")
        }

        // If BAD/NO without a SASL error challenge, retry challenge/response variant
        Log.dev(TAG, "XOAUTH2 inline failed: ${accum.finalLine}, trying CR")
        tag = nextTag()
        sendLine("$tag AUTHENTICATE XOAUTH2")
        val continuation = readLineWithLiteral()?.first ?: ""
        if (!continuation.startsWith("+")) {
            val (finalAfterCont, _) = if (isTaggedLine(continuation, tag)) {
                continuation to listOf(continuation)
            } else {
                readResponse(tag)
            }
            throw ImapAuthException("XOAUTH2 CR failed: $continuation / $finalAfterCont")
        }
        writeLine(b64, redact = true)
        accum = readAuthUntilTag(tag)
        if (!isTaggedOk(accum.finalLine, tag)) {
            throw ImapAuthException("XOAUTH2 failed: ${accum.finalLine}")
        }
        return accum.finalLine
    }

    fun list(ref: String, pattern: String): List<ImapListEntry> {
        return mailboxOps.list(ref, pattern)
    }

    fun select(mailbox: String): ImapSelectResult {
        val tag = nextTag()
        sendLine("$tag SELECT ${escapeString(ImapParser.encodeModifiedUtf7(mailbox))}")
        return mailboxOps.collectSelect(tag, mailbox, "SELECT")
    }

    fun examine(mailbox: String): ImapSelectResult {
        return mailboxOps.examine(mailbox)
    }

    private val mailboxOps: MailboxOps by lazy {
        MailboxOps(
            nextTag = ::nextTag,
            sendLine = ::sendLine,
            readLine = { readLineWithLiteral() },
        )
    }

    private class MailboxOps(
        private val nextTag: () -> String,
        private val sendLine: (String) -> Unit,
        private val readLine: () -> Pair<String, ByteArray?>?,
    ) {
        fun list(ref: String, pattern: String): List<ImapListEntry> {
            val tag = nextTag()
            sendLine(
                "$tag LIST ${escapeString(ImapParser.encodeModifiedUtf7(ref))} " +
                    escapeString(ImapParser.encodeModifiedUtf7(pattern)),
            )
            return collectList(tag)
        }

        private fun collectList(tag: String): List<ImapListEntry> {
            val entries = mutableListOf<ImapListEntry>()
            var done = false
            while (!done) {
                val pair = readLine()
                if (pair == null) {
                    done = true
                } else {
                    val (line, literal) = pair
                    absorbListLine(line, literal, entries)
                    if (line.startsWith(tag)) done = true
                }
            }
            return entries
        }

        private fun absorbListLine(
            line: String,
            literal: ByteArray?,
            entries: MutableList<ImapListEntry>,
        ) {
            if (!line.startsWith("* LIST")) return
            if (literal != null) {
                absorbListLiteral(line, literal, entries)
            } else {
                ImapParser.parseList(line)?.let { entries.add(it) }
            }
        }

        private fun absorbListLiteral(
            line: String,
            literal: ByteArray,
            entries: MutableList<ImapListEntry>,
        ) {
            val mbox = String(literal, Charsets.UTF_8)
            val flags = ImapParser.extractListFlags(line)
            val delim = ImapParser.extractListDelimiter(line)
            val decodedMbox = ImapParser.decodeModifiedUtf7(mbox)
            entries.add(ImapListEntry(flags, delim, decodedMbox))
        }

        fun examine(mailbox: String): ImapSelectResult {
            val tag = nextTag()
            sendLine("$tag EXAMINE ${escapeString(ImapParser.encodeModifiedUtf7(mailbox))}")
            var exists = 0
            var finalLine = ""
            var done = false
            while (!done) {
                val pair = readLine()
                if (pair == null) {
                    done = true
                } else {
                    val (line, _) = pair
                    Regex("""^\* (\d+) EXISTS""").find(line)?.let {
                        exists = it.groupValues[1].toIntOrNull() ?: exists
                    }
                    if (line == tag || line.startsWith("$tag ")) {
                        finalLine = line
                        done = true
                    }
                }
            }
            if (!isTaggedOkLine(finalLine, tag)) throw IOException("EXAMINE $mailbox failed: $finalLine")
            return ImapSelectResult(exists)
        }

        fun collectSelect(tag: String, mailbox: String, op: String): ImapSelectResult {
            val state = SelectState()
            var finalLine = ""
            var done = false
            while (!done) {
                val pair = readLine()
                if (pair == null) {
                    done = true
                } else {
                    val (line, _) = pair
                    state.absorb(line)
                    if (line == tag || line.startsWith("$tag ")) {
                        finalLine = line
                        done = true
                    }
                }
            }
            if (!isTaggedOkLine(finalLine, tag)) throw IOException("$op $mailbox failed: $finalLine")
            return state.toResult()
        }

        private fun isTaggedOkLine(line: String, tag: String): Boolean =
            (line == tag || line.startsWith("$tag ")) &&
                line.removePrefix(tag).trimStart().substringBefore(' ').equals("OK", ignoreCase = true)

        private fun escapeString(s: String): String {
            val safe = s.replace("\r", "").replace("\n", "")
            return "\"" + safe.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        }

        private class SelectState {
            var exists = 0
            var recent = 0
            var uidValidity = 0L
            var uidNext = 0L
            val flags = mutableListOf<String>()

            fun absorb(line: String) {
                Regex("""^\* (\d+) EXISTS""").find(line)?.let {
                    exists = it.groupValues[1].toIntOrNull() ?: exists
                }
                Regex("""^\* (\d+) RECENT""").find(line)?.let {
                    recent = it.groupValues[1].toIntOrNull() ?: recent
                }
                Regex("""\[UIDVALIDITY (\d+)\]""").find(line)?.let {
                    uidValidity = it.groupValues[1].toLongOrNull() ?: uidValidity
                }
                Regex("""\[UIDNEXT (\d+)\]""").find(line)?.let {
                    uidNext = it.groupValues[1].toLongOrNull() ?: uidNext
                }
                if (line.startsWith("* FLAGS")) flags.addAll(ImapParser.parseFlags(line))
            }

            fun toResult(): ImapSelectResult = ImapSelectResult(exists, recent, uidValidity, uidNext, flags)
        }
    }

    // ---- IDLE ----

    fun sendIdle(): String {
        val tag = nextTag()
        sendLine("$tag IDLE")
        val line = readLineWithLiteral()?.first ?: throw IOException("No response to IDLE")
        if (!line.startsWith("+")) throw IOException("IDLE continuation expected, got: $line")
        inIdle.set(true)
        // Widen socket read timeout during IDLE so normal silence doesn't churn
        // DONE/IDLE every 30 seconds before the 24-minute watchdog fires.
        runCatching { socket?.soTimeout = IDLE_SOCKET_TIMEOUT_MS }
        return tag
    }

    @Synchronized
    fun sendIdleDone() {
        if (!inIdle.compareAndSet(true, false)) return
        runCatching { socket?.soTimeout = SOCKET_TIMEOUT_MS }
        sendLine("DONE")
    }

    fun readIdleLine(): String? {
        return try { readLineWithLiteral()?.first } catch (_: Exception) { null }
    }

    fun readIdleResponseForTag(idleTag: String): String {
        val sb = StringBuilder()
        var done = false
        while (!done) {
            val pair = readLineWithLiteral()
            if (pair == null) {
                done = true
            } else {
                sb.appendLine(pair.first)
                if (isTaggedLine(pair.first, idleTag)) done = true
            }
        }
        return sb.toString()
    }

    // ---- Low level ----

    private data class ResponseAccum(
        val lines: List<String>,
        val finalLine: String,
        val sawErrorChallenge: Boolean = false,
    )

    private fun readAuthUntilTag(tag: String): ResponseAccum {
        val lines = mutableListOf<String>()
        var sawChallenge = false
        while (true) {
            val pair = readLineWithLiteral() ?: break
            val line = pair.first
            lines.add(line)
            if (isTaggedLine(line, tag)) return ResponseAccum(lines, line, sawChallenge)
            // RFC 7628 / XOAUTH2: on auth error the server sends `+ <base64-json>`
            // and waits for an empty client line before emitting the tagged NO.
            if (line.startsWith("+")) {
                sawChallenge = true
                writeLine("", redact = true)
            }
        }
        return ResponseAccum(lines, lines.lastOrNull() ?: "", sawChallenge)
    }

    private fun readResponse(tag: String): Pair<String, List<String>> {
        val lines = mutableListOf<String>()
        while (true) {
            val pair = readLineWithLiteral() ?: break
            lines.add(pair.first)
            if (isTaggedLine(pair.first, tag)) return pair.first to lines
        }
        return (lines.lastOrNull() ?: "") to lines
    }

    private fun isTaggedLine(line: String, tag: String): Boolean =
        line == tag || line.startsWith("$tag ")

    private fun isTaggedOk(line: String, tag: String): Boolean =
        isTaggedLine(line, tag) &&
            line.removePrefix(tag).trimStart().substringBefore(' ').equals("OK", ignoreCase = true)

    internal fun sendLine(line: String) {
        writeLine(line, redact = false)
    }

    @Synchronized
    private fun writeLine(line: String, redact: Boolean = false) {
        val out = outputStream()
        out.write((line + "\r\n").toByteArray(Charsets.US_ASCII))
        out.flush()
        val preview = if (redact || line.contains("LOGIN") || line.contains("AUTHENTICATE")) {
            line.substringBefore(" ") + " [auth redacted]"
        } else {
            line
        }
        Log.dev(TAG, "C> $preview")
    }

    private fun escapeString(s: String): String {
        val safe = s.replace("\r", "").replace("\n", "")
        return "\"" + safe.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }

    private fun requireContinuation(line: String, op: String) {
        if (!line.startsWith("+")) throw IOException("$op failed: $line")
    }

    override fun close() {
        listOf<AutoCloseable?>(input, output, sslSocket, socket).forEach { resource ->
            try {
                resource?.close()
            } catch (e: IOException) {
                Log.debug(TAG, "close failed: ${e.message}")
            }
        }
    }
}
