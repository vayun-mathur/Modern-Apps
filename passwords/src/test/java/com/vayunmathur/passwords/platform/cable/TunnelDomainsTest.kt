package com.vayunmathur.passwords.platform.cable

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Tests for assigned and algorithmically derived [TunnelDomains]. */
class TunnelDomainsTest {
    @Test fun assignedDomains() {
        assertEquals("cable.ua5v.com", TunnelDomains.decode(0))
        assertEquals("cable.auth.com", TunnelDomains.decode(1))
    }

    @Test fun defaultDomainIsSelfHosted322() {
        assertEquals(322, TunnelDomains.DEFAULT_ID)
        assertEquals("cable.brlyjgemzzwqb.org", TunnelDomains.decode(322))
        assertEquals("cable.brlyjgemzzwqb.org", TunnelDomains.decode(TunnelDomains.DEFAULT_ID))
    }

    @Test fun chromiumDerivedDomainVector() {
        assertEquals("cable.qz2ekwmnd332c.info", TunnelDomains.decode(256))
    }

    @Test fun unknownAssignedIdThrows() {
        assertFailsWith<IllegalArgumentException> {
            TunnelDomains.decode(2)
        }
    }

    @Test fun hexRoundTrip() {
        val bytes = byteArrayOf(0x00, 0x1f, 0x7a.toByte(), 0xff.toByte())
        assertEquals("001f7aff", CableTunnel.hex(bytes))
    }

    @Test fun algorithmicDomainIsDeterministic() {
        val a = TunnelDomains.decode(300)
        val b = TunnelDomains.decode(300)
        assertEquals(a, b)
        assertTrue(a.startsWith("cable."))
    }
}
