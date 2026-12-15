package com.vayunmathur.health.ui

import android.os.Bundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.health.intents.HealthIntentContract
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/**
 * Health Connect privacy rationale activity opened from Health Connect's
 * permissions and permission-usage screens.
 *
 * Validates that the launch action is one of the two manifest-declared Health
 * Connect rationale actions before rendering; unexpected launches close
 * immediately without displaying anything.
 */
class PermissionsRationaleActivity : MaActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!HealthIntentContract.isValidPermissionsRationaleAction(intent?.action)) {
            finish()
        }
    }

    @Composable
    override fun Content() {
        PermissionsRationaleContent(onClose = { finish() })
    }
}

/** Stateless Health Connect privacy rationale content. */
@Composable
internal fun PermissionsRationaleContent(onClose: () -> Unit) {
    DetailScaffold(
        title = stringResource(R.string.permissions_rationale_title),
        onClose = onClose,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.permissions_rationale_heading),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.permissions_rationale_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = onClose,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) {
                Text(stringResource(R.string.permissions_rationale_close))
            }
        }
    }
}
