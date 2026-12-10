package com.vayunmathur.email.data

import com.vayunmathur.email.platform.ServerConfig

/**
 * Built-in email provider with pre-filled IMAP/SMTP server settings and an
 * optional link to the provider's app-password help page.
 *
 * `custom` is the escape hatch — host/port/security are entered manually.
 */
data class ProviderPreset(
    val id: String,
    val displayName: String,
    val imap: ServerConfig?,
    val smtp: ServerConfig?,
    val authType: String,
    /** Link to the provider's help page on creating an app password. */
    val appPasswordHelpUrl: String?,
)

const val PROVIDER_GMAIL = "gmail"
const val PROVIDER_OUTLOOK = "outlook"
const val PROVIDER_YAHOO = "yahoo"
const val PROVIDER_ICLOUD = "icloud"
const val PROVIDER_FASTMAIL = "fastmail"
const val PROVIDER_CUSTOM = "custom"
const val PROVIDER_AOL = "aol"

val PROVIDER_PRESETS: List<ProviderPreset> = listOf(
    ProviderPreset(
        id = PROVIDER_GMAIL,
        displayName = "Gmail",
        imap = ServerConfig("imap.gmail.com", 993, useSsl = true),
        smtp = ServerConfig("smtp.gmail.com", 465, useSsl = true),
        authType = "password",
        appPasswordHelpUrl = "https://support.google.com/accounts/answer/185833",
    ),
    ProviderPreset(
        id = PROVIDER_OUTLOOK,
        displayName = "Outlook / Microsoft 365",
        imap = ServerConfig("outlook.office365.com", 993, useSsl = true),
        smtp = ServerConfig("smtp-mail.outlook.com", 587, useSsl = false),
        authType = "oauth2",
        appPasswordHelpUrl = null,
    ),
    ProviderPreset(
        id = PROVIDER_YAHOO,
        displayName = "Yahoo Mail",
        imap = ServerConfig("imap.mail.yahoo.com", 993, useSsl = true),
        smtp = ServerConfig("smtp.mail.yahoo.com", 465, useSsl = true),
        authType = "password",
        appPasswordHelpUrl = "https://help.yahoo.com/kb/SLN15241.html",
    ),
    ProviderPreset(
        id = PROVIDER_AOL,
        displayName = "AOL Mail",
        imap = ServerConfig("imap.aol.com", 993, useSsl = true),
        smtp = ServerConfig("smtp.aol.com", 465, useSsl = true),
        authType = "password",
        appPasswordHelpUrl = "https://help.aol.com/articles/Create-and-manage-app-password",
    ),
    ProviderPreset(
        id = PROVIDER_ICLOUD,
        displayName = "iCloud Mail",
        imap = ServerConfig("imap.mail.me.com", 993, useSsl = true),
        smtp = ServerConfig("smtp.mail.me.com", 587, useSsl = false),
        authType = "password",
        appPasswordHelpUrl = "https://support.apple.com/en-us/102654",
    ),
    ProviderPreset(
        id = PROVIDER_FASTMAIL,
        displayName = "Fastmail",
        imap = ServerConfig("imap.fastmail.com", 993, useSsl = true),
        smtp = ServerConfig("smtp.fastmail.com", 465, useSsl = true),
        authType = "password",
        appPasswordHelpUrl = "https://www.fastmail.help/hc/en-us/articles/1500000278342",
    ),
    ProviderPreset(
        id = PROVIDER_CUSTOM,
        displayName = "Other (IMAP / SMTP)",
        imap = null,
        smtp = null,
        authType = "password",
        appPasswordHelpUrl = null,
    ),
)

fun providerPreset(id: String): ProviderPreset? = PROVIDER_PRESETS.firstOrNull { it.id == id }
