package com.vayunmathur.madeveloper.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontFamily
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.friendlyErrorMessage
import com.vayunmathur.library.ui.DashboardSection
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.IconDescription
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.madeveloper.domain.DevPresentation
import com.vayunmathur.madeveloper.domain.GitFile
import com.vayunmathur.madeveloper.platform.MaDevViewModel

/** One source file with line numbers; binary and truncated files say so. */
@Composable
fun FileScreen(repoName: String, path: String, branch: String, viewModel: MaDevViewModel, onBack: () -> Unit) {
    var file by remember { mutableStateOf<GitFile?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableStateOf(0) }
    LaunchedEffect(repoName, path, branch, reloadTick) {
        error = null
        file = runCatching { viewModel.file(repoName, branch, path) }
            .getOrElse { error = it.message; null }
    }
    FileScreenContent(
        repoName = repoName, path = path, branch = branch, file = file, error = error,
        onBack = onBack, onRetry = { reloadTick++ },
    )
}
