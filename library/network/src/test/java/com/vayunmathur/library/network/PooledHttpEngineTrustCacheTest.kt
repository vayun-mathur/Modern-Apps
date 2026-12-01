package com.vayunmathur.library.network

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression: the no-redirect pooled client must rebuild when trust changes.
 * It previously returned its first-built instance unconditionally, so a later
 * `NetworkClient.init` with a narrower bundle (or SYSTEM) never took effect
 * for `execute(followRedirects = false)` — chains the new bundle should
 * reject kept validating, and chains it should accept kept failing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PooledHttpEngineTrustCacheTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @BeforeTest
    fun setUp() {
        PooledHttpEngine.resetForTests()
    }

    @AfterTest
    fun tearDown() {
        PooledHttpEngine.resetForTests()
        NetworkClient.init(context, TrustBundle.SYSTEM)
        BundledTrust.clearCache()
    }

    @Test
    fun noRedirectClientRebuildsWhenNarrowBundleReplacesSystem() {
        NetworkClient.init(context, TrustBundle.SYSTEM)
        val systemClient = PooledHttpEngine.clientFor(useSystemTrust = false, followRedirects = false)

        NetworkClient.init(context, TrustBundle.FIRST_PARTY)
        val narrowClient = PooledHttpEngine.clientFor(useSystemTrust = false, followRedirects = false)

        assertTrue(systemClient !== narrowClient, "no-redirect client kept the SYSTEM-trust instance")
        assertTrue(
            narrowClient.sslSocketFactory === NetworkClient.defaultSslSocketFactory,
            "no-redirect client is not pinned to the FIRST_PARTY factory",
        )
        assertTrue(
            systemClient.sslSocketFactory !== NetworkClient.defaultSslSocketFactory,
            "SYSTEM client unexpectedly shares the FIRST_PARTY factory",
        )
        // Same trust state keeps the shared pool instead of rebuilding per call.
        assertTrue(
            narrowClient === PooledHttpEngine.clientFor(useSystemTrust = false, followRedirects = false),
            "unchanged trust must reuse the no-redirect client",
        )
    }

    @Test
    fun noRedirectClientRebuildsWhenSystemReplacesNarrowBundle() {
        NetworkClient.init(context, TrustBundle.FIRST_PARTY)
        val narrowFactory = NetworkClient.defaultSslSocketFactory
        val narrowClient = PooledHttpEngine.clientFor(useSystemTrust = false, followRedirects = false)
        assertTrue(narrowClient.sslSocketFactory === narrowFactory)

        NetworkClient.init(context, TrustBundle.SYSTEM)
        val systemClient = PooledHttpEngine.clientFor(useSystemTrust = false, followRedirects = false)

        assertTrue(narrowClient !== systemClient, "no-redirect client kept the FIRST_PARTY instance")
        assertTrue(
            systemClient.sslSocketFactory !== narrowFactory,
            "no-redirect client still pins the FIRST_PARTY factory after SYSTEM init",
        )
    }

    @Test
    fun noRedirectClientRebuildsWhenUseSystemTrustToggles() {
        NetworkClient.init(context, TrustBundle.FIRST_PARTY)
        val narrowFactory = NetworkClient.defaultSslSocketFactory
        val narrowClient = PooledHttpEngine.clientFor(useSystemTrust = false, followRedirects = false)

        val systemClient = PooledHttpEngine.clientFor(useSystemTrust = true, followRedirects = false)

        assertTrue(narrowClient !== systemClient, "useSystemTrust=true kept the narrow-trust client")
        assertTrue(systemClient.sslSocketFactory !== narrowFactory)
    }
}
