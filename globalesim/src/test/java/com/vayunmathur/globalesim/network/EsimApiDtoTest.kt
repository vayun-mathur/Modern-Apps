package com.vayunmathur.globalesim.network

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import java.net.InetSocketAddress
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** EsimApi URL building, DTO wire shapes (snake_case), and offline failure behaviour. */
class EsimApiDtoTest {
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    @Test fun urlJoinsBaseAndPath() {
        assertEquals("https://api.maproj.org/esim/v1/status", EsimApi.url("/esim/v1/status"))
        assertEquals("https://api.maproj.org", EsimApi.BASE_URL)
    }

    @Test fun rateDtoWireShape() {
        val parsed =
            json.decodeFromString(
                RateDto.serializer(),
                """{"country_code":"PT","country_name":"Portugal","price_per_gb_usd_cents":450,
                "networks":[{"operator":"MEO","price_per_gb_usd_cents":450},
                            {"operator":"NOS","price_per_gb_usd_cents":500}],"unknown_field":1}""",
            )
        assertEquals("PT", parsed.countryCode)
        assertEquals(450L, parsed.pricePerGbUsdCents)
        assertEquals(listOf("MEO", "NOS"), parsed.networks.map { it.operator })
        val bare =
            json.decodeFromString(
                RateDto.serializer(),
                """{"country_code":"FR","country_name":"France","price_per_gb_usd_cents":300}""",
            )
        assertEquals(emptyList(), bare.networks)
        val encoded = json.encodeToString(RateDto.serializer(), parsed)
        assertTrue(encoded.contains("\"country_code\":\"PT\""), encoded)
        assertTrue(encoded.contains("\"price_per_gb_usd_cents\":450"), encoded)
    }

    @Test fun statusAndProfileDefaults() {
        val empty = json.decodeFromString(StatusResponse.serializer(), "{}")
        assertEquals(null, empty.profile)
        assertEquals(0L, empty.pendingCreditCents)
        assertEquals(false, empty.balanceStale)
        val full =
            json.decodeFromString(
                StatusResponse.serializer(),
                """{"profile":{"iccid":"8901","status":"active","wallet_usd_cents":1234},
                "pending_invoice_url":"http://pay.example/i","pending_credit_cents":500,
                "balance_stale":true}""",
            )
        val profile = kotlin.test.assertNotNull(full.profile)
        assertEquals("8901", profile.iccid)
        assertEquals("", profile.activationCode)
        assertEquals(1234L, profile.walletUsdCents)
        assertEquals(500L, full.pendingCreditCents)
        assertTrue(full.balanceStale)
    }

    @Test fun requestAndResponseShapes() {
        assertTrue(
            json
                .encodeToString(AccountRequest.serializer(), AccountRequest("acc-1"))
                .contains("\"account_id\":\"acc-1\""),
        )
        assertTrue(
            json
                .encodeToString(
                    TransferInRequest.serializer(),
                    TransferInRequest("old", "new"),
                ).contains("\"old_account_id\":\"old\""),
        )
        assertTrue(
            json
                .encodeToString(
                    StripeIntentRequest.serializer(),
                    StripeIntentRequest("a", 1000L),
                ).contains("\"amount_cents\":1000"),
        )
        assertEquals(
            "pk_1",
            json.decodeFromString(StripeKeyResponse.serializer(), """{"publishable_key":"pk_1"}""").publishableKey,
        )
        assertEquals("", json.decodeFromString(StripeKeyResponse.serializer(), "{}").publishableKey)
        assertEquals(
            "cs_1",
            json.decodeFromString(StripeIntentResponse.serializer(), """{"client_secret":"cs_1"}""").clientSecret,
        )
        val invoice =
            json.decodeFromString(
                NowPayInvoiceResponse.serializer(),
                """{"invoice_url":"https://pay.example","invoice_id":"inv1","bonus_usd_cents":25,"amount_cents":500,"existing":true}""",
            )
        assertTrue(invoice.existing)
        assertEquals(25L, invoice.bonusUsdCents)
        assertEquals(false, json.decodeFromString(OkResponse.serializer(), "{}").ok)
        assertEquals(true, json.decodeFromString(OkResponse.serializer(), """{"ok":true}""").ok)
        assertEquals(0, json.decodeFromString(RatesResponse.serializer(), "{}").rates.size)
    }

    @Test fun endpointsFailOffline() =
        runTest {
            // Hermetic offline: a dead loopback address fails on any box, so
            // every call surfaces as an IOException (never a successful fake),
            // which ViewModels map to the "No connection" message. These tests
            // previously relied on the ambient network being unreachable; on
            // the internet-connected CI box the real API answered instead.
            EsimApi.baseUrlOverride = "https://127.0.0.1:9"
            try {
                assertTrue(runCatching { EsimApi.rates() }.exceptionOrNull() is java.io.IOException)
                assertTrue(runCatching { EsimApi.status("acc") }.exceptionOrNull() is java.io.IOException)
                assertTrue(runCatching { EsimApi.stripeKey() }.exceptionOrNull() is java.io.IOException)
                assertTrue(runCatching { EsimApi.stripeIntent("acc", 500L) }.exceptionOrNull() is java.io.IOException)
                assertTrue(runCatching { EsimApi.nowPayInvoice("acc", 500L) }.exceptionOrNull() is java.io.IOException)
                assertTrue(runCatching { EsimApi.nowPayCancel("acc") }.exceptionOrNull() is java.io.IOException)
                assertTrue(runCatching { EsimApi.claim("sim", "acc") }.exceptionOrNull() is java.io.IOException)
            } finally {
                EsimApi.baseUrlOverride = null
            }
        }

    @Test fun ratesReadsStaticPathOnlyWithoutFallback() =
        runTest {
            val requests = Collections.synchronizedList(mutableListOf<String>())
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { exchange ->
                requests += exchange.requestURI.rawPath
                val body =
                    """{"rates":[{"country_code":"PT","country_name":"Portugal","price_per_gb_usd_cents":450}]}"""
                        .toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.start()
            EsimApi.baseUrlOverride = "http://127.0.0.1:${server.address.port}"
            try {
                val resp = EsimApi.rates()
                assertEquals(1, resp.rates.size)
                assertEquals("PT", resp.rates.single().countryCode)
                assertEquals(listOf("/rates/v1/esim.json"), requests.toList())
            } finally {
                EsimApi.baseUrlOverride = null
                server.stop(0)
            }
        }

    @Test fun ratesDoesNotFallBackToOriginEndpointOnError() =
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
            EsimApi.baseUrlOverride = "http://127.0.0.1:${server.address.port}"
            try {
                val err = assertFailsWith<EsimApi.ApiError> { EsimApi.rates() }
                assertEquals(404, err.statusCode)
                assertEquals(listOf("/rates/v1/esim.json"), requests.toList())
            } finally {
                EsimApi.baseUrlOverride = null
                server.stop(0)
            }
        }
}
