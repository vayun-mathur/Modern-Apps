package com.vayunmathur.youpipe.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.IconHistory
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.IconSubscriptions
import com.vayunmathur.library.ui.RouteTab
import com.vayunmathur.library.util.BackdropPage
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MorphPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.SiblingPage
import com.vayunmathur.youpipe.R
import com.vayunmathur.youpipe.Route
import com.vayunmathur.youpipe.platform.YouPipeViewModel
import com.vayunmathur.youpipe.ui.dialogs.AddToPlaylist
import com.vayunmathur.youpipe.ui.dialogs.AddToWatchLater
import com.vayunmathur.youpipe.ui.dialogs.ClearHistoryDialog
import com.vayunmathur.youpipe.ui.dialogs.CreatePlaylist
import com.vayunmathur.youpipe.ui.dialogs.CreateSubscriptionCategory
import com.vayunmathur.youpipe.ui.dialogs.DownloadOptionsDialog

@Composable
internal fun navigationTabs(): List<RouteTab<Route>> = listOf(
    RouteTab(Route.Home, stringResource(R.string.home), { IconHome() }),
    RouteTab(Route.Subscriptions, stringResource(R.string.title_subscriptions), { IconSubscriptions() }),
    RouteTab(Route.History, stringResource(R.string.title_history), { IconHistory() }),
    RouteTab(Route.Saved, stringResource(R.string.saved), { IconSave() }),
    RouteTab(Route.Settings, stringResource(R.string.settings), { IconSettings() }),
)

internal fun EntryProviderScope<Route>.siblingEntries(
    backStack: NavBackStack<Route>,
    ypvm: YouPipeViewModel,
) {
    entry<Route.Loading>(metadata = LoadingPage()) { YouPipeLoadingScreen() }
    entry<Route.Home>(metadata = SiblingPage()) { SearchPage(backStack, ypvm) }
    entry<Route.Subscriptions>(metadata = SiblingPage()) { SubscriptionsPage(backStack, ypvm) }
    entry<Route.History>(metadata = SiblingPage()) { HistoryPage(backStack, ypvm) }
    entry<Route.Saved>(metadata = SiblingPage()) { SavedPage(backStack, ypvm) }
    entry<Route.Settings>(metadata = SiblingPage()) { SettingsPage(backStack, ypvm) }
}

internal fun EntryProviderScope<Route>.detailEntries(
    backStack: NavBackStack<Route>,
    ypvm: YouPipeViewModel,
) {
    // BackdropPage keeps the underlying browse screen composed live behind VideoPage so dragging
    // the video downward reveals Home / Subscriptions / ChannelPage / PlaylistDetail continuously,
    // while stacked VideoPage(A) -> VideoPage(B) mounts only the active VideoPage over the base.
    entry<Route.VideoPage>(metadata = BackdropPage()) {
        VideoPage(backStack, ypvm, it.videoID)
    }
    // Morph: a subscription row carries its avatar and name up into the header here. The other
    // ways in - a search result, a video's author line - are unkeyed and simply crossfade.
    entry<Route.ChannelPage>(metadata = MorphPage()) {
        ChannelPage(backStack, ypvm, it.channelID)
    }
    entry<Route.SubscriptionVideosPage> {
        SubscriptionVideosPage(backStack, ypvm, it.category)
    }
    entry<Route.CreateSubscriptionCategory>(metadata = DialogPage()) {
        CreateSubscriptionCategory(backStack, ypvm, it.id)
    }
    entry<Route.Downloads> {
        DownloadedVideosPage(backStack, ypvm)
    }
    entry<Route.PlaylistDetail>(metadata = MorphPage()) {
        PlaylistDetailPage(backStack, ypvm, it.playlistId)
    }
    entry<Route.CreatePlaylist>(metadata = DialogPage()) {
        CreatePlaylist(backStack, ypvm)
    }
    entry<Route.AddToPlaylist>(metadata = DialogPage()) {
        AddToPlaylist(backStack, ypvm, it.videoID, it.includeWatchLater)
    }
    entry<Route.AddToWatchLater>(metadata = DialogPage()) {
        AddToWatchLater(backStack, ypvm, it.videoID)
    }
}

internal fun EntryProviderScope<Route>.dialogEntries(
    backStack: NavBackStack<Route>,
    ypvm: YouPipeViewModel,
) {
    entry<Route.ClearHistoryDialog>(metadata = DialogPage()) {
        ClearHistoryDialog(backStack, ypvm)
    }
    entry<Route.DownloadOptionsDialog>(metadata = DialogPage()) {
        DownloadOptionsDialog(backStack, ypvm, it.videoID)
    }
}

internal fun EntryProviderScope<Route>.settingsEntries(
    backStack: NavBackStack<Route>,
    ypvm: YouPipeViewModel,
) {
    entry<Route.SettingsGeneral> {
        GeneralSettingsPage(backStack, ypvm)
    }
    entry<Route.SettingsSponsorBlock> {
        SponsorBlockSettingsPage(backStack, ypvm)
    }
    entry<Route.SettingsRecommendations> {
        RecommendationsSettingsPage(backStack, ypvm)
    }
    entry<Route.SettingsData> {
        DataSettingsPage(backStack, ypvm)
    }
    entry<Route.ManageInterests> {
        ManageInterestsPage(backStack, ypvm)
    }
}

internal fun Route.isDialogRoute(): Boolean =
    this is Route.CreateSubscriptionCategory ||
        this is Route.CreatePlaylist ||
        this is Route.AddToPlaylist ||
        this is Route.AddToWatchLater ||
        this is Route.ClearHistoryDialog ||
        this is Route.DownloadOptionsDialog

/** Topmost non-dialog destination on [backStack] (the active full-screen or backdrop page). */
internal fun activePageRoute(backStack: NavBackStack<Route>): Route =
    backStack.backStack.lastOrNull { !it.isDialogRoute() } ?: backStack.last()

/**
 * Topmost non-backdrop, non-dialog destination on [backStack] — the underlying browse screen
 * that remains composed behind [Route.VideoPage] and dialogs, governing tab chrome visibility.
 */
internal fun underlyingBrowseRoute(backStack: NavBackStack<Route>): Route =
    backStack.backStack.lastOrNull { !it.isDialogRoute() && it !is Route.VideoPage } ?: backStack.last()
