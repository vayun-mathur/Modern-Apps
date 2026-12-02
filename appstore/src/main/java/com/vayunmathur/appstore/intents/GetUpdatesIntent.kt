package com.vayunmathur.appstore.intents

import com.vayunmathur.library.intents.appstore.AppUpdatesData
import com.vayunmathur.library.util.AssistantIntent
import kotlinx.serialization.builtins.serializer

/** Assistant tool `appstore_get_updates`: update count + names. Read-only; applies nothing. */
class GetUpdatesIntent : AssistantIntent<Unit, AppUpdatesData>(
    Unit.serializer(),
    AppUpdatesData.serializer(),
) {
    override suspend fun performCalculation(input: Unit): AppUpdatesData =
        getAppUpdates(appStoreAssistantBackend(this))
}
