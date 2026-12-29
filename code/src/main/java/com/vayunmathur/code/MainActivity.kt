package com.vayunmathur.code

import android.content.Intent
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.code.data.EditorPrefs
import com.vayunmathur.code.intents.OpenFileIntentContract
import com.vayunmathur.code.network.Networking
import com.vayunmathur.code.platform.EditorViewModel
import com.vayunmathur.code.platform.checkExternalChanges
import com.vayunmathur.code.platform.openExternal
import com.vayunmathur.library.ui.AppPermissionsGate
import com.vayunmathur.library.ui.AppPermissionsSpec
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.IconFolderOpen
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.ui.PermissionRequirement
import com.vayunmathur.library.xr.ui.SpatialAppHost

/** Code editor host activity; handles VIEW/EDIT intents and applies the editor theme. */
class MainActivity : MaActivity() {
    private val viewModel: EditorViewModel by viewModels()

    override fun onCreateBeforeContent() {
        Networking.init(this)
        handleIntent(intent)
    }

    @Composable
    override fun AppTheme(content: @Composable () -> Unit) {
        val darkTheme =
            when (viewModel.themeMode) {
                EditorPrefs.THEME_LIGHT -> false
                EditorPrefs.THEME_DARK -> true
                else -> null
            }
        DynamicTheme(darkTheme = darkTheme, content = content)
    }

    @Composable
    override fun Content() {
        AppPermissionsGate(
            spec =
                AppPermissionsSpec(
                    title = stringResource(R.string.storage_permission_title),
                    subtitle = stringResource(R.string.storage_permission_rationale),
                    icon = { IconFolderOpen() },
                    requirements = listOf(PermissionRequirement.AllFiles),
                ),
        ) {
            // XR: spatial panel on headsets, direct render everywhere else.
            SpatialAppHost {
                Navigation(viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.checkExternalChanges()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** VIEW/EDIT opens from other apps carry the file in [Intent.getData]; open it in a tab. */
    private fun handleIntent(intent: Intent?) {
        val request = OpenFileIntentContract.parse(this, intent) ?: return
        viewModel.openExternal(request.uri)
    }
}
