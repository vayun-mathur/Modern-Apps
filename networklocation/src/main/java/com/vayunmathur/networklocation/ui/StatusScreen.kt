package com.vayunmathur.networklocation.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.networklocation.R

/** Home once the databases are installed: the live GPS / network-location / geocoder check. */
@Composable
fun StatusScreen() {
    AppScaffold(title = stringResource(R.string.app_name)) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(Spacing.lg),
            ) {
                LiveLocationSection()
                OfflineDatabaseSection(Modifier.padding(top = Spacing.xl))
            }
        }
    }
}
