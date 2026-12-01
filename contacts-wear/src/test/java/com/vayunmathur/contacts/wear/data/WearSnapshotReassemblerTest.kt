package com.vayunmathur.contacts.wear.data


import com.vayunmathur.library.wearlink.contacts.WearContact
import com.vayunmathur.library.wearlink.contacts.WearContactsChunk
import com.vayunmathur.library.wearlink.contacts.WearContactsManifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WearSnapshotReassemblerTest {

    private val manifest = WearContactsManifest(5L, 2, 3, 3, false, 1L)
    private val c0 = WearContactsChunk(5L, 0, listOf(WearContact(1L, "A"), WearContact(2L, "B")))
    private val c1 = WearContactsChunk(5L, 1, listOf(WearContact(3L, "C")))

    @Test
    fun `incomplete generations apply nothing, complete applies in order`() {
        val r = WearSnapshotReassembler()
        assertNull(r.onChunk(c0))
        assertNull(r.onManifest(manifest))
        val done = r.onChunk(c1)
        assertEquals(listOf("A", "B", "C"), done?.contacts?.map { it.name })
    }

    @Test
    fun `next generation chunks arriving before its manifest are applied`() {
        val r = WearSnapshotReassembler()
        r.onManifest(manifest)
        r.onChunk(c0)
        assertEquals(3, r.onChunk(c1)?.contacts?.size)

        // Any-order delivery on the next sync: both gen-6 chunks land while the
        // gen-5 manifest is still current, then the gen-6 manifest arrives.
        // Previously the gen-6 chunks were dropped as "stale" and the watch
        // kept showing the gen-5 snapshot forever.
        val manifest6 = WearContactsManifest(6L, 2, 3, 3, false, 2L)
        val d0 = WearContactsChunk(6L, 0, listOf(WearContact(4L, "D"), WearContact(5L, "E")))
        val d1 = WearContactsChunk(6L, 1, listOf(WearContact(6L, "F")))
        assertNull(r.onChunk(d0))
        assertNull(r.onChunk(d1))
        val done = r.onManifest(manifest6)
        assertEquals(listOf("D", "E", "F"), done?.contacts?.map { it.name })
        assertEquals(6L, done?.manifest?.generation)
    }

    @Test
    fun `stale chunk cached before any manifest does not pollute the next generation`() {
        val r = WearSnapshotReassembler()
        assertNull(r.onChunk(c0.copy(generation = 4L)))
        assertNull(r.onChunk(c1))
        // Gen-4 chunk at index 0 was superseded by the gen-5 cache and the
        // gen-5 manifest must not complete from it.
        assertNull(r.onManifest(manifest))
        val done = r.onChunk(c0)
        assertEquals(listOf("A", "B", "C"), done?.contacts?.map { it.name })
    }

    @Test
    fun `stale generation chunks are ignored`() {
        val r = WearSnapshotReassembler()
        r.onManifest(manifest)
        assertNull(r.onChunk(c0.copy(generation = 4L)))
        assertNull(r.onChunk(c1.copy(generation = 4L)))
        r.onChunk(c0)
        assertEquals(3, r.onChunk(c1)?.contacts?.size)
    }
}
