package com.vayunmathur.rageshake.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RageshakeClientRegistryTest {
    @Test
    fun sensorStartsOnFirstClientAndStopsOnLast() {
        var starts = 0
        var stops = 0
        val registry =
            RageshakeClientRegistry<String, String>(
                onStartListening = { starts++ },
                onStopListening = { stops++ },
            )

        registry.register("a", "client-a")
        assertEquals(1, starts)
        assertEquals(0, stops)

        registry.register("b", "client-b")
        assertEquals(1, starts)
        assertEquals(0, stops)

        assertTrue(registry.unregister("a"))
        assertEquals(1, starts)
        assertEquals(0, stops)
        assertEquals(1, registry.size)

        assertTrue(registry.unregister("b"))
        assertEquals(1, starts)
        assertEquals(1, stops)
        assertEquals(0, registry.size)
        assertFalse(registry.unregister("b"))
    }

    @Test
    fun deadClientIsPrunedDuringNotifyAndStopsSensorWhenLast() {
        var starts = 0
        var stops = 0
        val removed = mutableListOf<String>()
        val delivered = mutableListOf<String>()
        val registry =
            RageshakeClientRegistry<String, String>(
                onStartListening = { starts++ },
                onStopListening = { stops++ },
                onRemoved = { key, _ -> removed.add(key) },
            )

        registry.register("live", "L")
        registry.register("dead", "D")

        registry.notifyAll { value ->
            if (value == "D") {
                false
            } else {
                delivered.add(value)
                true
            }
        }
        assertEquals(listOf("L"), delivered)
        assertEquals(listOf("dead"), removed)
        assertEquals(1, registry.size)
        assertEquals(0, stops)

        // Now kill the remaining client.
        registry.notifyAll { false }
        assertEquals(listOf("dead", "live"), removed)
        assertEquals(0, registry.size)
        assertEquals(1, stops)
    }

    @Test
    fun clearRemovesAllClientsAndStopsOnce() {
        var stops = 0
        val removed = mutableListOf<String>()
        val registry =
            RageshakeClientRegistry<String, String>(
                onStartListening = {},
                onStopListening = { stops++ },
                onRemoved = { key, _ -> removed.add(key) },
            )

        registry.clear()
        assertEquals(0, stops)

        registry.register("a", "A")
        registry.register("b", "B")
        registry.clear()
        assertEquals(listOf("a", "b"), removed)
        assertEquals(1, stops)
        assertEquals(0, registry.size)
    }
}
