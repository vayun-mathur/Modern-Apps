package com.vayunmathur.appstore.intents

import com.vayunmathur.library.intents.appstore.AppHitData
import com.vayunmathur.library.intents.appstore.AppStoreSearchQuery
import com.vayunmathur.library.util.AssistantIntent
import kotlinx.serialization.builtins.ListSerializer

/** Assistant tool `appstore_search_apps`: catalogue search. Read-only; installs nothing. */
class SearchAppsIntent : AssistantIntent<AppStoreSearchQuery, List<AppHitData>>(
    AppStoreSearchQuery.serializer(),
    ListSerializer(AppHitData.serializer()),
) {
    override suspend fun performCalculation(input: AppStoreSearchQuery): List<AppHitData> =
        searchApps(input, appStoreAssistantBackend(this))
}
