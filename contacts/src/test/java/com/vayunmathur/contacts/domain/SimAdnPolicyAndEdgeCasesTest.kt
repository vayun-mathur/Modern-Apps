package com.vayunmathur.contacts.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pure JVM regression tests pinning SIM/eSIM `EF_ADN` field rules, GSM-7 vs UCS-2/emoji
 * byte limits, dual-SIM mirror-dedup slot isolation, removed-SIM default-account fallback,
 * and optimistic write-overlay reconciliation edge cases.
 */
class SimAdnPolicyAndEdgeCasesTest {
    private companion object {
        const val T0 = 1_700_000_000_000L
    }

    @Test
    fun sanitizePhoneNumberStripsFormattingBidiAndEfPaddingAndMapsDtmf() {
        assertEquals("4155550100", SimAdnPolicy.sanitizePhoneNumber("(415) 555-0100"))
        assertEquals("+14155550100", SimAdnPolicy.sanitizePhoneNumber("+1 (415) 555-0100"))
        assertEquals("+14155550100", SimAdnPolicy.sanitizePhoneNumber("\u202A+1 415.555.0100\u202C"))
        assertEquals("+14155550100,123;4", SimAdnPolicy.sanitizePhoneNumber("+1 415-555-0100p123w4"))
        assertEquals("*#06#", SimAdnPolicy.sanitizePhoneNumber("*#06#\u0000\u00FF"))
        assertEquals("notanumber", SimAdnPolicy.sanitizePhoneNumber("not-a-number"))

        assertTrue(SimAdnPolicy.isDialablePhoneNumber("4155550100"))
        assertTrue(SimAdnPolicy.isDialablePhoneNumber("+14155550100,123;4"))
        assertTrue(SimAdnPolicy.isDialablePhoneNumber("*#06#"))
        assertFalse(SimAdnPolicy.isDialablePhoneNumber(""))
        assertFalse(SimAdnPolicy.isDialablePhoneNumber("notanumber"))
        assertFalse(SimAdnPolicy.isDialablePhoneNumber("415+555"))
        assertFalse(SimAdnPolicy.isDialablePhoneNumber(",,,"))
    }

    @Test
    fun encodedNameByteLengthAccountsForGsm7ExtensionsUcs2AndEmojiSurrogates() {
        assertEquals(0, SimAdnPolicy.encodedNameByteLength(""))
        assertEquals(14, SimAdnPolicy.encodedNameByteLength("Alice Johnson!"))
        // GSM-7 extension table characters (€, [, ]) take 2 bytes each (ESC + code): 1 + 2 + 2 + 1 + 2 = 8.
        assertEquals(8, SimAdnPolicy.encodedNameByteLength("A€[1]"))
        // Non-GSM-7 BMP characters (Cyrillic / CJK / acute á) switch the whole field to UCS-2: 1 + 2*len.
        assertEquals(13, SimAdnPolicy.encodedNameByteLength("Привет")) // 6 BMP chars -> 1 + 12 = 13
        assertEquals(15, SimAdnPolicy.encodedNameByteLength("Приветь")) // 7 BMP chars -> 1 + 14 = 15
        // Emoji uses a UTF-16 surrogate pair (2 code units = 4 bytes in UCS-2): 3 emoji -> 1 + 12 = 13.
        assertEquals(13, SimAdnPolicy.encodedNameByteLength("😀🎉🚀"))
        assertEquals(17, SimAdnPolicy.encodedNameByteLength("😀🎉🚀🔥"))
    }

    @Test
    fun validateWriteEnforcesPhoneRequiredDialabilityAndEncodedNameLength() {
        val caps =
            SimAdnCapabilities(
                maxRecords = 250,
                recordCount = 249,
                nameMaxLength = 14,
                phoneNumberMaxLength = 20,
            )

        assertNull(
            SimAdnPolicy.validateWrite("", "+14155550100", "+1 (415) 555-0100", true, caps, true),
        )
        assertEquals(
            SimWriteFailureReason.PHONE_REQUIRED,
            SimAdnPolicy.validateWrite("Alice", "", "", true, caps, true),
        )
        assertEquals(
            SimWriteFailureReason.INVALID_PHONE,
            SimAdnPolicy.validateWrite("Alice", "abc", "a-b-c", true, caps, true),
        )
        assertEquals(
            SimWriteFailureReason.NAME_TOO_LONG,
            SimAdnPolicy.validateWrite("Alice 😀🎉", "+14155550100", "+14155550100", true, caps, true),
        )
        assertEquals(
            SimWriteFailureReason.PHONE_TOO_LONG,
            SimAdnPolicy.validateWrite("Alice", "+123456789012345678901", "+123456789012345678901", true, caps, true),
        )
    }

    @Test
    fun validateWriteEnforcesCapacityAndNonWritableEsimLimits() {
        val fullCaps = SimAdnCapabilities(maxRecords = 250, recordCount = 250, nameMaxLength = 14, phoneNumberMaxLength = 20)
        assertEquals(
            SimWriteFailureReason.STORAGE_FULL,
            SimAdnPolicy.validateWrite("Alice", "+14155550100", "+14155550100", true, fullCaps, true),
        )
        assertNull(
            SimAdnPolicy.validateWrite("Alice", "+14155550100", "+14155550100", false, fullCaps, true),
        )
        assertEquals(
            SimWriteFailureReason.NOT_WRITABLE,
            SimAdnPolicy.validateWrite(
                "Alice",
                "+14155550100",
                "+14155550100",
                true,
                SimAdnCapabilities(0, 0, 0, 0),
                true,
            ),
        )
    }

    @Test
    fun classifyProviderExceptionMapsCommonSimHardwareErrors() {
        assertEquals(
            SimWriteFailureReason.STORAGE_FULL,
            SimAdnPolicy.classifyProviderException(IllegalStateException("EF_ADN is full")),
        )
        assertEquals(
            SimWriteFailureReason.NAME_TOO_LONG,
            SimAdnPolicy.classifyProviderException(IllegalArgumentException("Name length exceeds max")),
        )
        assertEquals(
            SimWriteFailureReason.PHONE_TOO_LONG,
            SimAdnPolicy.classifyProviderException(IllegalArgumentException("Phone number is too long")),
        )
        assertEquals(
            SimWriteFailureReason.PHONE_REQUIRED,
            SimAdnPolicy.classifyProviderException(IllegalArgumentException("Phone number is required")),
        )
        assertEquals(
            SimWriteFailureReason.INVALID_PHONE,
            SimAdnPolicy.classifyProviderException(IllegalArgumentException("Invalid dialable phone number")),
        )
        assertEquals(
            SimWriteFailureReason.NOT_WRITABLE,
            SimAdnPolicy.classifyProviderException(UnsupportedOperationException("EF_ADN unsupported")),
        )
    }

    @Test
    fun dualSimMirrorDedupNeverCrossSuppressesSlotsOrCollidesWithInvalidSlotIndex() {
        val profiles =
            listOf(
                SimProfile(subscriptionId = 1, slotIndex = 0, displayName = "SIM 1", carrierName = "A"),
                // Inactive/embedded profile with INVALID_SIM_SLOT_INDEX (-1) must NOT act as UNKNOWN_SLOT.
                SimProfile(
                    subscriptionId = 2,
                    slotIndex = -1,
                    displayName = "eSIM",
                    carrierName = "B",
                    isEmbedded = true,
                ),
            )
        val providerSims =
            listOf(
                ProviderSimAccount(name = "SIM1", type = "com.android.sim", simSlotIndex = 0, efType = 1),
                ProviderSimAccount(name = "SIM2", type = "com.android.sim", simSlotIndex = 1, efType = 1),
            )
        // Direct SIM only loaded subId=2 (slotIndex=-1) and subId=99 (unmapped); slot 0 & slot 1 have no direct rows.
        val directSim =
            listOf(
                SimRecord(rawId = 1, name = "Alice", number = "+14155550100", subscriptionId = 2, recordNumber = 1),
                SimRecord(rawId = 2, name = "Bob", number = "+14155550200", subscriptionId = 99, recordNumber = 1),
            )
        val providerContacts =
            listOf(
                ProviderContactSummary(101L, "SIM1", "com.android.sim", "Alice", "+14155550100"),
                ProviderContactSummary(102L, "SIM2", "com.android.sim", "Bob", "+14155550200"),
            )

        val suppressed =
            AccountPolicy.suppressedMirroredProviderSimContactIds(
                providerContacts = providerContacts,
                directSimRecords = directSim,
                providerSimAccounts = providerSims,
                simProfiles = profiles,
            )
        assertTrue(suppressed.isEmpty(), "unmapped/invalid-slot direct rows must not suppress other slots: $suppressed")
    }

    @Test
    fun defaultNewContactAccountFallsBackWhenLastSelectedSimWasRemoved() {
        val fallbackLocal =
            AccountPolicy.defaultNewContactAccount(
                lastSelected = "2" to "com.vayunmathur.contacts.sim",
                isMessengerType = { false },
                isRestricted = { _, _ -> false },
                cloudFallback = null,
                isAvailable = { name, type -> type != "com.vayunmathur.contacts.sim" || name == "1" },
            )
        assertEquals("" to "", fallbackLocal)

        val fallbackCloud =
            AccountPolicy.defaultNewContactAccount(
                lastSelected = "2" to "com.vayunmathur.contacts.sim",
                isMessengerType = { false },
                isRestricted = { n, t -> n.isEmpty() && t.isEmpty() },
                cloudFallback = "me@gmail.com" to "com.google",
                isAvailable = { _, type -> type != "com.vayunmathur.contacts.sim" },
            )
        assertEquals("me@gmail.com" to "com.google", fallbackCloud)
    }

    @Test
    fun overlayReconcilesFormattedPhoneWriteSlotRelocationAndPerSubscriptionRetention() {
        val overlay = SimWriteOverlay(ttlMs = 10_000L)
        val inserted =
            SimRecord(
                rawId = 1,
                name = "Alice",
                number = "(415) 555-0100",
                subscriptionId = 1,
                recordNumber = 1,
            )
        overlay.recordInsert(emptyList(), inserted, T0)

        // Modem strips formatting on readback: overlay must settle with zero duplicate!
        val modemReadback = inserted.copy(number = "4155550100")
        val settled = overlay.reconcile(listOf(modemReadback), T0 + 500L)
        assertEquals(1, settled.effectiveRecords.size)
        assertFalse(settled.hasPendingMutations)

        // Slot-relocated update (old slot 1 cleared, updated row landed in slot 5): settles without ghost duplicate!
        val oldSlot = SimRecord(rawId = 1, name = "Alice", number = "+111", subscriptionId = 1, recordNumber = 1)
        val updated = oldSlot.copy(name = "Alice K", emails = "a@x.com")
        overlay.recordUpdate(listOf(oldSlot), oldSlot, updated, T0 + 1_000L)
        val relocatedRead = updated.copy(rawId = 5, recordNumber = 5)
        val relocatedResult = overlay.reconcile(listOf(relocatedRead), T0 + 1_500L)
        assertEquals(1, relocatedResult.effectiveRecords.size)
        assertEquals(5, relocatedResult.effectiveRecords.single().recordNumber)
        assertFalse(relocatedResult.hasPendingMutations)

        // retainSubscriptions prunes only removed SIM 2 while preserving active SIM 1's pending write.
        val sim1Insert = SimRecord(rawId = 2, name = "S1", number = "+1", subscriptionId = 1, recordNumber = 2)
        val sim2Insert = SimRecord(rawId = 1, name = "S2", number = "+2", subscriptionId = 2, recordNumber = 1)
        overlay.recordInsert(emptyList(), sim1Insert, T0 + 2_000L)
        overlay.recordInsert(listOf(sim1Insert), sim2Insert, T0 + 2_000L)
        overlay.retainSubscriptions(setOf(1))
        val afterRetain = overlay.reconcile(emptyList(), T0 + 2_500L)
        assertEquals(listOf("S1"), afterRetain.effectiveRecords.map { it.name })
        assertTrue(afterRetain.hasPendingMutations)
    }

    @Test
    fun defaultNewContactAccountNeverDefaultsToSimOrProviderSimAccount() {
        val isSim: (String, String) -> Boolean = { name, type ->
            type == "com.vayunmathur.contacts.sim" || (name == "SIM1" && type == "com.android.sim")
        }
        assertEquals(
            "" to "",
            AccountPolicy.defaultNewContactAccount(
                lastSelected = "1" to "com.vayunmathur.contacts.sim",
                isMessengerType = { false },
                isRestricted = { _, _ -> false },
                cloudFallback = null,
                isSimAccount = isSim,
            ),
        )
        assertEquals(
            "vayun@gmail.com" to "com.google",
            AccountPolicy.defaultNewContactAccount(
                lastSelected = "1" to "com.vayunmathur.contacts.sim",
                isMessengerType = { false },
                isRestricted = { n, t -> n.isEmpty() && t.isEmpty() },
                cloudFallback = "vayun@gmail.com" to "com.google",
                isSimAccount = isSim,
            ),
        )
        assertEquals(
            "" to "",
            AccountPolicy.defaultNewContactAccount(
                lastSelected = "SIM1" to "com.android.sim",
                isMessengerType = { false },
                isRestricted = { _, _ -> false },
                cloudFallback = null,
                isSimAccount = isSim,
            ),
        )
    }

    @Test
    fun defaultImportAccountNeverAutoSelectsSimOrProviderSimAccount() {
        val sim = "1" to "com.vayunmathur.contacts.sim"
        val esim = "2" to "com.vayunmathur.contacts.sim"
        val providerSim = "SIM1" to "com.android.sim"
        val onDevice = "" to ""
        val cloud = "vayun@gmail.com" to "com.google"
        val isSim: (String, String) -> Boolean = { n, t ->
            t == "com.vayunmathur.contacts.sim" || (n == "SIM1" && t == "com.android.sim")
        }

        // Fresh device: SIM sorts first, no cloud default -> picks On-Device, never SIM.
        assertEquals(
            onDevice,
            AccountPolicy.defaultImportAccount(
                DefaultImportAccountRequest(
                    accounts = listOf(esim, sim, cloud),
                    lastSelected = sim,
                    isMessengerType = { false },
                    isSimAccount = isSim,
                    isRestricted = { _, _ -> false },
                    cloudFallback = null,
                ),
            ),
        )

        // Android 16 cloud default blocks On-Device but not virtual SIM -> picks cloud, never SIM.
        assertEquals(
            cloud,
            AccountPolicy.defaultImportAccount(
                DefaultImportAccountRequest(
                    accounts = listOf(onDevice, esim, sim, cloud),
                    lastSelected = onDevice,
                    isMessengerType = { false },
                    isSimAccount = isSim,
                    isRestricted = { n, t -> n.isEmpty() && t.isEmpty() },
                    cloudFallback = cloud,
                ),
            ),
        )

        // When only SIM accounts are unrestricted and On-Device is blocked with no cloud fallback -> null.
        assertNull(
            AccountPolicy.defaultImportAccount(
                DefaultImportAccountRequest(
                    accounts = listOf(onDevice, sim, providerSim),
                    lastSelected = sim,
                    isMessengerType = { false },
                    isSimAccount = isSim,
                    isRestricted = { n, t -> n.isEmpty() && t.isEmpty() },
                    cloudFallback = null,
                ),
            ),
        )
    }

    @Test
    fun mirrorDedupSuppressesUnnamedSimContactsWhoseProviderDisplayNameIsPhoneNumber() {
        val profiles =
            listOf(
                SimProfile(subscriptionId = 1, slotIndex = 0, displayName = "SIM 1", carrierName = "Carrier"),
            )
        val providerSims =
            listOf(
                ProviderSimAccount(name = "SIM1", type = "com.android.sim", simSlotIndex = 0, efType = 1),
            )
        val directSim =
            listOf(
                SimRecord(rawId = 1, name = "", number = "+14155550100", subscriptionId = 1, recordNumber = 1),
            )
        val providerContacts =
            listOf(
                ProviderContactSummary(101L, "SIM1", "com.android.sim", "+1 (415) 555-0100", "+1 415-555-0100"),
            )

        val suppressed =
            AccountPolicy.suppressedMirroredProviderSimContactIds(
                providerContacts = providerContacts,
                directSimRecords = directSim,
                providerSimAccounts = providerSims,
                simProfiles = profiles,
            )
        assertEquals(setOf(101L), suppressed)

        val redundant =
            AccountPolicy.redundantProviderSimAccounts(
                providerSimAccounts = providerSims,
                simProfiles = profiles,
                remainingProviderContacts = emptyList(),
            )
        assertEquals(setOf("SIM1" to "com.android.sim"), redundant)
    }
}
