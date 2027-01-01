package com.vayunmathur.email

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vayunmathur.email.data.DateMillisBackfill
import com.vayunmathur.email.data.DraftEntry
import com.vayunmathur.email.data.EmailRepository
import com.vayunmathur.email.data.EmailSyncWorker
import com.vayunmathur.email.data.ImapIdleService
import com.vayunmathur.email.data.OutboxSendWorker
import com.vayunmathur.email.data.PeekContentBackfill
import com.vayunmathur.email.intents.EmailIntentContract
import com.vayunmathur.email.intents.ParsedExternalIntent
import com.vayunmathur.email.platform.AppLifecycleTracker
import com.vayunmathur.email.platform.EmailViewModel
import com.vayunmathur.email.platform.FormFactor
import com.vayunmathur.email.platform.IntentState
import com.vayunmathur.email.platform.StartupGuard
import com.vayunmathur.email.platform.WearOpenTarget
import com.vayunmathur.email.sync.WearEmailSync
import com.vayunmathur.email.ui.MainContent
import com.vayunmathur.email.ui.WearMainActivity
import com.vayunmathur.email.widget.EmailWidgetReceiver
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.OfflineAware
import com.vayunmathur.library.widgets.updateWidgetPreviews
import com.vayunmathur.library.xr.ui.SpatialAppHost
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Entry activity that wires the email UI, navigation and background sync startup. */
class MainActivity : MaActivity() {
    override val hideRecentsScreenshot: Boolean = true

    /** True on a watch, where this activity only forwards to [WearMainActivity]. */
    private var routedToWear = false

    /** Ensures post-load background maintenance runs at most once per Activity launch. */
    internal val deferredStartupScheduled = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        routedToWear = FormFactor.isWatch(this)
        super.onCreate(savedInstanceState)
        if (routedToWear) {
            startActivity(Intent(this, WearMainActivity::class.java))
            finish()
        }
    }

    override fun onCreateBeforeContent() {
        if (routedToWear) return
        NetworkClient.init(this, TrustBundle.SYSTEM)
        handleIntent(intent)
    }

    @Composable
    override fun Content() {
        if (routedToWear) return
        OfflineAware {
            val viewModel: EmailViewModel = viewModel()
            LaunchedEffect(viewModel) {
                viewModel.hasLoaded.first { it }
                scheduleDeferredStartupWork()
            }
            // XR: spatial panel on headsets, direct render everywhere else.
            SpatialAppHost {
                MainContent(viewModel = viewModel)
            }
        }
    }

    /**
     * Runs non-critical background startup work on [Dispatchers.IO] once the
     * initial inbox load has resolved (`hasLoaded == true`), avoiding SQLite,
     * WorkManager, and service-start contention during `Route.Loading` ->
     * `Route.MessageList`.
     *
     * Every step runs through [StartupGuard] in isolation (#939) so background
     * failures (WorkManager / foreground-service refusal or an unreadable
     * database) never crash the app.
     */
    internal fun scheduleDeferredStartupWork() {
        if (!deferredStartupScheduled.compareAndSet(false, true)) return
        lifecycleScope.launch(Dispatchers.IO) {
            runDeferredStartupSteps(this@MainActivity, lifecycleScope)
        }
    }

    override fun onStart() {
        super.onStart()
        AppLifecycleTracker.isAppInForeground = true
        AppLifecycleTracker.tryStartIdleIfForeground(this)
    }

    override fun onResume() {
        super.onResume()
        AppLifecycleTracker.tryStartIdleIfForeground(this)
    }

    override fun onStop() {
        super.onStop()
        AppLifecycleTracker.isAppInForeground = false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        val emlUri = EmailIntentContract.parseEmlView(this, intent)
        if (emlUri != null) {
            IntentState.navigationRoute = Route.EmlViewer(emlUri)
            return
        }
        when (val parsed = EmailIntentContract.parseDeepLinkOrShare(intent)) {
            is ParsedExternalIntent.OpenThread ->
                IntentState.navigationRoute = Route.MessageThread(parsed.accountEmail, parsed.threadId)
            is ParsedExternalIntent.WearOpen ->
                handleWearOpenIntent(parsed.target)
            ParsedExternalIntent.OpenComposer ->
                IntentState.navigationRoute = Route.Composer()
            is ParsedExternalIntent.ShareCompose ->
                handleShareCompose(parsed)
            null -> Unit
        }
    }

    private fun handleWearOpenIntent(target: WearOpenTarget) {
        lifecycleScope.launch(Dispatchers.IO) {
            val resolvedThreadId =
                try {
                    EmailRepository
                        .get(this@MainActivity)
                        .messages
                        .getMessage(target.accountEmail, target.folderName, target.uid)
                        ?.threadId
                        ?.takeIf { it.isNotBlank() }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (ignored: Exception) {
                    Log.status(TAG, "Wear open thread lookup failed: ${ignored.message}", ignored)
                    null
                } ?: target.uid.toString()
            IntentState.navigationRoute = Route.MessageThread(target.accountEmail, resolvedThreadId)
        }
    }

    private fun handleShareCompose(share: ParsedExternalIntent.ShareCompose) {
        // Persist the shared text as a draft first, so the nav route carries
        // only its id: large EXTRA_TEXT is no longer retained in the back
        // stack (and lost/stale on process death), and the composer resumes
        // it through the same draft machinery as a normal compose (whose
        // autosave creates/updates this same row). The account's signature
        // is appended here, as the composer would for a fresh compose,
        // because a draft-resume does not append it again.
        lifecycleScope.launch(Dispatchers.IO) {
            // A database that will not open on this device (#939) must not
            // crash a share either: fall back to the plain composer route,
            // exactly as the no-account case below does.
            val account = try {
                EmailRepository.get(this@MainActivity).getAccounts().firstOrNull()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                Log.status(TAG, "Share draft lookup failed; falling back to inline route", ignored)
                IntentState.navigationRoute = Route.Composer(
                    to = share.to,
                    subject = share.subject,
                    body = share.body,
                )
                return@launch
            }
            val repository = EmailRepository.get(this@MainActivity)
            if (account == null) {
                // No account to own a draft yet: keep the pre-existing flow
                // (the add-account gate runs first, then this route is read).
                IntentState.navigationRoute = Route.Composer(
                    to = share.to,
                    subject = share.subject,
                    body = share.body,
                )
                return@launch
            }
            val draftId = repository.outboxDao().insertDraft(
                DraftEntry(
                    accountEmail = account.email,
                    to = share.to,
                    cc = share.cc,
                    subject = share.subject,
                    body = share.body + com.vayunmathur.email.ui.signatureBlockHtml(account),
                ),
            )
            IntentState.navigationRoute = Route.Composer(draftId = draftId)
        }
    }

    companion object {
        private const val TAG = "EmailMainActivity"

        /**
         * Isolated post-load startup maintenance steps executed on [Dispatchers.IO]
         * after [EmailViewModel.hasLoaded] emits true.
         */
        internal suspend fun runDeferredStartupSteps(
            context: Context,
            scope: CoroutineScope,
        ) {
            StartupGuard.runStep("wear sync") {
                WearEmailSync.get(context).start()
            }
            StartupGuard.runStep("widget previews") {
                context.updateWidgetPreviews(EmailWidgetReceiver::class)
            }
            StartupGuard.runStep("hourly sync schedule") {
                EmailSyncWorker.scheduleHourlyNonInboxSync(context)
            }
            StartupGuard.runStep("outbox flush") { OutboxSendWorker.runNow(context) }
            StartupGuard.runStep("IDLE start") { ImapIdleService.start(context) }
            StartupGuard.runStep("date backfill") {
                DateMillisBackfill.runIfNeeded(scope, context)
            }
            StartupGuard.runStep("peek backfill") {
                PeekContentBackfill.runIfNeeded(scope, context)
            }
        }
    }
}
