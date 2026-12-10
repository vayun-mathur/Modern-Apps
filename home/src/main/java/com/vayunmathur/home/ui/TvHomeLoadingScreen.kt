package com.vayunmathur.home.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.home.R
import com.vayunmathur.library.tv.TvGrid
import com.vayunmathur.library.tv.TvLoading
import com.vayunmathur.library.tv.tvGridHeader

/**
 * TV startup loading screen for `Route.Loading`: mirrors [TvHubPickerScreen]'s
 * header over a clean empty grid with [TvLoading] as the TV top refresh
 * indicator until initial persisted preferences load.
 */
@Composable
fun TvHomeLoadingScreen() {
    val title = stringResource(R.string.tv_hubs_title)
    Box(Modifier.fillMaxSize()) {
        TvGrid(columns = 3) {
            tvGridHeader(key = "hubs-header", title = title, first = true)
        }
        TvLoading()
    }
}
