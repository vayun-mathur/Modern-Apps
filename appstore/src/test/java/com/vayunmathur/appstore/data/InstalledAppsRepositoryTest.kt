package com.vayunmathur.appstore.data

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The installed-apps sweep against Robolectric's PackageManager, which
 * registers this test app as an installed non-system package.
 */
@RunWith(RobolectricTestRunner::class)
class InstalledAppsRepositoryTest {

    private lateinit var context: Context

    @BeforeTest
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `flows start empty before the first refresh`() {
        val repo = InstalledAppsRepository(context)
        assertTrue(repo.apps.value.isEmpty())
        assertTrue(repo.updatable.value.isEmpty())
        assertTrue(repo.icons.value.isEmpty())
    }

    @Test
    fun `refresh lists the test app itself with its version`() = runTest {
        val repo = InstalledAppsRepository(context)
        repo.refresh()
        val own = repo.apps.value.find { it.packageName == context.packageName }
        assertTrue(own != null, "own package missing from ${repo.apps.value.map { it.packageName }}")
        assertEquals(context.packageName, own.packageName)
        assertTrue(own.name.isNotBlank())
    }

    @Test
    fun `updatable is a subset of apps and icons key by package`() = runTest {
        val repo = InstalledAppsRepository(context)
        repo.refresh()
        val packages = repo.apps.value.map { it.packageName }.toSet()
        assertTrue(repo.updatable.value.all { it.packageName in packages })
        assertTrue(repo.icons.value.keys.all { it in packages })
    }

    @Test
    fun `refresh with iconScope returns before slow icon decoding finishes`() = runBlocking {
        val iconGate = CountDownLatch(1)
        val iconStarted = CountDownLatch(1)
        val iconScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val repo = InstalledAppsRepository(
                context = context,
                iconScope = iconScope,
                iconDispatcher = Dispatchers.IO,
                iconLoader = { _, _ ->
                    iconStarted.countDown()
                    iconGate.await(5, TimeUnit.SECONDS)
                    ColorDrawable(Color.BLUE)
                },
            )

            repo.refresh()

            // Package metadata is published immediately while icon decoding is still blocked.
            assertTrue(
                repo.apps.value.any { it.packageName == context.packageName },
                "apps should populate before icons finish",
            )
            assertTrue(
                repo.icons.value.isEmpty(),
                "icons should still be empty while iconLoader is blocked",
            )
            assertTrue(iconStarted.await(5, TimeUnit.SECONDS), "async icon decoding never started")

            iconGate.countDown()
            val hydrated = withTimeout(5_000L) {
                repo.icons.first { context.packageName in it }
            }
            assertTrue(context.packageName in hydrated)
        } finally {
            iconGate.countDown()
            iconScope.cancel()
        }
    }
}
