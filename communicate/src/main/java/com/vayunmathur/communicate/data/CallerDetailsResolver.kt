package com.vayunmathur.communicate.data

import android.content.Context
import android.telephony.TelephonyManager
import com.vayunmathur.communicate.R
import com.vayunmathur.communicate.domain.CallerLocationLookup
import com.vayunmathur.communicate.domain.CallerNumberType
import java.util.Locale

/**
 * Best offline default ISO 3166-1 alpha-2 country code for parsing national numbers
 * without a `+` country code: current cellular network country -> SIM country ->
 * device locale country -> `"US"`.
 */
fun deviceCountryIso(context: Context): String {
    val tm = runCatching { context.getSystemService(TelephonyManager::class.java) }.getOrNull()
    val network = tm?.networkCountryIso?.trim()?.takeIf { it.length == 2 }
    val sim = tm?.simCountryIso?.trim()?.takeIf { it.length == 2 }
    val configLocale = runCatching {
        context.resources.configuration.locales[0]?.country
    }.getOrNull()?.trim()?.takeIf { it.length == 2 }
    val defaultLocale = Locale.getDefault().country.trim().takeIf { it.length == 2 }
    return (network ?: sim ?: configLocale ?: defaultLocale ?: "US").uppercase(Locale.ROOT)
}

/** Localized display label for a [CallerNumberType] from `strings.xml`. */
fun callerNumberTypeLabel(context: Context, type: CallerNumberType): String = when (type) {
    CallerNumberType.TollFree -> context.getString(R.string.caller_type_toll_free)
    CallerNumberType.PremiumRate -> context.getString(R.string.caller_type_premium_rate)
    CallerNumberType.Voip -> context.getString(R.string.caller_type_voip)
    CallerNumberType.Mobile -> context.getString(R.string.caller_type_mobile)
    CallerNumberType.Landline -> context.getString(R.string.caller_type_landline)
    CallerNumberType.ShortCode -> context.getString(R.string.caller_type_short_code)
}

/**
 * Resolve and format offline caller details (city/state/region, country, and spam-triage
 * number type) for an unsaved [phoneNumber]. Returns `null` when [phoneNumber] cannot be
 * resolved to any location or number type.
 */
fun formatUnsavedCallerDetails(
    context: Context,
    phoneNumber: String?,
    defaultCountryIso: String = deviceCountryIso(context),
): String? {
    val details = CallerLocationLookup.lookup(phoneNumber, defaultCountryIso) ?: return null
    return details.formatSummary { type -> callerNumberTypeLabel(context, type) }
}
