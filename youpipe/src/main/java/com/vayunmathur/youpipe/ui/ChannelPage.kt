package com.vayunmathur.youpipe.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.youpipe.R
import com.vayunmathur.youpipe.Route
import com.vayunmathur.youpipe.data.Subscription
import com.vayunmathur.youpipe.platform.YouPipeViewModel
import com.vayunmathur.youpipe.platform.scoreClickbaitForVideosAsync
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/** Contract for item info. */
interface ItemInfo
/** Immutable value describing channel info; carries name, channelID, subscribers, videos, avatar. */
@Serializable
data class ChannelInfo(val name: String, val channelID: String, val subscribers: Long, val videos: Int, val avatar: String): ItemInfo {
    fun toSubscription(): Subscription {
        return Subscription(name = name, channelID = channelID, avatarURL = avatar)
    }
}

/** Immutable value describing video info; carries name, videoID, duration, views, uploadDate, thumbnailURL, author, isPaid. */
@Serializable
data class VideoInfo(val name: String, val videoID: Long, val duration: Long, val views: Long, val uploadDate: Instant, val thumbnailURL: String, val author: String, val isPaid: Boolean = false): ItemInfo

@Composable
fun ChannelPage(
    backStack: NavBackStack<Route>,
    youPipeViewModel: YouPipeViewModel,
    channelID: String,
) {
    val channelState by youPipeViewModel.channelState.collectAsState()
    val videos = channelState.videos
    val channelInfo = channelState.info

    val subscriptions by youPipeViewModel.subscriptions.collectAsState()
    val clickbaitEnabled by youPipeViewModel.clickbaitEnabled.collectAsState()

    LaunchedEffect(channelID) {
        youPipeViewModel.loadChannel(channelID)
    }
    LaunchedEffect(videos, clickbaitEnabled) {
        if (clickbaitEnabled && videos.isNotEmpty()) {
            youPipeViewModel.scoreClickbaitForVideosAsync(videos)
        }
    }

    AppScaffold(topBar = {}) { paddingValues ->
        Column(Modifier.padding(paddingValues)) {
            channelInfo?.let { info ->
                ChannelHeader(info)
                val existingSubscription = subscriptions.firstOrNull { it.channelID == info.channelID }
                val subscribeModifier = if (isExpandedWidth()) {
                    Modifier.widthIn(min = 180.dp, max = 360.dp).padding(horizontal = 16.dp)
                } else {
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp)
                }
                if (existingSubscription == null) {
                    Button({
                        youPipeViewModel.upsertSubscription(
                            Subscription(name = info.name, channelID = info.channelID, avatarURL = info.avatar),
                        )
                    }, subscribeModifier) {
                        Text(stringResource(R.string.action_subscribe))
                    }
                } else {
                    OutlinedButton({
                        youPipeViewModel.deleteSubscription(existingSubscription)
                    }, subscribeModifier) {
                        Text(stringResource(R.string.action_unsubscribe))
                    }
                }
                Spacer(Modifier.height(4.dp))
                HorizontalDivider()
            }
            if (isExpandedWidth()) {
                LazyVerticalGrid(
                    columns = adaptiveGridCells(320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(videos, { it.videoID }) {
                        VideoItem(backStack, youPipeViewModel, it, false, vertical = true)
                    }
                }
            } else {
                LazyColumn {
                    items(videos, { it.videoID }) {
                        VideoItem(backStack, youPipeViewModel, it, false)
                    }
                }
            }
        }
    }
}
