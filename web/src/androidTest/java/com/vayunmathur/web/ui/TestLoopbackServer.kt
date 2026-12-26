package com.vayunmathur.web.ui

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Deterministic local-only HTTP server on `127.0.0.1` serving fixed HTML pages
 * with request counting and clean header draining (no external network access).
 */
internal class TestLoopbackServer {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = socket.localPort
    private val running = AtomicBoolean(false)
    private val hits = ConcurrentHashMap<String, AtomicInteger>()

    fun url(path: String): String = "http://127.0.0.1:$port$path"

    fun hitsFor(path: String): Int = hits[path]?.get() ?: 0

    fun start() {
        running.set(true)
        thread(isDaemon = true, name = "web-e2e-loopback-accept") {
            while (running.get()) {
                val client =
                    try {
                        socket.accept()
                    } catch (e: IOException) {
                        break
                    }
                thread(isDaemon = true, name = "web-e2e-loopback-client") {
                    handle(client)
                }
            }
        }
    }

    fun stop() {
        running.set(false)
        runCatching { socket.close() }
    }

    private fun handle(client: Socket) {
        try {
            client.soTimeout = SOCKET_TIMEOUT_MS
            val reader = client.getInputStream().bufferedReader()
            val requestLine = reader.readLine().orEmpty()
            var header = reader.readLine()
            while (!header.isNullOrEmpty()) {
                header = reader.readLine()
            }
            val rawPath =
                requestLine
                    .split(" ")
                    .getOrNull(1)
                    .orEmpty()
                    .substringBefore('?')
            if (rawPath == "/favicon.ico") {
                val head = "HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n"
                client.getOutputStream().write(head.toByteArray(Charsets.US_ASCII))
                client.getOutputStream().flush()
                return
            }
            hits.computeIfAbsent(rawPath) { AtomicInteger(0) }.incrementAndGet()
            val html =
                when {
                    rawPath.startsWith("/two") -> pageTwoHtml()
                    rawPath.startsWith("/three") -> pageThreeHtml()
                    rawPath.startsWith("/private") -> privatePageHtml()
                    rawPath.startsWith("/polyfills") -> polyfillsPageHtml()
                    else -> pageOneHtml()
                }
            val bytes = html.toByteArray(Charsets.UTF_8)
            val head =
                "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: text/html; charset=utf-8\r\n" +
                    "Cache-Control: no-store\r\n" +
                    "Content-Length: ${bytes.size}\r\n" +
                    "Connection: close\r\n\r\n"
            client.getOutputStream().write(head.toByteArray(Charsets.US_ASCII))
            client.getOutputStream().write(bytes)
            client.getOutputStream().flush()
        } catch (ignored: IOException) {
        } finally {
            runCatching { client.close() }
        }
    }

    private fun pageOneHtml(): String =
        "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
            "<title>${WebE2eHarness.PAGE_ONE_TITLE}</title></head>" +
            "<body><h1>${WebE2eHarness.PAGE_ONE_TEXT}</h1>" +
            "<p><a href=\"/two\" style=\"font-size:24px;display:inline-block;padding:16px;\">" +
            "${WebE2eHarness.PAGE_ONE_LINK_TEXT}</a></p></body></html>"

    private fun pageTwoHtml(): String =
        "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
            "<title>${WebE2eHarness.PAGE_TWO_TITLE}</title></head>" +
            "<body><h1>${WebE2eHarness.PAGE_TWO_TEXT}</h1>" +
            "<p><a href=\"/three\" style=\"font-size:24px;display:inline-block;padding:16px;\">" +
            "${WebE2eHarness.PAGE_TWO_LINK_TEXT}</a></p></body></html>"

    private fun pageThreeHtml(): String =
        "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
            "<title>${WebE2eHarness.PAGE_THREE_TITLE}</title></head>" +
            "<body><h1>${WebE2eHarness.PAGE_THREE_TEXT}</h1></body></html>"

    private fun privatePageHtml(): String =
        "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
            "<title>${WebE2eHarness.PRIVATE_PAGE_TITLE}</title></head>" +
            "<body><h1>${WebE2eHarness.PRIVATE_PAGE_TEXT}</h1></body></html>"

    private fun polyfillsPageHtml(): String =
        """
        <!DOCTYPE html>
        <html>
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width, initial-scale=1">
          <title>Polyfills Probe</title>
        </head>
        <body>
          <h1>Polyfills Probe</h1>
          <pre id="out">pending</pre>
          <script>
            (function() {
              var checks = [
                ['usb', typeof navigator.usb === 'object' && navigator.usb !== null && typeof navigator.usb.getDevices === 'function'],
                ['serial', typeof navigator.serial === 'object' && navigator.serial !== null && typeof navigator.serial.getPorts === 'function'],
                ['hid', typeof navigator.hid === 'object' && navigator.hid !== null && typeof navigator.hid.getDevices === 'function'],
                ['bluetooth', typeof navigator.bluetooth === 'object' && navigator.bluetooth !== null && typeof navigator.bluetooth.requestDevice === 'function'],
                ['ndef', typeof window.NDEFReader === 'function'],
                ['midi', typeof navigator.requestMIDIAccess === 'function'],
                ['wakelock', typeof navigator.wakeLock === 'object' && navigator.wakeLock !== null && typeof navigator.wakeLock.request === 'function'],
                ['barcode', typeof window.BarcodeDetector === 'function'],
                ['share', typeof navigator.share === 'function']
              ];
              var missing = checks.filter(function(c) { return !c[1]; }).map(function(c) { return c[0]; });
              var out = document.getElementById('out');
              if (missing.length > 0) {
                out.textContent = 'MISSING_POLYFILLS:' + missing.join(',');
                return;
              }
              var formatCheck = typeof window.BarcodeDetector.getSupportedFormats === 'function'
                ? window.BarcodeDetector.getSupportedFormats().then(function(fmts) {
                    return Array.isArray(fmts) && fmts.length > 0;
                  })
                : Promise.resolve(true);
              formatCheck.then(function(ok) {
                out.textContent = ok ? '${WebE2eHarness.POLYFILLS_OK_TEXT}' : 'BAD_BARCODE_FORMATS';
              }).catch(function(err) {
                out.textContent = 'POLYFILL_ERR:' + String(err);
              });
            })();
          </script>
        </body>
        </html>
        """.trimIndent()

    private companion object {
        private const val SOCKET_TIMEOUT_MS = 10_000
    }
}
