package com.vayunmathur.screentime.intents

import com.vayunmathur.library.intents.screentime.ScreentimeUsageData
import com.vayunmathur.library.intents.screentime.ScreentimeUsageQuery
import com.vayunmathur.library.util.AssistantIntent
import com.vayunmathur.screentime.domain.buildUsageSummary
import com.vayunmathur.screentime.domain.usageAccessDeniedSummary
import com.vayunmathur.screentime.platform.UsageAccess
import com.vayunmathur.screentime.platform.UsageHistory
import com.vayunmathur.screentime.platform.UsagePeriod
import java.time.LocalDate
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer

/**
 * Validated contract for OpenAssistant's `screentime_get_usage` tool.
 *
 * Returns aggregates only: today's total foreground time plus the top apps
 * (at most [ScreentimeUsageQuery.MAX_TOP_APPS], clamped here provider-side)
 * with their durations. The underlying [UsageHistory] per-event stream is
 * reduced to per-package totals inside this app and never crosses the wire.
 * Without usage access this returns a typed empty result
 * (`USAGE_ACCESS_NOT_GRANTED`), matching the dashboard's empty state —
 * never an error and never partial raw data.
 */
@OptIn(InternalSerializationApi::class)
class GetUsageIntent : AssistantIntent<ScreentimeUsageQuery, ScreentimeUsageData>(
    serializer<ScreentimeUsageQuery>(),
    serializer<ScreentimeUsageData>(),
) {
    override suspend fun performCalculation(input: ScreentimeUsageQuery): ScreentimeUsageData {
        if (!UsageAccess.isGranted(this)) return usageAccessDeniedSummary()
        val today = UsageHistory(this).aggregate(UsagePeriod.Day, LocalDate.now())
        return buildUsageSummary(
            perAppMillis = today.perApp,
            labelFor = ::appLabel,
            requestedLimit = input.limit,
            excludedPackage = packageName,
        )
    }

    /** Display label for [packageName], falling back to the package name itself. */
    private fun appLabel(packageName: String): String = runCatching {
        val info = packageManager.getApplicationInfo(packageName, 0)
        packageManager.getApplicationLabel(info).toString()
    }.getOrElse { packageName }
}
