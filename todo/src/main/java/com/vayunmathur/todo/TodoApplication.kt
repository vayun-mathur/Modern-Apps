package com.vayunmathur.todo

import android.app.Application
import com.vayunmathur.todo.platform.FormFactor
import com.vayunmathur.todo.platform.TodoBackground

/** Application entry point: starts background work for reminders, widgets and the calendar mirror. */
class TodoApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Phone experience only: on a watch the wear store/bridge own the
        // process (started from WearMainActivity); no Room, alarms, widgets
        // or calendar mirror run there.
        if (FormFactor.isWatch(this)) return
        TodoBackground.start(this)
    }
}
