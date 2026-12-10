package com.vayunmathur.home.domain

import kotlin.test.Test
import kotlin.test.assertEquals

/** Home-network matching: SSID when readable, BSSID when the SSID is redacted. */
class HomeNetworkMatcherTest {
    private val home = listOf(HomeNetwork(ssid = "Casa", bssid = "aa:bb:cc:dd:ee:ff"))

    @Test
    fun matchesOnSsid() {
        assertEquals(
            HomeMatch.HOME,
            HomeNetworkMatcher.match(WifiObservation.Connected("\"Casa\"", null), home),
        )
    }

    @Test
    fun fallsBackToBssidWhenSsidRedacted() {
        assertEquals(
            HomeMatch.HOME,
            HomeNetworkMatcher.match(
                WifiObservation.Connected(HomeNetworkMatcher.UNKNOWN_SSID, "AA:BB:CC:DD:EE:FF"),
                home,
            ),
        )
    }

    @Test
    fun unreadableIdentityIsUnknown() {
        assertEquals(
            HomeMatch.UNKNOWN,
            HomeNetworkMatcher.match(WifiObservation.Connected(null, null), home),
        )
    }

    @Test
    fun otherNetworkIsNotHome() {
        assertEquals(
            HomeMatch.NOT_HOME,
            HomeNetworkMatcher.match(WifiObservation.Connected("CoffeeShop", "11:22:33:44:55:66"), home),
        )
    }
}
