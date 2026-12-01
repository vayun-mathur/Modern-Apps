package com.vayunmathur.communicate.service.car

import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.SmsThread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression: the sectioned (API 8+) car thread list grouped by a fixed
 * line order that omitted RCS, so RCS threads returned by
 * `loadSmsThreadsMerged` never reached the car — while the legacy flat
 * list (and the phone list) showed them, and the car session already
 * mapped RCS threads to a replyable line choice.
 */
class CommunicateCarThreadListSectionsTest {

    private fun thread(line: CommunicateLine, id: Long) = SmsThread(
        threadId = id,
        address = "+14155550102",
        displayName = "Alice",
        snippet = "hi",
        timestampMillis = id,
        unreadCount = 0,
        line = line,
        remoteId = "remote-$id",
    )

    @Test
    fun `rcs thread gets its own section instead of being dropped`() {
        val rcs = thread(CommunicateLine.Rcs, 1L)
        val sections = CommunicateCarThreadListScreen.sectionsFor(listOf(rcs))
        assertEquals(listOf("RCS" to listOf(rcs)), sections)
    }

    @Test
    fun `every merged line is represented and no thread is dropped`() {
        val threads = CommunicateLine.entries.mapIndexed { index, line ->
            thread(line, (index + 1).toLong())
        }
        val sections = CommunicateCarThreadListScreen.sectionsFor(threads)
        assertEquals(CommunicateLine.entries.size, sections.size)
        assertEquals(
            CommunicateCarThreadListScreen.LINE_ORDER.map { it.second },
            sections.map { it.first },
        )
        assertEquals(threads.toSet(), sections.flatMap { it.second }.toSet())
    }

    @Test
    fun `empty lines are omitted and section order follows line order`() {
        val signal = thread(CommunicateLine.Signal, 2L)
        val sim = thread(CommunicateLine.Sim, 1L)
        val sections = CommunicateCarThreadListScreen.sectionsFor(listOf(signal, sim))
        assertEquals(listOf("SIM", "Signal"), sections.map { it.first })
        assertTrue(sections.all { it.second.isNotEmpty() })
    }
}
