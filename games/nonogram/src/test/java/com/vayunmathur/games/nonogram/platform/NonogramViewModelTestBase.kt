package com.vayunmathur.games.nonogram.platform

import android.app.Application
import android.os.Looper
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.vayunmathur.games.nonogram.data.GameMode
import com.vayunmathur.games.nonogram.data.MarkMode
import com.vayunmathur.games.nonogram.data.NonogramDataStore
import com.vayunmathur.testsupport.idleMainLooper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.robolectric.Shadows
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import kotlin.test.AfterTest
import kotlin.test.BeforeTest

abstract class NonogramViewModelTestBase {
    protected val app: Application get() = ApplicationProvider.getApplicationContext()
    private val vmStore = ViewModelStore()

    @BeforeTest
    fun setUp() {
        runCatching {
            WorkManager.initialize(app, Configuration.Builder().build())
        }
    }

    /** Registers [vm] so tearDown can cancel its viewModelScope. */
    protected fun track(vm: NonogramViewModel): NonogramViewModel {
        vmStore.put("vm${System.identityHashCode(vm)}", vm)
        return vm
    }

    /** Drains the DataStore before and after clearing tracked ViewModels. */
    @AfterTest
    fun tearDown() {
        val store = NonogramDataStore(app)
        runCatching { blocking { store.setMarkMode(store.markMode.first()) } }
        vmStore.clear()
        repeat(2) {
            runCatching { blocking { store.setMarkMode(store.markMode.first()) } }
        }
    }

    protected fun pumpUntil(
        description: String,
        condition: () -> Boolean,
    ) {
        var steps = 0
        while (true) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (steps % 20 == 19) {
                Shadows
                    .shadowOf(Looper.getMainLooper())
                    .idleFor(PUMP_STEP_MS, TimeUnit.MILLISECONDS)
            }
            if (condition()) break
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(PARK_MS))
            if (++steps >= MAX_PUMP_STEPS) {
                throw AssertionError("timed out (step-bounded): $description after $MAX_PUMP_STEPS pumps")
            }
        }
    }

    protected fun awaitState(
        desc: String,
        vm: NonogramViewModel,
        cond: (NonogramUiState) -> Boolean,
    ) {
        try {
            pumpUntil(desc) { cond(vm.uiState.value) }
        } catch (firstTimeout: Throwable) {
            try {
                blocking { vm.dataStore.setMarkMode(vm.dataStore.markMode.first()) }
                pumpUntil(desc) { cond(vm.uiState.value) }
            } catch (e: Throwable) {
                firstTimeout.addSuppressed(e)
                throw AssertionError("timed out: $desc; last state=${vm.uiState.value}", firstTimeout)
            }
        }
    }

    protected fun <T> awaitFlow(
        desc: String,
        flow: StateFlow<T>,
        predicate: (T) -> Boolean,
    ) {
        val done = CompletableDeferred<Unit>()
        val job =
            CoroutineScope(Dispatchers.Default).launch {
                try {
                    flow.first(predicate)
                    done.complete(Unit)
                } catch (e: Throwable) {
                    if (!done.isCompleted) done.completeExceptionally(e)
                }
            }
        try {
            var steps = 0
            while (true) {
                idleMainLooper()
                if (steps % 20 == 19) {
                    Shadows
                        .shadowOf(Looper.getMainLooper())
                        .idleFor(250, TimeUnit.MILLISECONDS)
                }
                if (done.isCompleted) break
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(50))
                if (++steps >= MAX_PUMP_STEPS) {
                    throw AssertionError("timed out (step-bounded): $desc after $MAX_PUMP_STEPS waits")
                }
            }
            done.getCompletionExceptionOrNull()?.let { throw it }
        } finally {
            job.cancel()
        }
    }

    protected fun awaitStore(
        desc: String,
        cond: suspend () -> Unit,
    ) {
        try {
            blocking { cond() }
        } catch (e: Throwable) {
            throw AssertionError("timed out: $desc", e)
        }
    }

    protected fun <T> blocking(block: suspend () -> T): T {
        val done = CompletableDeferred<Unit>()
        val result = AtomicReference<T?>()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                result.set(block())
                done.complete(Unit)
            } catch (e: Throwable) {
                done.completeExceptionally(e)
            }
        }
        pumpUntil("store read") { done.isCompleted }
        done.getCompletionExceptionOrNull()?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return result.get() as T
    }

    protected fun loadedVm(level: Int = 1): NonogramViewModel {
        val store = NonogramDataStore(app)
        blocking {
            store.saveLevel(level)
            store.setGameMode(GameMode.CASUAL)
            store.setMarkMode(MarkMode.FILL)
        }
        val vm = track(NonogramViewModel(app))
        awaitState("game loads", vm) { it.game != null && !it.generating }
        return vm
    }

    protected fun winBoard(vm: NonogramViewModel) {
        val g = vm.uiState.value.game!!
        for (i in g.puzzle.solution.indices
            .filter { g.puzzle.solution[it] }) {
            vm.tapCell(i)
        }
        awaitState("won", vm) { it.game?.isWon == true }
    }

    private companion object {
        const val PUMP_STEP_MS = 100L
        const val PARK_MS = 50L
        const val MAX_PUMP_STEPS = 6_000
    }
}
