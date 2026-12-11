package com.vayunmathur.translate

import android.content.Intent
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.library.downloadservice.InitialModelDownloadChecker
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.translate.intents.LaunchIntentContract
import com.vayunmathur.translate.platform.NllbModel
import com.vayunmathur.translate.platform.TranslateViewModel

/** Entry activity for Translate; handles share and process-text intents behind the model-download gate. */
class MainActivity : MaActivity() {
    private val viewModel: TranslateViewModel by viewModels()
    private var initialText: String = ""

    override fun onCreateBeforeContent() {
        NetworkClient.init(this, TrustBundle.FIRST_PARTY)
        initialText = LaunchIntentContract.processText(intent).orEmpty()
        // A recreated activity gets the same launch intent and the same ViewModel;
        // the image it carried was already opened the first time round.
        if (!viewModel.launchIntentHandled) {
            viewModel.launchIntentHandled = true
            handleImageIntent(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        LaunchIntentContract.processText(intent)?.let(viewModel::openProcessText)
        handleImageIntent(intent)
    }

    @Composable
    override fun Content() {
        val ds = DataStoreUtils.getInstance(this)
        val sharedImage by viewModel.sharedImage.collectAsState()
        val pendingProcessText by viewModel.pendingProcessText.collectAsState()
        // NLLB only: MADLAD's files are skipped so the app does not download ~1 GB
        // it cannot yet use. A shared image or process-text waits in the ViewModel
        // behind this same gate, exactly like the in-app picker.
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            InitialModelDownloadChecker(ds, NllbModel.FILES) {
                Navigation(
                    viewModel = viewModel,
                    initialText = initialText,
                    sharedImage = sharedImage,
                    onSharedImageConsumed = viewModel::consumeSharedImage,
                    pendingProcessText = pendingProcessText,
                    onProcessTextConsumed = viewModel::consumeProcessText,
                )
            }
        }
    }

    /** Share (SEND) / Open with (VIEW) an image: copy it in and open image translate. */
    private fun handleImageIntent(intent: Intent?) {
        LaunchIntentContract.imageUri(intent)?.let(viewModel::openSharedImage)
    }
}
