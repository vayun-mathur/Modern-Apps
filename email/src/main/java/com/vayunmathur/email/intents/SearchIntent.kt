package com.vayunmathur.email.intents

import com.vayunmathur.email.data.EmailRepository
import com.vayunmathur.library.intents.email.EmailData
import com.vayunmathur.library.intents.email.EmailSearchQuery
import com.vayunmathur.library.util.AssistantIntent
import kotlinx.serialization.serializer

/** Assistant intent searching stored emails for the given query. */
class SearchIntent : AssistantIntent<EmailSearchQuery, List<EmailData>>(
    serializer<EmailSearchQuery>(),
    serializer<List<EmailData>>(),
) {
    private companion object { const val MAX_RESULTS = 10 }

    override suspend fun performCalculation(input: EmailSearchQuery): List<EmailData> {
        val sanitized = EmailIntentContract.sanitizeSearchQuery(input.query)
        if (sanitized.isEmpty()) return emptyList()
        val dao = EmailRepository.get(this).getDatabase().queryDao()
        return dao.searchMessages(sanitized).take(MAX_RESULTS).map { it.toEmailData() }
    }
}
