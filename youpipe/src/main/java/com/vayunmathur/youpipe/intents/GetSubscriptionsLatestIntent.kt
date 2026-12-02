package com.vayunmathur.youpipe.intents

import com.vayunmathur.library.intents.youpipe.SubsLatestQuery
import com.vayunmathur.library.intents.youpipe.VideoHitData
import com.vayunmathur.library.util.AssistantIntent
import com.vayunmathur.youpipe.data.SubscriptionRepository
import kotlinx.coroutines.flow.first
import kotlinx.serialization.builtins.ListSerializer

/**
 * Assistant intent returning the latest videos from the local YouPipe
 * subscription feed (newest first, provider-capped at
 * [YouPipeAssistantShaping.MAX_LIMIT], titles truncated provider-side).
 * Metadata only — no transcripts or descriptions. Local Room read only:
 * no refresh is triggered.
 */
class GetSubscriptionsLatestIntent :
    AssistantIntent<SubsLatestQuery, List<VideoHitData>>(
        SubsLatestQuery.serializer(),
        ListSerializer(VideoHitData.serializer()),
    ) {
    override suspend fun performCalculation(input: SubsLatestQuery): List<VideoHitData> {
        val repo = SubscriptionRepository.get(this)
        return YouPipeAssistantShaping.shapeLatestVideos(
            videos = repo.subscriptionStore.getAllSubscriptionVideos(),
            categories = repo.subscriptionCategories.first(),
            query = input.query,
            category = input.category,
            limit = input.limit,
        )
    }
}
