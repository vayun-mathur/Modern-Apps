package com.vayunmathur.contacts.domain

import com.vayunmathur.contacts.data.LOCAL_ACCOUNT_TYPE
import com.vayunmathur.contacts.data.SIM_ACCOUNT_TYPE
import com.vayunmathur.contacts.data.isMessengerAccountType
import kotlin.test.Test
import kotlin.test.assertEquals

/** Pure unit tests for storage account display formatting (#1061). */
class AccountDisplayLabelTest {
    private fun config(
        accountLabels: Map<String, String> = emptyMap(),
        authenticatorLabels: Map<String, String> = emptyMap(),
    ): AccountDisplayConfig =
        AccountDisplayConfig(
            accountLabels = accountLabels,
            authenticatorLabels = authenticatorLabels,
            onDeviceLabel = "On-Device",
            simFallbackLabel = "SIM 1",
            localAccountType = LOCAL_ACCOUNT_TYPE,
            simAccountType = SIM_ACCOUNT_TYPE,
            formatWithType = { name, type -> "$name ($type)" },
        )

    @Test
    fun emptyOrNullAccountFormatsAsOnDevice() {
        val cfg = config()
        assertEquals("On-Device", AccountPolicy.formatAccountLabel(null, null, cfg))
        assertEquals("On-Device", AccountPolicy.formatAccountLabel("", "", cfg))
        assertEquals("On-Device", AccountPolicy.formatAccountLabel("   ", "  ", cfg))
    }

    @Test
    fun customLocalAccountFormatsWithOnDeviceType() {
        val cfg = config()
        assertEquals("Work (On-Device)", AccountPolicy.formatAccountLabel("Work", LOCAL_ACCOUNT_TYPE, cfg))
        assertEquals("On-Device", AccountPolicy.formatAccountLabel("", LOCAL_ACCOUNT_TYPE, cfg))
        assertEquals("On-Device", AccountPolicy.formatAccountLabel("On-Device", LOCAL_ACCOUNT_TYPE, cfg))
    }

    @Test
    fun simAccountUsesMappedLabelAndFallsBackCleanly() {
        val mapped =
            config(
                accountLabels =
                    mapOf(
                        "$SIM_ACCOUNT_TYPE|1" to "SIM 1 — T-Mobile",
                        "$SIM_ACCOUNT_TYPE|2" to "eSIM",
                    ),
            )
        assertEquals("SIM 1 — T-Mobile", AccountPolicy.formatAccountLabel("1", SIM_ACCOUNT_TYPE, mapped))
        assertEquals("eSIM", AccountPolicy.formatAccountLabel("2", SIM_ACCOUNT_TYPE, mapped))

        val unmapped = config()
        assertEquals("SIM 1", AccountPolicy.formatAccountLabel("1", SIM_ACCOUNT_TYPE, unmapped))
        assertEquals("SIM 1", AccountPolicy.formatAccountLabel("", SIM_ACCOUNT_TYPE, unmapped))
        assertEquals("SIM 2", AccountPolicy.formatAccountLabel("SIM 2", SIM_ACCOUNT_TYPE, unmapped))
    }

    @Test
    fun syncedAccountsUseFriendlyOrAuthenticatorLabels() {
        val cfg =
            config(
                authenticatorLabels = mapOf("org.example.custom" to "My Sync"),
            )
        assertEquals(
            "aisha@gmail.com (Google)",
            AccountPolicy.formatAccountLabel("aisha@gmail.com", "com.google", cfg),
        )
        assertEquals(
            "user@example.com (DAVx5)",
            AccountPolicy.formatAccountLabel("user@example.com", "at.bitfire.davdroid.address_book", cfg),
        )
        assertEquals(
            "personal (Nextcloud)",
            AccountPolicy.formatAccountLabel("personal", "com.nextcloud.client", cfg),
        )
        assertEquals(
            "alice (My Sync)",
            AccountPolicy.formatAccountLabel("alice", "org.example.custom", cfg),
        )
        assertEquals(
            "bob (com.unknown.sync)",
            AccountPolicy.formatAccountLabel("bob", "com.unknown.sync", cfg),
        )
        assertEquals("DAVx5", AccountPolicy.formatAccountLabel("", "at.bitfire.davdroid", cfg))
        assertEquals(
            "Personal (DAVx5)",
            AccountPolicy.formatAccountLabel("Personal (DAVx5)", "at.bitfire.davdroid", cfg),
        )
    }

    @Test
    fun accountsSummaryDeduplicatesFiltersMessengersAndHandlesEmpty() {
        val cfg = config()
        assertEquals(
            "On-Device",
            AccountPolicy.formatAccountsSummary(emptyList(), cfg, ::isMessengerAccountType),
        )
        assertEquals(
            "aisha@gmail.com (Google), user@example.com (DAVx5)",
            AccountPolicy.formatAccountsSummary(
                accounts =
                    listOf(
                        "aisha@gmail.com" to "com.google",
                        "aisha@gmail.com" to "com.google",
                        "WhatsApp" to "com.whatsapp",
                        "Signal" to "org.thoughtcrime.securesms",
                        "user@example.com" to "at.bitfire.davdroid.address_book",
                    ),
                config = cfg,
                isMessengerType = ::isMessengerAccountType,
            ),
        )
    }
}
