package com.vayunmathur.contacts.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.data.LOCAL_ACCOUNT_TYPE
import com.vayunmathur.contacts.data.SIM_ACCOUNT_TYPE
import com.vayunmathur.contacts.data.isLocalAccountType
import com.vayunmathur.contacts.data.isMessengerAccountType
import com.vayunmathur.contacts.data.isSimAccountType
import com.vayunmathur.contacts.domain.AccountDisplayConfig
import com.vayunmathur.contacts.domain.AccountPolicy
import com.vayunmathur.contacts.platform.ContactAccount
import com.vayunmathur.library.ui.IconContacts
import com.vayunmathur.library.ui.IconProvider
import com.vayunmathur.library.ui.IconSim

/** Displays the contact's storage account / address book at the bottom of contact details (#1061). */
@Composable
fun ContactDetailsAccountSection(
    contact: Contact,
    accountLabels: Map<String, String> = emptyMap(),
    authenticatorLabels: Map<String, String> = emptyMap(),
    linkedAccounts: List<ContactAccount> = emptyList(),
) {
    val context = LocalContext.current
    val onDeviceLabel = stringResource(R.string.on_device)
    val simFallbackLabel = stringResource(R.string.sim_slot_label, 1)
    val config =
        AccountDisplayConfig(
            accountLabels = accountLabels,
            authenticatorLabels = authenticatorLabels,
            onDeviceLabel = onDeviceLabel,
            simFallbackLabel = simFallbackLabel,
            localAccountType = LOCAL_ACCOUNT_TYPE,
            simAccountType = SIM_ACCOUNT_TYPE,
            formatWithType = { name, typeLabel ->
                context.getString(R.string.account_display_format, name, typeLabel)
            },
        )
    val allAccounts =
        buildList {
            add(contact.accountName to contact.accountType)
            linkedAccounts.forEach { add(it.name to it.type) }
        }
    val accountSummary =
        AccountPolicy.formatAccountsSummary(
            accounts = allAccounts,
            config = config,
            isMessengerType = ::isMessengerAccountType,
        )
    DetailItem(
        icon = {
            when {
                isSimAccountType(contact.accountType) -> IconSim()
                isLocalAccountType(contact.accountType) -> IconContacts()
                else -> IconProvider()
            }
        },
        data = accountSummary,
        label = stringResource(R.string.account),
    )
}
