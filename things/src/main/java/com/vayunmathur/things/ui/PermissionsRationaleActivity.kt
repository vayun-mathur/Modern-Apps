package com.vayunmathur.things.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.things.R
import com.vayunmathur.things.intents.PermissionsRationaleIntent

/**
 * Activity serving as the Health Connect permissions rationale and usage-disclosure surface.
 *
 * Incoming launch intents are validated through [PermissionsRationaleIntent]; unvalidated extras
 * are ignored.
 */
class PermissionsRationaleActivity : MaActivity() {
    @Composable
    override fun Content() {
        val request = PermissionsRationaleIntent.parse(intent)
        PermissionsRationaleContent(
            mode = request.mode,
            onDone = { finish() },
        )
    }
}

/** Stateless Health Connect permissions rationale and usage-disclosure content. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PermissionsRationaleContent(
    mode: PermissionsRationaleIntent.Mode,
    onDone: () -> Unit,
) {
    val bodyRes =
        when (mode) {
            PermissionsRationaleIntent.Mode.SHOW_RATIONALE -> R.string.permissions_rationale_body
            PermissionsRationaleIntent.Mode.VIEW_USAGE -> R.string.permissions_rationale_usage_body
        }
    AppScaffold(
        title = stringResource(R.string.permissions_rationale_title),
        onNavigateBack = onDone,
    ) { padding ->
        DesktopMaxWidthContainer(Modifier.padding(padding)) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    stringResource(R.string.permissions_rationale_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    stringResource(bodyRes),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(onClick = onDone) {
                    Text(
                        stringResource(R.string.permissions_rationale_done),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
