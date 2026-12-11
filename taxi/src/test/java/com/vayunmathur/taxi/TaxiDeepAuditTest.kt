package com.vayunmathur.taxi

import android.content.Context
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavResultRegistry
import com.vayunmathur.taxi.data.LatLng
import com.vayunmathur.taxi.data.NewCard
import com.vayunmathur.taxi.data.PaymentMethodsResult
import com.vayunmathur.taxi.data.Place
import com.vayunmathur.taxi.data.QuoteResult
import com.vayunmathur.taxi.data.RideStatusResult
import com.vayunmathur.taxi.data.TaxiPrefs
import com.vayunmathur.taxi.data.lyft.FakeTokenSealer
import com.vayunmathur.taxi.data.lyft.LyftTokenStore
import com.vayunmathur.taxi.intents.RideHandoffContract
import com.vayunmathur.taxi.network.TaxiPass3FakeHttp
import com.vayunmathur.taxi.network.lyft.LyftAuth
import com.vayunmathur.taxi.network.lyft.LyftAuthResult
import com.vayunmathur.taxi.network.lyft.LyftProvider
import com.vayunmathur.taxi.network.lyft.LyftToken
import com.vayunmathur.taxi.network.uber.UberAuth
import com.vayunmathur.taxi.network.uber.UberAuthResult
import com.vayunmathur.taxi.network.uber.UberWeb
import com.vayunmathur.taxi.ui.CurrentRideScreen
import com.vayunmathur.taxi.ui.RideTrackingScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class TaxiDeepAuditTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val http = TaxiPass3FakeHttp()

    @BeforeTest
    fun setUp() {
        LyftTokenStore.sealerForTest = FakeTokenSealer()
        http.install()
        runBlocking { LyftTokenStore(context).clear() }
    }

    @AfterTest
    fun tearDown() {
        http.uninstall()
        runBlocking { LyftTokenStore(context).clear() }
        LyftTokenStore.sealerForTest = null
    }

    @Test
    fun sensitiveModelsRedactSecretsInToString() {
        val card = NewCard("4111111111114242", 12, 2030, "987", "94101")
        val cardText = card.toString()
        assertFalse(cardText.contains("4111111111114242"))
        assertFalse(cardText.contains("987"))
        assertTrue(cardText.contains("4242"))

        val token =
            LyftToken(
                accessToken = "super-secret-access",
                refreshToken = "super-secret-refresh",
                expiresIn = 3600,
                userId = "u1",
            )
        val tokenText = token.toString()
        assertFalse(tokenText.contains("super-secret-access"))
        assertFalse(tokenText.contains("super-secret-refresh"))
    }

    @Test
    fun latLngValidationChecksBoundsAndFiniteness() {
        assertTrue(LatLng(37.7749, -122.4194).isValid())
        assertTrue(LatLng(-90.0, 180.0).isValid())
        assertFalse(LatLng(90.1, 0.0).isValid())
        assertFalse(LatLng(0.0, -180.1).isValid())
        assertFalse(LatLng(Double.NaN, 0.0).isValid())
        assertFalse(LatLng(0.0, Double.POSITIVE_INFINITY).isValid())
    }

    @Test
    fun rideHandoffContractSanitizesControlCharsAndCapsLength() {
        val longLabel = "A".repeat(250)
        val uri =
            RideHandoffContract.bookingDeepLink(
                pickupLat = 37.7,
                pickupLng = -122.4,
                pickupLabel = "  Home\u0000\nLine  ",
                destLat = 37.8,
                destLng = -122.3,
                destLabel = longLabel,
            )
        val parsed = RideHandoffContract.parseBooking(uri)
        assertNotNull(parsed)
        assertEquals("HomeLine", parsed.pickup.name)
        assertEquals(200, parsed.destination.name.length)
    }

    @Test
    fun uberWebNavigationAndHookAllowlistsRejectUnsafeUrls() {
        assertTrue(UberWeb.isAllowedNavigationUrl("https://m.uber.com/looking"))
        assertTrue(UberWeb.isAllowedNavigationUrl("https://auth.uber.com/v2/"))
        assertTrue(UberWeb.isAllowedNavigationUrl("https://uber.com/"))
        assertFalse(UberWeb.isAllowedNavigationUrl("http://m.uber.com/"))
        assertFalse(UberWeb.isAllowedNavigationUrl("https://m.uber.com.evil.example/"))
        assertFalse(UberWeb.isAllowedNavigationUrl("file:///etc/passwd"))
        assertFalse(UberWeb.isAllowedNavigationUrl("javascript:alert(1)"))
        assertFalse(UberWeb.isAllowedNavigationUrl(null))

        assertTrue(UberWeb.isGraphqlHookUrl("https://m.uber.com/go/home"))
        assertFalse(UberWeb.isGraphqlHookUrl("https://auth.uber.com/v2/"))
        assertFalse(UberWeb.isGraphqlHookUrl("http://m.uber.com/"))

        assertEquals("https://auth.uber.com", UberWeb.safeLogHost("https://auth.uber.com/login?code=secret"))
    }

    @Test
    fun taxiPrefsPersistsAndMigratesLegacyNotificationFlag() =
        runBlocking {
            val legacy = context.getSharedPreferences("taxi_notifications", Context.MODE_PRIVATE)
            legacy.edit().putBoolean("has_asked_notifications", true).commit()
            val prefs = TaxiPrefs(context)
            assertTrue(prefs.hasAskedNotifications())
            legacy.edit().clear().commit()
            assertTrue(prefs.hasAskedNotifications())
        }

    @Test
    fun lyftSignOutClearsLocalTokensEvenWhenRevokeThrows() =
        runTest {
            LyftTokenStore(context).save(
                LyftToken(accessToken = "tok", refreshToken = "ref", expiresIn = 3600, userId = "1"),
            )
            http.performHandler = { throw IOException("offline") }
            val provider = LyftProvider(context)
            provider.signOut()
            assertFalse(provider.isSignedIn())
        }

    @Test
    fun networkClientsConvertTransportErrorsToFailedAndRethrowCancellation() =
        runTest {
            LyftTokenStore(context).save(
                LyftToken(accessToken = "tok", refreshToken = "ref", expiresIn = 3600, userId = "1"),
            )
            val provider = LyftProvider(context)
            val pickup = Place("Home", null, LatLng(37.7, -122.4))
            val dropoff = Place("Work", null, LatLng(37.8, -122.3))

            http.on("/") { throw IOException("connection reset") }
            http.performHandler = { throw IOException("connection reset") }
            assertTrue(provider.quotes(pickup, dropoff) is QuoteResult.Failed)
            assertTrue(provider.paymentMethods() is PaymentMethodsResult.Failed)
            assertTrue(provider.activeRide() is RideStatusResult.Failed)
            assertTrue(LyftAuth.verifySmsCode("+14155550100", "1234", "uuid") is LyftAuthResult.Failed)
            assertTrue(UberAuth.startPhoneLogin("1", "4155550100") is UberAuthResult.Failed)

            http.uninstall()
            http.install()
            http.on("/") { throw CancellationException("cancelled") }
            http.performHandler = { throw CancellationException("cancelled") }
            assertFailsWith<CancellationException> { provider.paymentMethods() }
            assertFailsWith<CancellationException> { provider.activeRide() }
            assertFailsWith<CancellationException> {
                LyftAuth.verifySmsCode("+14155550100", "1234", "uuid")
            }
            assertFailsWith<CancellationException> { UberAuth.startPhoneLogin("1", "4155550100") }
        }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun trackingScreenExpandedWidthRendersSideBySidePanel() {
        runBlocking {
            LyftTokenStore(context).save(
                LyftToken(accessToken = "tok", refreshToken = "ref", expiresIn = 3600, userId = "1"),
            )
        }
        http.on("/v1/activeride") {
            http.raw(
                200,
                """{"ride":{"ride_id":"r9","status":"approaching",
                  "driver":{"first_name":"Sam","last_name":"Lee","rating":4.8},
                  "vehicle":{"make":"Honda","model":"Civic","color":"Blue","license_plate":"7ABC123"},
                  "stops":[{"location":{"lat":37.7,"lng":-122.4},"kind":"pickup","completed":false,"eta_seconds":180}]}}""",
                url = it.url,
            )
        }
        http.on("/driver-location") {
            http.raw(200, """{"location":{"lat":37.71,"lng":-122.41}}""", url = it.url)
        }
        composeRule.setContent {
            CompositionLocalProvider(
                LocalNavResultRegistry provides remember { NavResultRegistry() },
            ) {
                RideTrackingScreen(rideId = "r9")
            }
        }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
            composeRule
                .onAllNodes(hasText("Sam Lee"))
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.onNodeWithText("Sam Lee").assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.cancel_ride)).assertIsDisplayed()
    }

    @Test
    fun currentRideScreenSurfacesErrorInsteadOfEmptyState() {
        runBlocking {
            LyftTokenStore(context).save(
                LyftToken(accessToken = "tok", refreshToken = "ref", expiresIn = 3600, userId = "1"),
            )
        }
        http.on("/v1/activeride") { http.raw(500, "down", "text/plain", it.url) }
        composeRule.setContent {
            CompositionLocalProvider(
                LocalNavResultRegistry provides remember { NavResultRegistry() },
            ) {
                CurrentRideScreen()
            }
        }
        val expected = context.getString(R.string.tracking_error, "Lyft returned HTTP 500: down")
        composeRule.waitUntil(timeoutMillis = 10_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
            composeRule
                .onAllNodes(hasText(expected))
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.onNodeWithText(expected).assertIsDisplayed()
    }
}
