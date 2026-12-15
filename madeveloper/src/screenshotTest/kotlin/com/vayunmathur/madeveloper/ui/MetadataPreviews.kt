package com.vayunmathur.madeveloper.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.madeveloper.domain.CatalogApp
import com.vayunmathur.madeveloper.domain.GitBranch
import com.vayunmathur.madeveloper.domain.GitCommit
import com.vayunmathur.madeveloper.domain.GitFile
import com.vayunmathur.madeveloper.domain.GitIssue
import com.vayunmathur.madeveloper.domain.GitPr
import com.vayunmathur.madeveloper.domain.GitRepo
import com.vayunmathur.madeveloper.domain.RepoBrowserState
import com.vayunmathur.madeveloper.domain.TestRun
import com.vayunmathur.madeveloper.domain.TestsStatus
import com.vayunmathur.madeveloper.domain.TreeEntry
import com.vayunmathur.madeveloper.platform.MaDevUiState

/** Store-listing previews for MA Developer. */
private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"

/** Fixed instant for relative-time labels, so captures are byte-identical. */
private const val NOW = 1_700_000_000_000L

private val SampleCommit = GitCommit(
    sha = "abc12345def67890abc12345def67890abc12345",
    author = "Vayun Mathur",
    time = "2023-11-14T22:13:20Z",
    subject = "Demo commit",
    body = "A sample commit body for the listing capture.",
)

private val SampleRepo = GitRepo("Modern-Apps", "main", "abc12345", "Demo commit", "2023-11-14T22:13:20Z")

private val SampleBrowser = RepoBrowserState(
    repoName = "Modern-Apps",
    branch = "main",
    branches = listOf(GitBranch("main", "abc12345")),
    path = "",
    commits = listOf(SampleCommit),
    commitsExhausted = false,
)

private val SampleState = MaDevUiState(
    repos = listOf(SampleRepo),
    pairingCode = "ABC234",
    issues = listOf(
        GitIssue("vayun-mathur/Modern-Apps", 42, "Sample issue title", "sample-author", 3, listOf("bug"), "2023-11-14T22:13:20Z"),
    ),
    prs = listOf(GitPr("vayun-mathur/Modern-Apps", 7, "Sample pull request", "sample-author")),
    tests = TestsStatus(
        latest = TestRun("run-2", "abc12345", "Demo commit", "passed", 0, 128, 240),
        running = null,
        history = listOf(TestRun("run-1", "12345abc", "Earlier commit", "passed", 0, 126, 231)),
        coveragePct = 71.5,
    ),
    catalog = listOf(
        CatalogApp("com.example.demo", "Demo App", "Sample catalog entry", "1.2.3", 123, 4_200_000, "demo.apk"),
    ),
)

/** Renders the listing screenshots from static state: one capture per `Route`. */
class MetadataPreviews {
    @PreviewTest
    @Preview(name = "1-home", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview01Home() {
        DynamicTheme(darkTheme = true) {
            HomeScreen(
                state = SampleState,
                onRefresh = {}, onOpenRepo = {}, onOpenTests = {}, onOpenCatalog = {}, onOpenPush = {},
                onOpenIssues = {}, onOpenPrs = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-repo", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview02Repo() {
        DynamicTheme(darkTheme = true) {
            RepoScreenContent(
                repoName = "Modern-Apps",
                state = SampleState,
                browser = SampleBrowser,
                repo = SampleRepo,
                entries = listOf(
                    TreeEntry("notes", "notes", isDir = true, size = null),
                    TreeEntry("README.md", "README.md", isDir = false, size = 2048),
                ),
                treeError = null,
                treeLoading = false,
                onBack = {},
                onSelectBranch = {},
                onNavigateTree = {},
                onOpenFile = { _, _ -> },
                onOpenCommits = {},
                onOpenCommit = { _, _ -> },
                onRetryRepo = {},
                onRetryTree = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-commits", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview03Commits() {
        DynamicTheme(darkTheme = true) {
            CommitsScreenContent(
                repoName = "Modern-Apps",
                branch = "main",
                browser = SampleBrowser,
                repoError = null,
                onBack = {},
                onRefresh = {},
                onOpenCommit = {},
                onLoadMore = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "4-commit", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview04Commit() {
        DynamicTheme(darkTheme = true) {
            CommitScreenContent(
                repoName = "Modern-Apps",
                sha = SampleCommit.sha,
                commit = SampleCommit,
                nowMillis = NOW,
                onBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "5-file", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview05File() {
        DynamicTheme(darkTheme = true) {
            FileScreenContent(
                repoName = "Modern-Apps",
                path = "notes/README.md",
                branch = "main",
                file = GitFile(
                    path = "notes/README.md",
                    size = 42,
                    content = "# Demo\n\nSample file content for the capture.\n",
                    sha = "abc12345",
                ),
                error = null,
                onBack = {},
                onRetry = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "6-issues", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview06Issues() {
        DynamicTheme(darkTheme = true) {
            IssuesScreen(state = SampleState, onOpenIssue = {}, onBack = {})
        }
    }

    @PreviewTest
    @Preview(name = "7-prs", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview07Prs() {
        DynamicTheme(darkTheme = true) {
            PullRequestsScreen(state = SampleState, onOpenPr = {}, onBack = {})
        }
    }

    @PreviewTest
    @Preview(name = "8-tests", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview08Tests() {
        DynamicTheme(darkTheme = true) {
            TestsScreen(state = SampleState, onBack = {})
        }
    }

    @PreviewTest
    @Preview(name = "9-catalog", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview09Catalog() {
        DynamicTheme(darkTheme = true) {
            CatalogScreen(state = SampleState, onBack = {})
        }
    }

    @PreviewTest
    @Preview(name = "10-push", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview10Push() {
        DynamicTheme(darkTheme = true) {
            PushScreen(state = SampleState, onInstall = {}, onBack = {})
        }
    }

    @PreviewTest
    @Preview(name = "11-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview11Loading() {
        DynamicTheme(darkTheme = true) {
            MaDeveloperLoadingScreen()
        }
    }
}
