package com.vayunmathur.backup

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.backup.platform.BackupViewModel
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost

/** Entry activity hosting the backup onboarding and dashboard navigation. */
class MainActivity : MaActivity() {
    private val viewModel: BackupViewModel by viewModels()

    override fun onCreateBeforeContent() {
        // User-supplied WebDAV/Nextcloud servers can use any trusted CA; SYSTEM is the
        // narrowest valid bundle for arbitrary remote hosts.
        NetworkClient.init(applicationContext, TrustBundle.SYSTEM)
    }

    @Composable
    override fun Content() {
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            Navigation(viewModel)
        }
    }
}
