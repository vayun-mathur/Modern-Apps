package com.vayunmathur.networklocation.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.networklocation.R

private val WIDE_STATUS_MAX_WIDTH = 1040.dp
private const val LIVE_PANE_WEIGHT = 1.3f

/** Home once the databases are installed: the live GPS / network-location / geocoder check. */
@Composable
fun StatusScreen() {
    val useTwoPane = isExpandedWidth() || (isMediumWidth() && isCompactHeight())
    AppScaffold(title = stringResource(R.string.app_name)) { padding ->
        if (useTwoPane) {
            DesktopMaxWidthContainer(Modifier.padding(padding), maxWidth = WIDE_STATUS_MAX_WIDTH) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(Spacing.lg),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xl),
                ) {
                    LiveLocationSection(Modifier.weight(LIVE_PANE_WEIGHT))
                    OfflineDatabaseSection(
                        modifier = Modifier.weight(1f),
                        initialAllPresent = true,
                    )
                }
            }
        } else {
            DesktopMaxWidthContainer(Modifier.padding(padding)) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(Spacing.lg),
                ) {
                    LiveLocationSection()
                    OfflineDatabaseSection(
                        modifier = Modifier.padding(top = Spacing.xl),
                        initialAllPresent = true,
                    )
                }
            }
        }
    }
}
