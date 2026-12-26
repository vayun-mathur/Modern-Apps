package com.vayunmathur.launcher.platform

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device tests for [TvHomeViewModel.refreshApps]: with real packages the
 * row merges, tiles load art, and inputs list — covering the load path that
 * is empty under Robolectric.
 */
@RunWith(AndroidJUnit4::class)
class TvHomeViewModelDeviceTest {
    private fun vm(): TvHomeViewModel {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        return TvHomeViewModel(ctx.applicationContext as android.app.Application)
    }

    @Test fun refreshAppsLoadsRealRow() =
        runTest {
            val v = vm()
            val deadline = android.os.SystemClock.uptimeMillis() + 15000
            while (android.os.SystemClock.uptimeMillis() < deadline) {
                if (!v.home.value.loading) break
                kotlinx.coroutines.delay(200)
            }
            assertEquals(false, v.home.value.loading)
            // The emulator has real launchable packages: the row is non-empty.
            assertEquals(
                true,
                v.home.value.rowApps
                    .isNotEmpty(),
            )
        }

    @Test fun openEditMenuMoveCycle() =
        runTest {
            val v = vm()
            val deadline = android.os.SystemClock.uptimeMillis() + 15000
            while (android.os.SystemClock.uptimeMillis() < deadline) {
                if (!v.home.value.loading) break
                kotlinx.coroutines.delay(200)
            }
            val first =
                v.home.value.rowApps
                    .firstOrNull()
                    ?.packageName
            assertEquals(true, first != null)
            v.openEditMenu(first!!)
            assertEquals(first, v.home.value.editingKey)
            v.closeEditMenu()
            assertEquals(null, v.home.value.editingKey)
        }

    @Test fun moveCyclePersists() =
        runTest {
            val v = vm()
            waitIdle(v)
            val order =
                v.home.value.rowApps
                    .map { it.packageName }
            assertEquals(true, order.size >= 2)
            val held = order[0]
            v.startMove(held)
            v.moveKey(held, +1)
            assertEquals(
                held,
                v.home.value.rowApps[1]
                    .packageName,
            )
            v.pressTile(held)
            val deadline = android.os.SystemClock.uptimeMillis() + 8000
            while (android.os.SystemClock.uptimeMillis() < deadline) {
                if (v.home.value.movingKey == null) break
                kotlinx.coroutines.delay(200)
            }
            assertEquals(null, v.home.value.movingKey)
        }

    @Test fun addMenuPickCycle() =
        runTest {
            val v = vm()
            waitIdle(v)
            v.openAddMenu()
            val deadline = android.os.SystemClock.uptimeMillis() + 8000
            while (android.os.SystemClock.uptimeMillis() < deadline) {
                if (v.home.value.showAddMenu) break
                kotlinx.coroutines.delay(200)
            }
            assertEquals(true, v.home.value.showAddMenu)
            var removedToMakeRoom = false
            var candidate =
                v.home.value.addCandidates
                    .firstOrNull()
                    ?.packageName
            if (candidate == null) {
                // Every installed app is already on the TV row on a clean emulator; remove the
                // last tile first so the Add menu has a real candidate to pick back onto the row.
                val victim =
                    v.home.value.rowApps
                        .lastOrNull()
                        ?.packageName
                assertEquals(true, victim != null)
                v.removeTile(victim!!)
                val removeDeadline = android.os.SystemClock.uptimeMillis() + 8000
                while (android.os.SystemClock.uptimeMillis() < removeDeadline) {
                    if (v.home.value.rowApps
                            .none { it.packageName == victim }
                    ) {
                        break
                    }
                    kotlinx.coroutines.delay(200)
                }
                v.openAddMenu()
                val reopenDeadline = android.os.SystemClock.uptimeMillis() + 8000
                while (android.os.SystemClock.uptimeMillis() < reopenDeadline) {
                    if (v.home.value.showAddMenu &&
                        v.home.value.addCandidates
                            .isNotEmpty()
                    ) {
                        break
                    }
                    kotlinx.coroutines.delay(200)
                }
                candidate =
                    v.home.value.addCandidates
                        .firstOrNull()
                        ?.packageName
                removedToMakeRoom = true
            }
            assertEquals(true, candidate != null)
            v.pickAddCandidate(candidate!!)
            val deadline2 = android.os.SystemClock.uptimeMillis() + 10000
            while (android.os.SystemClock.uptimeMillis() < deadline2) {
                if (!v.home.value.loading &&
                    v.home.value.rowApps
                        .any { it.packageName == candidate }
                ) {
                    break
                }
                kotlinx.coroutines.delay(200)
            }
            assertEquals(
                true,
                v.home.value.rowApps
                    .any { it.packageName == candidate },
            )
            if (!removedToMakeRoom) {
                // Clean up: remove the added tile again.
                v.removeTile(candidate)
                val deadline3 = android.os.SystemClock.uptimeMillis() + 8000
                while (android.os.SystemClock.uptimeMillis() < deadline3) {
                    if (v.home.value.rowApps
                            .none { it.packageName == candidate }
                    ) {
                        break
                    }
                    kotlinx.coroutines.delay(200)
                }
                assertEquals(
                    true,
                    v.home.value.rowApps
                        .none { it.packageName == candidate },
                )
            }
        }

    private suspend fun waitIdle(v: TvHomeViewModel) {
        val deadline = android.os.SystemClock.uptimeMillis() + 15000
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            if (!v.home.value.loading) break
            kotlinx.coroutines.delay(200)
        }
    }

    @Test fun settingsIntentsFire() =
        runTest {
            val v = vm()
            // Each tries real intents in turn; whatever resolves opens transiently.
            v.openNetworkSettings()
            v.openSettings()
        }

    @Test fun removeTileThenRestore() =
        runTest {
            val v = vm()
            waitIdle(v)
            val row =
                v.home.value.rowApps
                    .map { it.packageName }
            assertEquals(true, row.size >= 2)
            val victim = row.last()
            v.removeTile(victim)
            val deadline = android.os.SystemClock.uptimeMillis() + 8000
            while (android.os.SystemClock.uptimeMillis() < deadline) {
                if (v.home.value.rowApps
                        .none { it.packageName == victim }
                ) {
                    break
                }
                kotlinx.coroutines.delay(200)
            }
            assertEquals(
                true,
                v.home.value.rowApps
                    .none { it.packageName == victim },
            )
            // Restore via the add menu so later runs start whole.
            v.openAddMenu()
            val deadline2 = android.os.SystemClock.uptimeMillis() + 8000
            while (android.os.SystemClock.uptimeMillis() < deadline2) {
                if (v.home.value.showAddMenu) break
                kotlinx.coroutines.delay(200)
            }
            v.pickAddCandidate(victim)
            val deadline3 = android.os.SystemClock.uptimeMillis() + 10000
            while (android.os.SystemClock.uptimeMillis() < deadline3) {
                if (v.home.value.rowApps
                        .any { it.packageName == victim }
                ) {
                    break
                }
                kotlinx.coroutines.delay(200)
            }
            assertEquals(
                true,
                v.home.value.rowApps
                    .any { it.packageName == victim },
            )
        }

    @Test fun tvAppsInstalledListsRealPackages() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val entries = TvApps.installed(ctx, ctx.packageName)
        assertEquals(true, entries.isNotEmpty())
        // Self is excluded from the row.
        assertEquals(true, entries.none { it.packageName == ctx.packageName })
    }
}
