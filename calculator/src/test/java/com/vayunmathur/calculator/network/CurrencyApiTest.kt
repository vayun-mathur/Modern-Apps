package com.vayunmathur.calculator.network

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.net.InetSocketAddress
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CurrencyApiTest {
    @Test
    fun defaultUrlTargetsStaticMirrorExclusively() {
        assertEquals("https://static.maproj.org/rates/v1/currency.json", CurrencyApi.ratesUrl)
    }

    @Test
    fun ratesReadsStaticPathWithSingleRequest() =
        runTest {
            val requests = Collections.synchronizedList(mutableListOf<String>())
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { exchange ->
                requests += exchange.requestURI.rawPath
                val body = """{"base":"USD","updated":1797155460,"rates":{"USD":1.0,"EUR":0.92}}""".toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.start()
            CurrencyApi.baseUrlOverride = "http://127.0.0.1:${server.address.port}"
            try {
                val dto = CurrencyApi.rates()
                assertEquals("USD", dto.base)
                assertEquals(0.92, dto.rates["EUR"])
                assertEquals(listOf("/rates/v1/currency.json"), requests.toList())
            } finally {
                CurrencyApi.baseUrlOverride = null
                server.stop(0)
            }
        }

    @Test
    fun ratesDoesNotFallBackOnError() =
        runTest {
            val requests = Collections.synchronizedList(mutableListOf<String>())
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { exchange ->
                requests += exchange.requestURI.rawPath
                val body = "not found".toByteArray()
                exchange.sendResponseHeaders(404, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.start()
            CurrencyApi.baseUrlOverride = "http://127.0.0.1:${server.address.port}"
            try {
                assertFailsWith<IOException> { CurrencyApi.rates() }
                assertEquals(listOf("/rates/v1/currency.json"), requests.toList())
            } finally {
                CurrencyApi.baseUrlOverride = null
                server.stop(0)
            }
        }
}
