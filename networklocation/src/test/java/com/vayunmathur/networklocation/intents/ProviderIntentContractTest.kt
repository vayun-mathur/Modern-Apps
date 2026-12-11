package com.vayunmathur.networklocation.intents

import android.content.Intent
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ProviderIntentContractTest {
    @Test
    fun `bind validation requires exact framework actions`() {
        assertTrue(
            ProviderIntentContract.isValidNetworkLocationBind(
                Intent(ProviderIntentContract.ACTION_NETWORK_LOCATION_PROVIDER),
            ),
        )
        assertFalse(ProviderIntentContract.isValidNetworkLocationBind(null))
        assertFalse(ProviderIntentContract.isValidNetworkLocationBind(Intent()))
        assertFalse(
            ProviderIntentContract.isValidNetworkLocationBind(
                Intent(ProviderIntentContract.ACTION_GEOCODE_PROVIDER),
            ),
        )

        assertTrue(
            ProviderIntentContract.isValidGeocodeBind(
                Intent(ProviderIntentContract.ACTION_GEOCODE_PROVIDER),
            ),
        )
        assertFalse(ProviderIntentContract.isValidGeocodeBind(null))
        assertFalse(ProviderIntentContract.isValidGeocodeBind(Intent()))
        assertFalse(
            ProviderIntentContract.isValidGeocodeBind(
                Intent(ProviderIntentContract.ACTION_NETWORK_LOCATION_PROVIDER),
            ),
        )
    }

    @Test
    fun `coordinate validation enforces finite WGS-84 bounds`() {
        assertTrue(ProviderIntentContract.isValidCoordinate(0.0, 0.0))
        assertTrue(ProviderIntentContract.isValidCoordinate(-90.0, -180.0))
        assertTrue(ProviderIntentContract.isValidCoordinate(90.0, 180.0))
        assertFalse(ProviderIntentContract.isValidCoordinate(90.0001, 0.0))
        assertFalse(ProviderIntentContract.isValidCoordinate(-90.0001, 0.0))
        assertFalse(ProviderIntentContract.isValidCoordinate(0.0, 180.0001))
        assertFalse(ProviderIntentContract.isValidCoordinate(0.0, -180.0001))
        assertFalse(ProviderIntentContract.isValidCoordinate(Double.NaN, 0.0))
        assertFalse(ProviderIntentContract.isValidCoordinate(0.0, Double.POSITIVE_INFINITY))
        assertFalse(ProviderIntentContract.isValidCoordinate(Double.NEGATIVE_INFINITY, 0.0))
    }

    @Test
    fun `sanitizeLocationQuery strips NULs, rejects blanks, and caps without splitting surrogates`() {
        assertNull(ProviderIntentContract.sanitizeLocationQuery(""))
        assertNull(ProviderIntentContract.sanitizeLocationQuery("   \u0000  "))
        assertEquals(
            "Main St, Springfield, CA, US",
            ProviderIntentContract.sanitizeLocationQuery("  Main St, \u0000Springfield, CA, US  "),
        )

        val longAscii = "a".repeat(ProviderIntentContract.MAX_GEOCODE_QUERY_LENGTH + 100)
        val capped = ProviderIntentContract.sanitizeLocationQuery(longAscii)
        assertEquals(ProviderIntentContract.MAX_GEOCODE_QUERY_LENGTH, capped?.length)

        // Place a surrogate pair (U+1F600) straddling the cap boundary (index 511 and 512).
        val boundaryEmoji = "a".repeat(ProviderIntentContract.MAX_GEOCODE_QUERY_LENGTH - 1) + "\uD83D\uDE00tail"
        val safeCapped = ProviderIntentContract.sanitizeLocationQuery(boundaryEmoji)
        assertEquals(ProviderIntentContract.MAX_GEOCODE_QUERY_LENGTH - 1, safeCapped?.length)
        assertFalse(Character.isHighSurrogate(safeCapped!!.last()))
    }
}
