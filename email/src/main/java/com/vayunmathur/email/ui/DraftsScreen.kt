package com.vayunmathur.email.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.email.R
import com.vayunmathur.email.platform.EmailViewModel
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer

@Composable
fun DraftsScreen(
    viewModel: EmailViewModel,
    onBack: () -> Unit,
    onOpenDraft: (Long) -> Unit,
) {
    val drafts by viewModel.drafts.collectAsStateWithLifecycle(emptyList())
    val hasLoaded by viewModel.hasLoadedDrafts.collectAsStateWithLifecycle()
    AppScaffold(
        title = stringResource(R.string.drafts),
        onNavigateBack = onBack,
        isRefreshing = !hasLoaded && drafts.isEmpty(),
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            DraftsContent(
                drafts = drafts,
                hasLoaded = hasLoaded,
                onOpenDraft = onOpenDraft,
                onDelete = { id -> viewModel.draftsActions.delete(id) },
            )
        }
    }
}
