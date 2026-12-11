package com.vayunmathur.madeveloper.ui

import android.content.Context
import androidx.compose.runtime.LaunchedEffect
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.madeveloper.Route
import com.vayunmathur.madeveloper.platform.MaDevViewModel

internal fun EntryProviderScope<Route>.registerDashboardEntries(
    backStack: NavBackStack<Route>,
    viewModel: MaDevViewModel,
    context: Context,
) {
    entry<Route.Loading>(metadata = LoadingPage()) {
        MaDeveloperLoadingScreen()
    }
    entry<Route.Home> {
        HomeScreen(
            state = viewModel.state,
            onRefresh = viewModel::refresh,
            onOpenRepo = { backStack.add(Route.Repo(it)) },
            onOpenTests = { backStack.add(Route.Tests) },
            onOpenCatalog = { backStack.add(Route.Catalog) },
            onOpenPush = { backStack.add(Route.Push) },
            onOpenIssues = { backStack.add(Route.Issues) },
            onOpenPrs = { backStack.add(Route.Prs) },
        )
    }
    entry<Route.Issues> {
        IssuesScreen(
            state = viewModel.state,
            onOpenIssue = { issue -> ExternalIntents.openUrl(context, issue.webUrl) },
            onRefresh = viewModel::refresh,
            onBack = { backStack.pop() },
        )
    }
    entry<Route.Prs> {
        PullRequestsScreen(
            state = viewModel.state,
            onOpenPr = { pr ->
                if (viewModel.repoByName(pr.hostRepo) != null) {
                    backStack.add(Route.Repo(pr.hostRepo))
                } else {
                    ExternalIntents.openUrl(context, pr.webUrl)
                }
            },
            onRefresh = viewModel::refresh,
            onBack = { backStack.pop() },
        )
    }
}

internal fun EntryProviderScope<Route>.registerSecondaryEntries(
    backStack: NavBackStack<Route>,
    viewModel: MaDevViewModel,
) {
    entry<Route.Tests> {
        TestsScreen(
            state = viewModel.state,
            onRefresh = viewModel::refresh,
            onBack = { backStack.pop() },
        )
    }
    entry<Route.Catalog> {
        LaunchedEffect(Unit) { viewModel.loadCatalog() }
        CatalogScreen(
            state = viewModel.state,
            onRefresh = { viewModel.loadCatalog(force = true) },
            onBack = { backStack.pop() },
        )
    }
    entry<Route.Push> {
        PushScreen(
            state = viewModel.state,
            onInstall = viewModel::installPending,
            onBack = { backStack.pop() },
        )
    }
}

internal fun EntryProviderScope<Route>.registerRepoEntries(
    backStack: NavBackStack<Route>,
    viewModel: MaDevViewModel,
) {
    entry<Route.Repo> { route ->
        RepoScreen(
            repoName = route.name,
            viewModel = viewModel,
            onOpenFile = { branch, path -> backStack.add(Route.File(route.name, path, branch)) },
            onOpenCommits = { branch -> backStack.add(Route.Commits(route.name, branch)) },
            onOpenCommit = { branch, sha -> backStack.add(Route.Commit(route.name, branch, sha)) },
            onBack = { backStack.pop() },
        )
    }
    entry<Route.Commits> { route ->
        CommitsScreen(
            repoName = route.repo,
            branch = route.branch,
            viewModel = viewModel,
            onOpenCommit = { sha -> backStack.add(Route.Commit(route.repo, route.branch, sha)) },
            onBack = { backStack.pop() },
        )
    }
    entry<Route.Commit> { route ->
        CommitScreen(
            repoName = route.repo,
            sha = route.sha,
            viewModel = viewModel,
            branch = route.branch,
            onBack = { backStack.pop() },
        )
    }
    entry<Route.File> { route ->
        FileScreen(
            repoName = route.repo,
            path = route.path,
            branch = route.branch,
            viewModel = viewModel,
            onBack = { backStack.pop() },
        )
    }
}
