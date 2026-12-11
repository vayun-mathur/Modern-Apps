package com.vayunmathur.parentalcontrols.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.parentalcontrols.R
import com.vayunmathur.parentalcontrols.platform.SupervisionAvailability
import com.vayunmathur.parentalcontrols.platform.WebContentFilters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The single-toggle web-filter editor.
 *
 * [enabled]/[onEnabledChange] are hoisted so screenshot previews can drive the screen with
 * literals; when left null the screen owns its state and persists it via [WebContentFilters],
 * which is how the host route uses it.
 *
 * There is no enforcement hook behind this toggle yet (see [WebContentFilters]), so the
 * supporting text says so instead of presenting a working filter: on a device without
 * supervision it names the supervised tier this belongs to, and on a supervised device
 * it still says the setting is saved but not enforced. The toggle stays usable so the
 * preference can be pre-configured; it just never silently pretends to filter.
 */
@Composable
fun WebContentFiltersScreen(
    enabled: Boolean? = null,
    onEnabledChange: ((Boolean) -> Unit)? = null,
    enforcementAvailable: Boolean? = null,
) {
    val context = LocalContext.current
    var stored by rememberSaveable { mutableStateOf(WebContentFilters.isEnabled(context)) }
    var probedEnforcement by remember { mutableStateOf(enforcementAvailable ?: false) }
    LaunchedEffect(context, enforcementAvailable) {
        if (enforcementAvailable == null) {
            probedEnforcement =
                withContext(Dispatchers.IO) {
                    SupervisionAvailability.isAvailable(context)
                }
        }
    }
    val checked = enabled ?: stored
    val onChange: (Boolean) -> Unit =
        onEnabledChange ?: {
            stored = it
            WebContentFilters.setEnabled(context, it)
        }
    val supervised = enforcementAvailable ?: probedEnforcement

    AppScaffold(
        title = stringResource(R.string.web_filters_title),
    ) { pad ->
        DesktopMaxWidthContainer(modifier = Modifier.padding(pad)) {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                item {
                    SettingsSection {
                        SettingsSwitchRow(
                            title = stringResource(R.string.web_filters_toggle),
                            supportingText =
                                stringResource(
                                    if (supervised) {
                                        R.string.web_filters_not_yet_enforced
                                    } else {
                                        R.string.web_filters_supervision_only
                                    },
                                ),
                            checked = checked,
                            onCheckedChange = onChange,
                        )
                    }
                }
            }
        }
    }
}
