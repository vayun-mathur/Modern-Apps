package com.vayunmathur.weather

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.OfflineAware
import com.vayunmathur.library.widgets.updateWidgetPreviews
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.weather.data.GeoDatabase
import com.vayunmathur.weather.data.WeatherRepository
import com.vayunmathur.weather.network.WxStatic
import com.vayunmathur.weather.platform.FormFactor
import com.vayunmathur.weather.platform.WeatherViewModel
import com.vayunmathur.weather.platform.WeatherViewModelFactory
import com.vayunmathur.weather.ui.WearMainActivity
import com.vayunmathur.weather.widget.WeatherGlanceWidgetReceiver

/**
 * Sole launcher entry of the single merged Weather APK. On a watch (the
 * `android.hardware.type.watch` system feature, see [FormFactor]) it hands
 * off to [WearMainActivity] and finishes before any phone state (network
 * client, forecast repository, widget previews) is touched; on a phone it
 * owns the [WeatherViewModel] and the tab UI.
 */
class MainActivity : MaActivity() {
    /** True on a watch, where this activity only forwards to [WearMainActivity]. */
    private var routedToWear = false

    override fun onCreate(savedInstanceState: Bundle?) {
        routedToWear = FormFactor.isWatch(this)
        super.onCreate(savedInstanceState)
        if (routedToWear) {
            try {
                startActivity(Intent(this, WearMainActivity::class.java))
            } catch (e: ActivityNotFoundException) {
                Log.error("MainActivity", "Failed to launch WearMainActivity", e)
            }
            finish()
        }
    }

    private val viewModel: WeatherViewModel by viewModels {
        WeatherViewModelFactory(application, WeatherRepository.get(application))
    }

    override fun onCreateBeforeContent() {
        if (routedToWear) return
        // No Bluetooth prompt here: the Watch app owns the conduit link
        // and its permission. Wear sync runs over WearLinkClientNode via
        // WeatherViewModel; with the Watch app absent it reports
        // NotInstalled/Unavailable and the weather keeps working locally.
        // FIRST_PARTY covers static.maproj.org (static weather packs on
        // R2, the app's only weather origin) and, for the flagged
        // no-land-tile fallback only, api.maproj.org; place search is a
        // committed on-device asset.
        NetworkClient.init(this, TrustBundle.FIRST_PARTY)
        // Static weather tiles (static.maproj.org), cached under cacheDir.
        WxStatic.init(this)
        GeoDatabase.init(this)
        // Unpacking is a ~13 MB brotli decompression and disk write. Do it now,
        // in the background, rather than the first time the user opens search.
        GeoDatabase.warmUp(lifecycleScope)
        updateWidgetPreviews(WeatherGlanceWidgetReceiver::class)
    }

    @Composable
    override fun Content() {
        // On a watch this activity is finishing towards WearMainActivity;
        // compose nothing (and touch no phone state) in the meantime.
        if (routedToWear) return
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            OfflineAware {
                Navigation(viewModel)
            }
        }
    }
}
