package com.vayunmathur.taxi

import com.vayunmathur.taxi.data.LatLng
import com.vayunmathur.taxi.data.Place
import com.vayunmathur.taxi.data.uber.UberSession
import com.vayunmathur.taxi.intents.RideHandoffContract
import com.vayunmathur.taxi.network.TaxiPass3FakeHttp
import com.vayunmathur.taxi.network.lyft.LyftAuth
import com.vayunmathur.taxi.network.lyft.LyftAuthResult
import com.vayunmathur.taxi.network.lyft.LyftCardTokenizer
import com.vayunmathur.taxi.network.lyft.LyftChargeAccountsParser
import com.vayunmathur.taxi.network.lyft.LyftOffersParser
import com.vayunmathur.taxi.network.lyft.LyftQuotesClient
import com.vayunmathur.taxi.network.lyft.LyftRideParser
import com.vayunmathur.taxi.network.lyft.ProtoMessage
import com.vayunmathur.taxi.network.lyft.LyftApiSession
import com.vayunmathur.taxi.network.lyft.LyftRidesClient
import com.vayunmathur.taxi.data.BookingResult
import com.vayunmathur.taxi.data.Provider
import com.vayunmathur.taxi.data.QuoteResult
import com.vayunmathur.taxi.data.RideQuote
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.security.KeyStore
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class TaxiBugAuditTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val http = TaxiPass3FakeHttp()

    @BeforeTest fun setUp() = http.install()
    @AfterTest fun tearDown() = http.uninstall()

    @Test
    fun rideHandoffContract_rejectsNaNAndOutOfRangeCoordinates() {
        assertNull(RideHandoffContract.parseBooking("taxi://book?pickup_lat=NaN&pickup_lng=0&dest_lat=1&dest_lng=1"))
        assertNull(RideHandoffContract.parseBooking("taxi://book?pickup_lat=95.0&pickup_lng=0&dest_lat=1&dest_lng=1"))
        assertNull(RideHandoffContract.parseBooking("taxi://book?pickup_lat=37.7&pickup_lng=200.0&dest_lat=1&dest_lng=1"))
        assertNotNull(RideHandoffContract.parseBooking("taxi://book?pickup_lat=37.7&pickup_lng=-122.4&dest_lat=37.8&dest_lng=-122.3"))
    }

    @Test
    fun uberSession_looksAuthenticatedChecksExactHost() {
        assertTrue(UberSession.looksAuthenticated("https://m.uber.com/looking"))
        assertFalse(UberSession.looksAuthenticated("https://m.uber.com.evil.com/looking"))
        assertFalse(UberSession.looksAuthenticated("http://m.uber.com/looking"))
        assertFalse(UberSession.looksAuthenticated("https://m.uber.com/login"))
    }

    @Test
    fun braintreeClientToken_rejectsNonHttpsGraphqlUrl() {
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(null as KeyStore?)
        val factory = SSLContext.getInstance("TLS").apply { init(null, tmf.trustManagers, null) }.socketFactory
        val tokenizer = LyftCardTokenizer(json, factory) { emptyMap() }

        val httpUrl = """{"authorizationFingerprint":"fp","graphQL":{"url":"http://evil.example/graphql"}}"""
        assertNull(tokenizer.parseBraintreeClientToken(httpUrl))
        val httpsUrl = """{"authorizationFingerprint":"fp","graphQL":{"url":"https://payments.braintree-api.com/graphql"}}"""
        assertNotNull(tokenizer.parseBraintreeClientToken(httpsUrl))
    }

    @Test
    fun protoMessage_respectsSubMessageEndBoundOnTruncatedVarint() {
        // Parent buffer has a continuation byte (0x80) at the end of sub-slice [0, 2)
        // followed by parent bytes [0x01, 0x08, 0x2a]. Sub-message must stop at end=2,
        // never reading byte index 2 from the parent buffer.
        val buf = byteArrayOf(0x08.toByte(), 0x80.toByte(), 0x01.toByte(), 0x10.toByte(), 0x2a.toByte())
        val sub = ProtoMessage(buf, 0, 2)
        assertNull(sub.varint(1))
        assertNull(sub.varint(2))
    }

    @Test
    fun parsers_tolerateJsonNullFieldsWithoutThrowing() {
        val offersParser = LyftOffersParser(json)
        assertEquals(emptyList(), offersParser.parseJson("""{"offers":null}""").quotes)
        assertEquals(emptyList(), offersParser.parseJson("""{"offers":{"offers_list":null}}""").quotes)
        val parsed = offersParser.parseJson(
            """{"offers":{"offers_list":[{"offer_product_id":"std","cost_estimate":{"upfront_cost_cents":1000,"applicable_coupons":null,"primetime_multiplier":null},"ride_type_details":{"seats":null,"display_properties":null},"ride_travel_details":null}]}}""",
        )
        assertEquals(1, parsed.quotes.size)
        assertEquals(1000L, parsed.quotes.single().fareLowMinor)

        val rideParser = LyftRideParser(json)
        val ride = rideParser.toActiveRideJson("""{"ride":null,"ride_id":"r1","status":"accepted","stops":[{"kind":"pickup","eta_seconds":null,"completed":null}]}""")
        assertNotNull(ride)
        assertEquals("r1", ride.rideId)

        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val accountsParser = LyftChargeAccountsParser(LyftApiSession(ctx))
        val raw = http.raw(200, """{"chargeAccounts":[{"id":"ca1","default":null}]}""")
        assertEquals(listOf("ca1"), accountsParser.parse(raw).map { it.id })
    }

    @Test
    fun lyftClients_rejectNonFiniteCoordinatesAndEscapeOffersBody() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val session = LyftApiSession(ctx)
        val quotesClient = LyftQuotesClient(session)
        val bad = Place("Bad", null, LatLng(Double.NaN, 0.0))
        val good = Place("Good", null, LatLng(37.7, -122.4))
        assertTrue(quotesClient.quotes(bad, good) is QuoteResult.Failed)

        val body = quotesClient.offersBody(good, good, "id\"with\"quotes", "sess\\slash")
        val parsed = json.parseToJsonElement(body)
        assertNotNull(parsed)

        val ridesClient = LyftRidesClient(session) { false }
        val quote = RideQuote(
            provider = Provider.LYFT, productId = "lyft", displayName = "Lyft",
            fareLowMinor = 1000, fareHighMinor = 1000, currency = "USD",
            pickupEtaMinutes = 3, tripDurationMinutes = 10, surgeMultiplier = null, capacity = 4,
            offerId = "off_1",
        )
        assertTrue(ridesClient.createRide(quote, bad, good, null, dryRun = true) is BookingResult.Failed)
    }

    @Test
    fun lyftAuth_requestSmsCodeRetriesOnceOn401ClientToken() = runTest {
        var tokenCalls = 0
        var phoneAuthCalls = 0
        http.performHandler = { req ->
            when {
                req.url.contains("/oauth2/access_token") -> {
                    tokenCalls++
                    http.simple(200, """{"access_token":"client_$tokenCalls","expires_in":3600}""", req.url)
                }
                req.url.contains("/v1/phoneauth") -> {
                    phoneAuthCalls++
                    if (phoneAuthCalls == 1) {
                        http.simple(401, """{"error":"invalid_token"}""", req.url)
                    } else {
                        http.simple(200, """{}""", req.url)
                    }
                }
                else -> http.simple(404, "{}", req.url)
            }
        }
        val res = LyftAuth.requestSmsCode("+14155550100")
        assertTrue(res is LyftAuthResult.Success, "res=$res")
        assertEquals(2, phoneAuthCalls)
        assertTrue(tokenCalls >= 1)
    }
}
