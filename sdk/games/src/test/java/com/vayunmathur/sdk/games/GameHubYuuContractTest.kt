package com.vayunmathur.sdk.games

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class GameHubYuuContractTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun yuuUrisAndProfileDefaults() {
        assertEquals(
            "content://${GameHubContract.AUTHORITY}/yuu/active",
            GameHubContract.buildActiveYuuUri().toString(),
        )
        assertEquals("content://${GameHubContract.AUTHORITY}/yuu", GameHubContract.buildYuusUri().toString())
        val profile = YuuProfile(id = 7L, name = "Alex", configJson = """{"hairStyle":3}""", isProfile = true)
        assertEquals(7L, profile.id)
        assertEquals("Alex", profile.name)
        assertTrue(profile.isProfile)
    }

    @Test
    fun fetchActiveYuuReturnsNullWhenHubAbsent() =
        runBlocking {
            val client = GameHubClient(context, "kart")
            assertNull(client.fetchActiveYuu())
        }
}
