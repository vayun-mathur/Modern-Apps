package com.vayunmathur.recipes

import android.content.Intent
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.recipes.intents.RecipesIntentContract
import com.vayunmathur.recipes.network.Networking
import com.vayunmathur.recipes.platform.RecipesViewModel
import com.vayunmathur.recipes.platform.RecipesViewModelFactory

/** Entry activity hosting the MA Recipes navigation graph and incoming recipe file imports. */
class MainActivity : MaActivity() {
    private val viewModel: RecipesViewModel by viewModels {
        RecipesViewModelFactory(application)
    }

    override fun onCreateBeforeContent() {
        Networking.init(applicationContext)
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        val importUri = RecipesIntentContract.parseImportUri(incoming) ?: return
        viewModel.importFromUri(importUri)
    }

    @Composable
    override fun Content() {
        SpatialAppHost {
            Navigation(viewModel)
        }
    }
}
