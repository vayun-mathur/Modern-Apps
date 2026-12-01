package com.vayunmathur.euicc.platform

/**
 * Where a profile download has got to.
 *
 * Modelled as a state machine rather than a set of booleans because the steps are ordered
 * and mutually exclusive, and because the eUICC session behind them is too: there is
 * exactly one download in flight at a time, and the screen has to show whichever phase it
 * is actually in.
 *
 * [Confirm] slows the flow after AuthenticateClient so the user accepts the
 * carrier the SM-DP+ named before anything is written; [AwaitingConfirmationCode]
 * collects the second secret for `ccRequiredFlag` profiles.
 */
sealed interface DownloadState {
    /** No download in flight. */
    data object Idle : DownloadState

    /** Authenticating with the SM-DP+; nothing has touched the eUICC's profile store yet. */
    data object Preparing : DownloadState

    /**
     * The SM-DP+ has named the profile and is waiting for the user to accept it.
     * Reached after AuthenticateClient parses ProfileMetadata; cancelling here
     * frees the server session.
     */
    data class Confirm(val carrier: String?, val profileName: String?) : DownloadState

    /**
     * The profile is confirmation-code protected. [error] is set after a rejected attempt.
     * Reached when the activation code or the SM-DP+ sets `ccRequiredFlag`.
     */
    data class AwaitingConfirmationCode(
        val carrier: String?,
        val error: Boolean = false,
    ) : DownloadState

    /**
     * The profile is being written to the eUICC. [progress] is null during
     * authentication, then 0..1 across the BPP segment stream.
     */
    data class Installing(val progress: Float? = null) : DownloadState

    /** Installed. The profile still has to be enabled, which is Settings' job. */
    data class Complete(val carrier: String?) : DownloadState

    /** Gave up. [message] is the native core's or the server's own wording where there is one. */
    data class Failed(val message: String?) : DownloadState
}

/** What entering a download destination should do about the existing [DownloadState]. */
internal enum class DownloadStartDecision {
    /** No live session for the requested code: authenticate it. */
    START,

    /** The existing state is already for the requested code: keep showing it. */
    RESUME,

    /** A live preview session exists for a different code: free it, then authenticate. */
    RESTART_AFTER_CANCEL,

    /** Authentication/install is in flight: a new start would race the session. */
    BLOCKED,
}

/**
 * Decides entry into a download for [requestedActivationCode] given the
 * ViewModel's surviving [state] and the code that state belongs to.
 *
 * The download state lives in the activity-scoped ViewModel, not in the
 * route, so re-entering with a new code can otherwise inherit the previous
 * code's [DownloadState.Complete] (shown as if the new profile installed) or
 * its [DownloadState.Confirm] (whose confirm installs the previous code's
 * authenticated session). A state already for the requested code resumes
 * (so recreating the screen shows its result/preview, not a re-download);
 * a state for a different code starts or, for a live preview, cancels first.
 */
internal fun downloadStartDecision(
    state: DownloadState,
    activeActivationCode: String?,
    requestedActivationCode: String,
): DownloadStartDecision {
    val sameCode = activeActivationCode?.trim() == requestedActivationCode.trim()
    return when (state) {
        is DownloadState.Idle -> DownloadStartDecision.START
        is DownloadState.Failed, is DownloadState.Complete ->
            if (sameCode) DownloadStartDecision.RESUME else DownloadStartDecision.START
        is DownloadState.Preparing, is DownloadState.Installing ->
            DownloadStartDecision.BLOCKED
        is DownloadState.Confirm, is DownloadState.AwaitingConfirmationCode ->
            if (sameCode) {
                DownloadStartDecision.RESUME
            } else {
                DownloadStartDecision.RESTART_AFTER_CANCEL
            }
    }
}
