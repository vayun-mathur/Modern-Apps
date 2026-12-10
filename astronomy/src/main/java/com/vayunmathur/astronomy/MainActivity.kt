package com.vayunmathur.astronomy

import android.Manifest
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.vayunmathur.astronomy.platform.AstronomyViewModel
import com.vayunmathur.library.ui.AppPermissionsGate
import com.vayunmathur.library.ui.AppPermissionsSpec
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.ui.PermissionRequirement
import com.vayunmathur.library.xr.ui.SpatialAppHost

/** Entry activity for the offline sky viewer; requires location permission, then shows navigation. */
class MainActivity : MaActivity() {
    private val viewModel: AstronomyViewModel by viewModels()

    @Composable
    override fun Content() {
        AppPermissionsGate(
            spec =
                AppPermissionsSpec(
                    title = stringResource(R.string.location),
                    requirements =
                        listOf(
                            PermissionRequirement.Runtime(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                ),
                            ),
                        ),
                ),
        ) {
            // XR: spatial panel on headsets, direct render everywhere else.
            // The permission gate stays outside the host so its prompt
            // renders flat exactly as before on every form factor.
            SpatialAppHost {
                Navigation(viewModel)
            }
        }
    }
}
