package com.vayunmathur.contacts.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pure JVM tests for SIM/eSIM identity, capability models, EF padding normalization,
 * optimistic write overlay + bounded convergence (#1001/#841/#934), and account/mirror
 * deduplication policies.
 */
class SimDomainPoliciesTest {
    private companion object {
        const val T0 = 1_700_000_000_000L
    }

    @Test
    fun slotAddressedIdsAreStableAcrossEditsAndDistinctPerSlot() {
        val original =
            SimRecord(
                rawId = 7L,
                name = "Aisha Rahman",
                number = "+14155550102",
                emails = null,
                subscriptionId = 1,
                recordNumber = 7,
            )
        val renamed = original.copy(name = "Aisha Khan", number = "+14155550199", emails = "khan@x.com")
        val sibling = original.copy(rawId = 8L, recordNumber = 8)
        val otherSimSameSlot = original.copy(subscriptionId = 2)

        val idOriginal = SimIdentity.syntheticIdFor(original)
        val idRenamed = SimIdentity.syntheticIdFor(renamed)
        val idSibling = SimIdentity.syntheticIdFor(sibling)
        val idOtherSim = SimIdentity.syntheticIdFor(otherSimSameSlot)

        assertTrue(idOriginal < SimIdentity.LEGACY_SYNTHETIC_ID_BASE)
        assertEquals(idOriginal, idRenamed, "slot-addressed ID must stay stable across edits (#888)")
        assertNotEquals(idOriginal, idSibling, "different slots must get distinct IDs (#968)")
        assertNotEquals(idOriginal, idOtherSim, "same slot on different SIMs must get distinct IDs")
    }

    @Test
    fun legacyRecordsPreserveOccurrenceDistinctIdsAndDeduplication() {
        val dup1 = SimRecord(rawId = 10L, name = "Dup", number = "+111", subscriptionId = 1, recordNumber = null)
        val dup2 = SimRecord(rawId = 11L, name = "Dup", number = "+111", subscriptionId = 1, recordNumber = null)
        val rereadDup1 = dup1.copy()

        val deduped = SimIdentity.deduplicateRecords(listOf(dup1, rereadDup1, dup2))
        assertEquals(listOf(10L, 11L), deduped.map { it.rawId })

        val ids = SimIdentity.syntheticIdsFor(deduped)
        assertEquals(2, ids.toSet().size)
        assertEquals(0, SimIdentity.findRecordIndexForId(deduped, ids[0]))
        assertEquals(1, SimIdentity.findRecordIndexForId(deduped, ids[1]))
    }

    @Test
    fun delimitedNormalizationStripsTrailingSeparatorsAndEfPadding() {
        assertEquals("a@x.com", SimIdentity.normalizeDelimited("a@x.com,", ','))
        assertEquals("a@x.com,b@x.com", SimIdentity.normalizeDelimited("a@x.com, b@x.com,", ','))
        assertEquals("a@x.com", SimIdentity.normalizeDelimited("a@x.com\u0000,\u00FF", ','))
        assertEquals("+999", SimIdentity.normalizeDelimited("+999:\uFFFF", ':'))
        assertNull(SimIdentity.normalizeDelimited(",\u00FF,", ','))
        assertEquals("a@x.com", SimIdentity.normalizeEmail("a@x.com,b@x.com,"))
        assertEquals(listOf("a@x.com", "b@x.com"), SimIdentity.splitDelimitedEmails("a@x.com, b@x.com,"))
    }

    @Test
    fun simProfileCapabilitiesSeparateWritableAdnFromReadOnlyEsim() {
        val physical =
            SimProfile(
                subscriptionId = 1,
                slotIndex = 0,
                displayName = "SIM 1",
                carrierName = "T-Mobile",
                phoneNumber = "+14155550100",
                isEmbedded = false,
                adnCapabilities = SimAdnCapabilities(250, 12, 16, 40),
            )
        val dataEsim =
            SimProfile(
                subscriptionId = 2,
                slotIndex = 1,
                displayName = "Travel",
                carrierName = "Airalo",
                phoneNumber = "+442079460958",
                isEmbedded = true,
                adnCapabilities = SimAdnCapabilities(0, 0, 0, 0),
            )
        val legacyFallbackSim =
            SimProfile(
                subscriptionId = 3,
                slotIndex = 0,
                displayName = null,
                carrierName = null,
                phoneNumber = null,
                isEmbedded = false,
                adnCapabilities = null,
            )

        assertTrue(physical.supportsWritablePhonebook)
        assertTrue(physical.hasPhoneNumber)
        assertFalse(dataEsim.supportsWritablePhonebook, "ADN-less eSIM must not advertise writable storage")
        assertTrue(dataEsim.hasPhoneNumber, "ADN-less eSIM still exposes its own phone number (#971)")
        assertTrue(legacyFallbackSim.supportsWritablePhonebook)
        assertFalse(legacyFallbackSim.hasPhoneNumber)
    }

    @Test
    fun optimisticInsertSurvivesStaleProviderReadsAndSettlesOnConvergence() {
        val overlay = SimWriteOverlay(ttlMs = 10_000L)
        val existing = SimRecord(rawId = 1, name = "Alice", number = "+111", subscriptionId = 1, recordNumber = 1)
        val created = SimRecord(rawId = 2, name = "Bob", number = "+222", subscriptionId = 1, recordNumber = 2)

        val immediate = overlay.recordInsert(listOf(existing), created, T0)
        assertEquals(listOf("Alice", "Bob"), immediate.map { it.name })
        assertTrue(overlay.hasPending(T0))

        val staleTick1 = overlay.reconcile(listOf(existing), T0 + 500L)
        assertEquals(listOf("Alice", "Bob"), staleTick1.effectiveRecords.map { it.name })
        assertTrue(staleTick1.hasPendingMutations)

        val staleTick2 = overlay.reconcile(listOf(existing), T0 + 2_500L)
        assertEquals(listOf("Alice", "Bob"), staleTick2.effectiveRecords.map { it.name })
        assertTrue(staleTick2.hasPendingMutations)

        val converged = overlay.reconcile(listOf(existing, created), T0 + 4_000L)
        assertEquals(listOf("Alice", "Bob"), converged.effectiveRecords.map { it.name })
        assertFalse(converged.hasPendingMutations)
        assertFalse(overlay.hasPending(T0 + 4_000L))
    }

    @Test
    fun optimisticSlotUpdateAndDeleteKeepSiblingDuplicatesIntact() {
        val overlay = SimWriteOverlay(ttlMs = 10_000L)
        val slot1 = SimRecord(rawId = 1, name = "Dup", number = "+111", subscriptionId = 1, recordNumber = 1)
        val slot2 = SimRecord(rawId = 2, name = "Dup", number = "+111", subscriptionId = 1, recordNumber = 2)
        val editedSlot1 = slot1.copy(name = "Edited", number = "+999")

        val afterEdit = overlay.recordUpdate(listOf(slot1, slot2), slot1, editedSlot1, T0)
        assertEquals(listOf("Edited", "Dup"), afterEdit.map { it.name })

        val staleEdit = overlay.reconcile(listOf(slot1, slot2), T0 + 1_000L)
        assertEquals(listOf("Edited", "Dup"), staleEdit.effectiveRecords.map { it.name })
        assertTrue(staleEdit.hasPendingMutations)

        val settledEdit = overlay.reconcile(listOf(editedSlot1, slot2), T0 + 2_000L)
        assertEquals(listOf("Edited", "Dup"), settledEdit.effectiveRecords.map { it.name })
        assertFalse(settledEdit.hasPendingMutations)

        val afterDelete = overlay.recordDelete(listOf(editedSlot1, slot2), slot2, T0 + 3_000L)
        assertEquals(listOf("Edited"), afterDelete.map { it.name })
        val staleDelete = overlay.reconcile(listOf(editedSlot1, slot2), T0 + 3_500L)
        assertEquals(listOf("Edited"), staleDelete.effectiveRecords.map { it.name })
        val settledDelete = overlay.reconcile(listOf(editedSlot1), T0 + 4_000L)
        assertEquals(listOf("Edited"), settledDelete.effectiveRecords.map { it.name })
        assertFalse(settledDelete.hasPendingMutations)
    }

    @Test
    fun legacyContentOverlayHandlesDuplicateCountsAndExpiration() {
        val overlay = SimWriteOverlay(ttlMs = 5_000L)
        val dup = SimRecord(rawId = -1L, name = "Dup", number = "+111", subscriptionId = 1, recordNumber = null)

        val afterInsert = overlay.recordInsert(listOf(dup), dup, T0)
        assertEquals(2, afterInsert.size)
        assertEquals(2, overlay.reconcile(listOf(dup), T0 + 1_000L).effectiveRecords.size)
        val expired = overlay.reconcile(listOf(dup), T0 + 6_000L)
        assertEquals(1, expired.effectiveRecords.size)
        assertFalse(expired.hasPendingMutations)
    }

    @Test
    fun accountPolicyDeduplicatesProviderMirroredSimContactsOneToOne() {
        val simProfiles =
            listOf(
                SimProfile(subscriptionId = 10, slotIndex = 0, displayName = "SIM 1", carrierName = "Carrier"),
            )
        val providerSims =
            listOf(
                ProviderSimAccount(name = "SIM1", type = "com.android.sim", simSlotIndex = 0, efType = 1),
            )
        val directSim =
            listOf(
                SimRecord(rawId = 1, name = "Alice", number = "+1 415-555-0101", subscriptionId = 10, recordNumber = 1),
                SimRecord(rawId = 2, name = "Dup", number = "+111", subscriptionId = 10, recordNumber = 2),
            )
        val providerContacts =
            listOf(
                ProviderContactSummary(101L, "SIM1", "com.android.sim", "Alice", "+14155550101"),
                ProviderContactSummary(102L, "SIM1", "com.android.sim", "Dup", "+111"),
                ProviderContactSummary(103L, "SIM1", "com.android.sim", "Dup", "+111"),
                ProviderContactSummary(104L, "me@gmail.com", "com.google", "Alice", "+14155550101"),
            )

        val suppressed =
            AccountPolicy.suppressedMirroredProviderSimContactIds(
                providerContacts = providerContacts,
                directSimRecords = directSim,
                providerSimAccounts = providerSims,
                simProfiles = simProfiles,
            )
        assertEquals(setOf(101L, 102L), suppressed)

        val redundant =
            AccountPolicy.redundantProviderSimAccounts(
                providerSimAccounts = providerSims,
                simProfiles = simProfiles,
                remainingProviderContacts = listOf(providerContacts[3]),
            )
        assertEquals(setOf("SIM1" to "com.android.sim"), redundant)
    }

    @Test
    fun accountPolicyValidatesLocalRenameAndDefaultNewContactAccount() {
        assertEquals(
            AccountRenameGuard.NOT_LOCAL,
            AccountPolicy.validateLocalRename(
                LocalRenameRequest("", "", "Renamed", isLocalType = true, isDefaultLocal = true, emptyList()),
            ),
        )
        assertEquals(
            AccountRenameGuard.COLLISION,
            AccountPolicy.validateLocalRename(
                LocalRenameRequest(
                    accountName = "Work",
                    accountType = "local",
                    trimmedNewName = "family",
                    isLocalType = true,
                    isDefaultLocal = false,
                    existingAccounts = listOf("Family" to "local", "Work" to "local"),
                ),
            ),
        )
        assertEquals(
            "me@gmail.com" to "com.google",
            AccountPolicy.defaultNewContactAccount(
                lastSelected = "" to "",
                isMessengerType = { false },
                isRestricted = { n, t -> n.isEmpty() && t.isEmpty() },
                cloudFallback = "me@gmail.com" to "com.google",
            ),
        )
    }
}
