package com.vayunmathur.todo

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.todo.data.TodoRepository
import com.vayunmathur.todo.data.TodoSettings
import com.vayunmathur.todo.platform.FormFactor
import com.vayunmathur.todo.platform.IntentRouter
import com.vayunmathur.todo.platform.TodoViewModel
import com.vayunmathur.todo.ui.WearMainActivity

/**
 * Sole launcher entry of the single merged Todo APK. On a watch (the
 * `android.hardware.type.watch` system feature, see [FormFactor]) it hands
 * off to [WearMainActivity] and finishes before any phone state (Room,
 * phone sync) is touched; on a phone it builds the
 * repository and view model, forwards intents to IntentRouter, and hosts
 * the navigation graph.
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
                Log.error(TAG, "WearMainActivity launch failed", e)
            }
            finish()
        }
    }

    private lateinit var todoRepository: TodoRepository
    private val todoViewModel: TodoViewModel by viewModels {
        TodoViewModel.factory(application, todoRepository, TodoSettings(applicationContext))
    }

    override fun onCreateBeforeContent() {
        if (routedToWear) return
        todoRepository = TodoRepository.get(applicationContext)
        // Wear OS companion sync over the Watch conduit client (no Play
        // services, no Bluetooth prompt here — prompting is the Watch
        // app's job). Delivery is app-lifecycle-bound: starting here
        // (re)publishes the catalog/pages whenever the conduit reports
        // the watch link connected.
        com.vayunmathur.todo.sync.WearTodoSync.get(applicationContext).start()
        IntentRouter.handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (routedToWear) return
        IntentRouter.handle(intent)
    }

    @Composable
    override fun Content() {
        // On a watch this activity is finishing towards WearMainActivity;
        // compose nothing (and touch no phone state) in the meantime.
        if (routedToWear) return
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            Navigation(todoViewModel)
        }
    }

    private companion object {
        const val TAG = "MainActivity"
    }
}
