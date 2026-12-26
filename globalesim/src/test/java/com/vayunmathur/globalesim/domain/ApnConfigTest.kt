package com.vayunmathur.globalesim.domain

import kotlin.test.Test
import kotlin.test.assertEquals

/** Unit tests for the exact manual APN configuration values in [ApnConfig]. */
class ApnConfigTest {
    @Test
    fun fieldsContainAllSixExactApnValuesInOrder() {
        assertEquals(
            listOf(
                ApnField(ApnFieldKey.NAME, "Globaldata", copyable = true),
                ApnField(ApnFieldKey.APN, "globaldata", copyable = true),
                ApnField(ApnFieldKey.APN_TYPE, "default, supl, ia, xcap", copyable = true),
                ApnField(ApnFieldKey.APN_PROTOCOL, "IPv4/IPv6", copyable = false),
                ApnField(ApnFieldKey.APN_ROAMING_PROTOCOL, "IPv4/IPv6", copyable = false),
                ApnField(ApnFieldKey.NETWORK_TYPE, "unspecified", copyable = false),
            ),
            ApnConfig.fields,
        )
    }

    @Test
    fun typedFieldsAreCopyableAndSelectorFieldsAreNot() {
        val copyableKeys = ApnConfig.fields.filter { it.copyable }.map { it.key }
        assertEquals(
            listOf(ApnFieldKey.NAME, ApnFieldKey.APN, ApnFieldKey.APN_TYPE),
            copyableKeys,
        )
    }
}
