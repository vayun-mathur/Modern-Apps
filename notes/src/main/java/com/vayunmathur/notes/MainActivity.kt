package com.vayunmathur.notes

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.onFileDrop
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.notes.data.NotesRepository
import com.vayunmathur.notes.intents.LaunchIntentContract
import com.vayunmathur.notes.intents.LaunchIntentRequest
import com.vayunmathur.notes.platform.FormFactor
import com.vayunmathur.notes.platform.NoteImageStore
import com.vayunmathur.notes.platform.NotesViewModel
import com.vayunmathur.notes.platform.NotesViewModelFactory
import com.vayunmathur.notes.ui.WearMainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Sole launcher entry of the single merged Notes APK. On a watch (the
 * `android.hardware.type.watch` system feature, see [FormFactor]) it hands
 * off to [WearMainActivity] and finishes before any phone state (Room,
 * phone sync) is touched; on a phone it initialises the notes repository
 * before showing navigation.
 */
class MainActivity : MaActivity() {

    /** True on a watch, where this activity only forwards to [WearMainActivity]. */
    private var routedToWear = false

    /** True when recreated from saved state, so the original launch intent is not replayed. */
    private var restoredFromState = false

    override fun onCreate(savedInstanceState: Bundle?) {
        routedToWear = FormFactor.isWatch(this)
        restoredFromState = savedInstanceState != null
        super.onCreate(savedInstanceState)
        if (routedToWear) {
            try {
                startActivity(Intent(this, WearMainActivity::class.java))
            } catch (e: ActivityNotFoundException) {
                Log.error(TAG, "WearMainActivity unavailable", e)
            }
            finish()
        }
    }

    private lateinit var notesRepository: NotesRepository
    private val notesViewModel: NotesViewModel by viewModels {
        NotesViewModelFactory(application, notesRepository)
    }

    override fun onCreateBeforeContent() {
        if (routedToWear) return
        // Repository construction is cheap (the Room database itself opens
        // lazily on first query), so assign it synchronously: the list can
        // compose on the first frame and populate from the notes Flow as
        // soon as the database opens, instead of waiting behind a
        // "Loading…" gate for the one-time migrations below.
        notesRepository = NotesRepository.get(applicationContext)
        // Wear companion sync over the Watch conduit client (no Play
        // services, no Bluetooth prompt here — prompting is the Watch
        // app's job) lives and dies with this process (the conduit has
        // no system wakeup); it publishes once the repository is ready below.
        com.vayunmathur.notes.sync.WearNotesSync.get(this)
        lifecycleScope.launch(Dispatchers.IO) {
            runStartupMaintenance()
            withContext(Dispatchers.Main) {
                if (!restoredFromState) handleIntent(intent)
                com.vayunmathur.notes.sync.WearNotesSync.get(applicationContext).start()
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun runStartupMaintenance() {
        // Migrate legacy notes into the primary DB before removing the
        // legacy DB file so a crash or write failure never drops data.
        runMaintenanceStep("legacy notes migration") {
            notesRepository.migrateLegacyNotes()
        }
        // One-time: img_<uuid>.jpg -> sha256.jpg content-addressed copy, then
        // rewrite block references and prune the superseded sources.
        runMaintenanceStep("image content-address migration") {
            val renames = NoteImageStore.migrateToContentAddressed(applicationContext)
            if (renames.isNotEmpty()) {
                notesRepository.migrateImageReferences(renames)
                NoteImageStore.pruneMigratedSources(applicationContext, renames)
            }
        }
        // Opportunistic tombstone GC at app start (same IO/start-up slot
        // as the migrations above; notes has no sync worker of its own).
        // Tombstones are hidden from every list, so this never changes
        // what the first frame shows.
        runMaintenanceStep("tombstone purge") {
            notesRepository.purgeExpiredTombstones()
        }
    }

    // Best-effort startup maintenance: individual failures are logged so they
    // never crash launch or block intent handling and Wear sync startup.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun runMaintenanceStep(name: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error(TAG, "Startup $name failed", e)
        }
    }

    @Composable
    override fun Content() {
        // On a watch this activity is finishing towards WearMainActivity;
        // compose nothing (and touch no phone state) in the meantime.
        if (routedToWear) return
        Box(
            Modifier.fillMaxSize().onFileDrop { uris ->
                notesViewModel.importFiles(uris)
            },
        ) {
            // The one-time migrations (legacy-notes clear + content-addressed
            // image rewrite + tombstone GC) run on Dispatchers.IO without
            // gating this frame: the list renders from the notes Flow, which
            // re-emits as migrated rows land. A note opened in the brief
            // window before the image-reference rewrite lands may briefly
            // miss an image; the rewrite updates the row (and the open note)
            // as soon as it completes.
            // XR: spatial panel on headsets, direct render everywhere else.
            SpatialAppHost {
                Navigation(notesViewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (::notesRepository.isInitialized) handleIntent(intent)
    }

    /**
     * Consumes the validated launch/VIEW/EDIT/SEND/open-on-phone intent from
     * [LaunchIntentContract].
     */
    private fun handleIntent(intent: Intent?) {
        when (val request = LaunchIntentContract.parse(this, intent)) {
            LaunchIntentRequest.None -> Unit
            is LaunchIntentRequest.OpenBySyncId -> notesViewModel.openBySyncId(request.syncId)
            is LaunchIntentRequest.OpenExternal -> notesViewModel.openExternal(request.uris)
        }
    }

    private companion object {
        const val TAG = "NotesMainActivity"
    }
}
