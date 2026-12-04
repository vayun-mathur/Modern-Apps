package com.vayunmathur.todo

import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.MaActivity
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
 * phone sync, permission request) is touched; on a phone it builds the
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
            startActivity(Intent(this, WearMainActivity::class.java))
            finish()
        }
    }

    private lateinit var todoRepository: TodoRepository
    private val todoViewModel: TodoViewModel by viewModels {
        TodoViewModel.factory(application, todoRepository, TodoSettings(applicationContext))
    }

    override fun onCreateBeforeContent() {
        if (routedToWear) return
        com.vayunmathur.library.wearlink.WearLinkPermissions.requestIfNeeded(this)
        todoRepository = TodoRepository.get(applicationContext)
        // Wear companion lives and dies with this process (WearLink has no
        // system wakeup); it publishes once the link connects.
        com.vayunmathur.todo.sync.WearTodoSync.get(applicationContext).start()
        IntentRouter.handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        IntentRouter.handle(intent)
    }

    @Composable
    override fun Content() {
        // On a watch this activity is finishing towards WearMainActivity;
        // compose nothing (and touch no phone state) in the meantime.
        if (routedToWear) return
        Navigation(todoViewModel)
    }
}
