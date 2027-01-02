package com.vayunmathur.securemail.domain.mail

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AddressValidatorTest {
    @Test
    fun claimableLocalParts() {
        assertEquals("alice@maemail.org", AddressValidator.canonicalAddress("alice"))
        assertEquals("a.b-c_d1@maemail.org", AddressValidator.canonicalAddress("A.B-C_D1"))
        assertNull(AddressValidator.canonicalAddress("ab"))
        assertNull(AddressValidator.canonicalAddress("-bad"))
        assertNull(AddressValidator.canonicalAddress("bad!"))
    }

    @Test
    fun ownDomainDetection() {
        assertTrue(AddressValidator.isOwnDomain("alice@maemail.org"))
        assertTrue(AddressValidator.isOwnDomain("Alice@MAEMAIL.ORG"))
        assertFalse(AddressValidator.isOwnDomain("alice@proton.me"))
        assertFalse(AddressValidator.isOwnDomain("not-an-address"))
    }

    @Test
    fun recipientParsing() {
        assertEquals(
            listOf("a@maemail.org", "b@proton.me"),
            AddressValidator.parseRecipients("a@maemail.org, b@proton.me\n"),
        )
        assertEquals(emptyList(), AddressValidator.parseRecipients("  ,  "))
    }

    @Test
    fun validity() {
        assertTrue(AddressValidator.isValidAddress("alice@maemail.org"))
        assertFalse(AddressValidator.isValidAddress("alice"))
        assertFalse(AddressValidator.isValidAddress("alice@"))
    }

    @Test
    fun extractAddressHandlesDisplayNamesAndBareAddresses() {
        assertEquals("alice@proton.me", AddressValidator.extractAddress("Alice Smith <Alice@Proton.me>"))
        assertEquals("bob@example.org", AddressValidator.extractAddress("<BOB@example.org>"))
        assertEquals("carol@maemail.org", AddressValidator.extractAddress("  Carol@MAEMAIL.ORG "))
    }

    @Test
    fun parseMailtoDecodesRecipientsAndQueryParams() {
        val parsed =
            AddressValidator.parseMailto(
                "mailto:ada@example.org?subject=Hello%20World&body=Hi%20Ada%2B1&cc=bob@example.org&bcc=carol@example.org",
            )
        assertEquals("ada@example.org", parsed.to)
        assertEquals("bob@example.org", parsed.cc)
        assertEquals("carol@example.org", parsed.bcc)
        assertEquals("Hello World", parsed.subject)
        assertEquals("Hi Ada+1", parsed.body)
    }
}

class KeyLookupPolicyTest {
    private fun trust(
        address: String,
        hasKey: Boolean,
        changed: Boolean = false,
    ) = KeyLookupPolicy.RecipientTrust(
        address = address,
        hasKey = hasKey,
        source = if (hasKey) KeyLookupPolicy.KeySource.OwnDirectory else KeyLookupPolicy.KeySource.None,
        keyChanged = changed,
    )

    @Test
    fun allKeyedSendsEncrypted() {
        val decision =
            KeyLookupPolicy.decide(
                listOf(trust("a@maemail.org", true), trust("b@proton.me", true)),
            )
        assertEquals(KeyLookupPolicy.SendDecision.Encrypted, decision)
    }

    @Test
    fun missingKeysFallBackUnencrypted() {
        val decision =
            KeyLookupPolicy.decide(
                listOf(trust("a@maemail.org", true), trust("b@gmail.com", false)),
            )
        assertTrue(decision is KeyLookupPolicy.SendDecision.UnencryptedFallback)
        assertEquals(listOf("b@gmail.com"), decision.missing)
    }

    @Test
    fun changedKeysBlockSend() {
        val decision =
            KeyLookupPolicy.decide(
                listOf(trust("a@maemail.org", true, changed = true)),
            )
        assertTrue(decision is KeyLookupPolicy.SendDecision.NeedsKeyChangeAck)
    }

    @Test
    fun wkdNormalization() {
        assertEquals(
            "Alice@proton.me",
            KeyLookupPolicy.normalizeWkdEmail("Alice@proton.me"),
        )
        assertEquals(
            "Joe.Doe@example.org",
            KeyLookupPolicy.normalizeWkdEmail("  Joe.Doe@Example.ORG  "),
        )
        assertEquals(
            "a+b@proton.me",
            KeyLookupPolicy.normalizeWkdEmail("a+b@proton.me"),
        )
        assertNull(KeyLookupPolicy.normalizeWkdEmail("not-an-address"))
        assertNull(KeyLookupPolicy.normalizeWkdEmail("alice@localhost"))
        assertNull(KeyLookupPolicy.normalizeWkdEmail("a b@example.org"))
        assertEquals(
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
            KeyLookupPolicy.normalizeWkdFingerprint("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"),
        )
        assertNull(KeyLookupPolicy.normalizeWkdFingerprint("1234"))
        assertNull(KeyLookupPolicy.normalizeWkdFingerprint("GGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGGG"))
    }
}
