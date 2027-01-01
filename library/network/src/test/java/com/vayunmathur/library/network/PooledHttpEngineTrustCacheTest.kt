package com.vayunmathur.library.network

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Regression: the no-redirect pooled client must rebuild when trust changes.
 * It previously returned its first-built instance unconditionally, so a later
 * `NetworkClient.initWithFactory` change never took effect for `execute(followRedirects = false)`.
 */
@RunWith(RobolectricTestRunner::class)
class PooledHttpEngineTrustCacheTest {
    private val testTls = Http2LoopbackTestSupport.TestTlsBundle.create(ipSan = byteArrayOf(127, 0, 0, 1))

    @BeforeTest
    fun setUp() {
        PooledHttpEngine.resetForTests()
        NetworkClient.initWithFactory(null)
    }

    @AfterTest
    fun tearDown() {
        PooledHttpEngine.resetForTests()
        NetworkClient.initWithFactory(null)
    }

    @Test
    fun noRedirectClientRebuildsWhenCustomFactoryReplacesDefault() {
        NetworkClient.initWithFactory(null)
        val defaultClient = PooledHttpEngine.clientFor(useSystemTrust = false, followRedirects = false)

        NetworkClient.initWithFactory(testTls.clientFactory, testTls.clientTrustManager)
        val customClient = PooledHttpEngine.clientFor(useSystemTrust = false, followRedirects = false)

        assertTrue(defaultClient !== customClient, "no-redirect client kept the default-trust instance")
        assertTrue(
            customClient.sslSocketFactory === testTls.clientFactory,
            "no-redirect client is not pinned to the installed test factory",
        )
        assertTrue(
            defaultClient.sslSocketFactory !== testTls.clientFactory,
            "default client unexpectedly shares the installed test factory",
        )
        // Same trust state keeps the shared pool instead of rebuilding per call.
        assertTrue(
            customClient === PooledHttpEngine.clientFor(useSystemTrust = false, followRedirects = false),
            "unchanged trust must reuse the no-redirect client",
        )
    }

    @Test
    fun noRedirectClientRebuildsWhenDefaultReplacesCustomFactory() {
        NetworkClient.initWithFactory(testTls.clientFactory, testTls.clientTrustManager)
        val customClient = PooledHttpEngine.clientFor(useSystemTrust = false, followRedirects = false)
        assertTrue(customClient.sslSocketFactory === testTls.clientFactory)

        NetworkClient.initWithFactory(null)
        val defaultClient = PooledHttpEngine.clientFor(useSystemTrust = false, followRedirects = false)

        assertTrue(customClient !== defaultClient, "no-redirect client kept the custom-factory instance")
        assertTrue(
            defaultClient.sslSocketFactory !== testTls.clientFactory,
            "no-redirect client still pins the custom factory after reset to default",
        )
    }

    @Test
    fun noRedirectClientRebuildsWhenUseSystemTrustToggles() {
        NetworkClient.initWithFactory(testTls.clientFactory, testTls.clientTrustManager)
        val customClient = PooledHttpEngine.clientFor(useSystemTrust = false, followRedirects = false)

        val systemClient = PooledHttpEngine.clientFor(useSystemTrust = true, followRedirects = false)

        assertTrue(customClient !== systemClient, "useSystemTrust=true kept the custom-factory client")
        assertTrue(systemClient.sslSocketFactory !== testTls.clientFactory)
    }
}
