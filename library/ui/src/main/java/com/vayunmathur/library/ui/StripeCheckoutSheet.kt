package com.vayunmathur.library.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "StripeCheckoutSheet"
private const val MAX_POSTAL_CODE_CHARS = 16
private const val MAX_CVC_DIGITS = 4
private const val MIN_LUHN_DISPLAY_DIGITS = 13
private val SHEET_MAX_WIDTH = 560.dp
private val CHALLENGE_WEBVIEW_HEIGHT = 480.dp

/**
 * Native Material 3 bottom-sheet card entry UI for Stripe PaymentIntent confirmation.
 *
 * Card inputs stay strictly in transient memory (`remember`, never `rememberSaveable`).
 * Delegates REST confirmation to [onConfirm] and status polling to [onCheckStatus] so
 * `:library:ui` stays network-free. Only mounts a hardened in-sheet [WebView] when the
 * confirmation returns [StripeCheckoutConfirmOutcome.RequiresRedirect] for a 3DS bank challenge.
 * Delivers exactly one [StripeCheckoutResult] to [onResult] per [request].
 */
@Composable
fun StripeCheckoutSheet(
    request: StripeCheckoutRequest,
    onConfirm: suspend (StripeCheckoutRequest, StripeCardSubmission) -> StripeCheckoutConfirmOutcome,
    onCheckStatus: suspend (StripeCheckoutRequest) -> StripeCheckoutConfirmOutcome,
    onResult: (StripeCheckoutResult) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestOnConfirm by rememberUpdatedState(onConfirm)
    val latestOnCheckStatus by rememberUpdatedState(onCheckStatus)
    val latestOnResult by rememberUpdatedState(onResult)
    val scope = rememberCoroutineScope()
    val delivered = remember(request) { AtomicBoolean(false) }
    val deliverResult: (StripeCheckoutResult) -> Unit =
        remember(request) {
            { result ->
                if (delivered.compareAndSet(false, true)) {
                    latestOnResult(result)
                }
            }
        }

    val paymentFailedLabel = stringResource(R.string.stripe_checkout_payment_failed)
    if (!StripeCheckoutFormValidation.isValidRequest(request.clientSecret, request.publishableKey)) {
        LaunchedEffect(request) {
            deliverResult(StripeCheckoutResult.Failed(paymentFailedLabel))
        }
        return
    }

    // All card inputs and transient states live strictly in `remember`, never SavedState.
    var cardNumber by remember(request) { mutableStateOf(TextFieldValue("")) }
    var expiry by remember(request) { mutableStateOf(TextFieldValue("")) }
    var cvc by remember(request) { mutableStateOf("") }
    var postalCode by remember(request) { mutableStateOf("") }
    var submitting by remember(request) { mutableStateOf(false) }
    var inlineError by remember(request) { mutableStateOf<String?>(null) }
    var redirectChallenge by remember(request) {
        mutableStateOf<StripeCheckoutConfirmOutcome.RequiresRedirect?>(null)
    }

    val (nowYear, nowMonth) = remember(request) { StripeCheckoutFormValidation.currentYearMonth() }
    val rawDigits = cardNumber.text.filter { it in '0'..'9' }
    val validSubmission =
        StripeCheckoutFormValidation.validateSubmission(
            numberRaw = cardNumber.text,
            expiryRaw = expiry.text,
            cvcRaw = cvc,
            postalCodeRaw = postalCode,
            nowYear = nowYear,
            nowMonth = nowMonth,
        )

    val canDismiss = !submitting || redirectChallenge != null
    val sheetState =
        rememberBottomSheetState(
            initialValue = SheetValue.Expanded,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
            confirmValueChange = { target -> target != SheetValue.Hidden || canDismiss },
        )

    val submitCard: () -> Unit = {
        val submission = validSubmission
        if (!submitting && submission != null) {
            inlineError = null
            submitting = true
            scope.launch {
                val outcome =
                    try {
                        latestOnConfirm(request, submission)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: RuntimeException) {
                        StripeCheckoutConfirmOutcome.Failed(paymentFailedLabel)
                    }
                when (outcome) {
                    StripeCheckoutConfirmOutcome.Succeeded -> deliverResult(StripeCheckoutResult.Completed)
                    is StripeCheckoutConfirmOutcome.RequiresRedirect -> {
                        submitting = false
                        val urlsValid =
                            StripeCheckoutFormValidation.isValidHttpsUrl(outcome.redirectUrl) &&
                                StripeCheckoutFormValidation.isValidHttpsUrl(outcome.returnUrl)
                        if (urlsValid) {
                            redirectChallenge = outcome
                        } else {
                            inlineError = paymentFailedLabel
                        }
                    }
                    is StripeCheckoutConfirmOutcome.Failed -> {
                        submitting = false
                        inlineError =
                            StripeCheckoutFormValidation.sanitizeErrorMessage(outcome.message, paymentFailedLabel)
                    }
                }
            }
        }
    }

    val onRedirectFinished: () -> Unit = {
        redirectChallenge = null
        inlineError = null
        submitting = true
        scope.launch {
            val outcome =
                try {
                    latestOnCheckStatus(request)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: RuntimeException) {
                    StripeCheckoutConfirmOutcome.Failed(paymentFailedLabel)
                }
            when (outcome) {
                StripeCheckoutConfirmOutcome.Succeeded -> deliverResult(StripeCheckoutResult.Completed)
                is StripeCheckoutConfirmOutcome.RequiresRedirect -> {
                    submitting = false
                    inlineError = paymentFailedLabel
                }
                is StripeCheckoutConfirmOutcome.Failed -> {
                    submitting = false
                    inlineError =
                        StripeCheckoutFormValidation.sanitizeErrorMessage(outcome.message, paymentFailedLabel)
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            if (canDismiss) {
                deliverResult(StripeCheckoutResult.Canceled)
            }
        },
        modifier = modifier,
        sheetState = sheetState,
    ) {
        HideOverlayWindowsEffect()
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier.widthIn(max = SHEET_MAX_WIDTH).fillMaxWidth(),
            ) {
                SheetHeader(
                    title = request.merchantDisplayName,
                    canClose = canDismiss,
                    onClose = { deliverResult(StripeCheckoutResult.Canceled) },
                )
                val challenge = redirectChallenge
                if (challenge != null) {
                    RedirectChallengeContent(
                        challenge = challenge,
                        onReturnReached = onRedirectFinished,
                        onSslFailure = {
                            redirectChallenge = null
                            inlineError = paymentFailedLabel
                        },
                        onCancel = { deliverResult(StripeCheckoutResult.Canceled) },
                    )
                } else {
                    CardEntryForm(
                        cardNumber = cardNumber,
                        rawDigits = rawDigits,
                        expiry = expiry,
                        cvc = cvc,
                        postalCode = postalCode,
                        nowYear = nowYear,
                        nowMonth = nowMonth,
                        submitting = submitting,
                        canSubmit = validSubmission != null,
                        payButtonLabel =
                            request.payButtonLabel.ifBlank {
                                stringResource(
                                    R.string.stripe_checkout_pay,
                                )
                            },
                        inlineError = inlineError,
                        onCardNumberChange = { updated ->
                            val formatted = StripeCheckoutFormValidation.formatCardNumber(updated.text)
                            cardNumber = TextFieldValue(formatted, TextRange(formatted.length))
                            inlineError = null
                        },
                        onExpiryChange = { updated ->
                            val formatted = StripeCheckoutFormValidation.formatExpiryInput(updated.text, expiry.text)
                            expiry = TextFieldValue(formatted, TextRange(formatted.length))
                            inlineError = null
                        },
                        onCvcChange = { updated ->
                            cvc = updated.filter { it in '0'..'9' }.take(MAX_CVC_DIGITS)
                            inlineError = null
                        },
                        onPostalCodeChange = { updated ->
                            postalCode = updated.take(MAX_POSTAL_CODE_CHARS)
                            inlineError = null
                        },
                        onSubmit = submitCard,
                        onCancel = { deliverResult(StripeCheckoutResult.Canceled) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetHeader(
    title: String,
    canClose: Boolean,
    onClose: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        IconButton(
            onClick = { if (canClose) onClose() },
            enabled = canClose,
        ) {
            IconClose()
        }
    }
}

@Composable
private fun CardEntryForm(
    cardNumber: TextFieldValue,
    rawDigits: String,
    expiry: TextFieldValue,
    cvc: String,
    postalCode: String,
    nowYear: Int,
    nowMonth: Int,
    submitting: Boolean,
    canSubmit: Boolean,
    payButtonLabel: String,
    inlineError: String?,
    onCardNumberChange: (TextFieldValue) -> Unit,
    onExpiryChange: (TextFieldValue) -> Unit,
    onCvcChange: (String) -> Unit,
    onPostalCodeChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
) {
    val numberInvalid =
        rawDigits.length >= MIN_LUHN_DISPLAY_DIGITS && !StripeCheckoutFormValidation.passesLuhn(rawDigits)
    val parsedExpiry = StripeCheckoutFormValidation.parseExpiry(expiry.text)
    val expiryDigits = expiry.text.filter { it in '0'..'9' }
    val expiryExpired =
        parsedExpiry != null &&
            StripeCheckoutFormValidation.isExpired(parsedExpiry.first, parsedExpiry.second, nowYear, nowMonth)
    val expiryMalformed = expiryDigits.length >= 4 && parsedExpiry == null
    val expiryErrorText =
        when {
            expiryExpired -> stringResource(R.string.stripe_checkout_card_expired)
            expiryMalformed -> stringResource(R.string.stripe_checkout_invalid_expiry)
            else -> null
        }
    val cvcInvalid = cvc.isNotEmpty() && !StripeCheckoutFormValidation.isValidCvc(cvc, rawDigits) && cvc.length >= 3

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.stripe_checkout_card_details),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = cardNumber,
            onValueChange = onCardNumberChange,
            label = { Text(stringResource(R.string.stripe_checkout_card_number)) },
            placeholder = { Text(stringResource(R.string.stripe_checkout_card_number_placeholder)) },
            supportingText =
                if (numberInvalid) {
                    { Text(stringResource(R.string.stripe_checkout_invalid_card_number)) }
                } else {
                    null
                },
            isError = numberInvalid,
            enabled = !submitting,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = expiry,
                onValueChange = onExpiryChange,
                label = { Text(stringResource(R.string.stripe_checkout_expiry)) },
                placeholder = { Text(stringResource(R.string.stripe_checkout_expiry_placeholder)) },
                supportingText = expiryErrorText?.let { msg -> { Text(msg) } },
                isError = expiryErrorText != null,
                enabled = !submitting,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = cvc,
                onValueChange = onCvcChange,
                label = { Text(stringResource(R.string.stripe_checkout_cvc)) },
                supportingText =
                    if (cvcInvalid) {
                        { Text(stringResource(R.string.stripe_checkout_invalid_cvc)) }
                    } else {
                        null
                    },
                isError = cvcInvalid,
                enabled = !submitting,
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Next,
                    ),
                modifier = Modifier.weight(1f),
            )
        }
        OutlinedTextField(
            value = postalCode,
            onValueChange = onPostalCodeChange,
            label = { Text(stringResource(R.string.stripe_checkout_postal_code)) },
            enabled = !submitting,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onSubmit() }),
            modifier = Modifier.fillMaxWidth(),
        )
        if (inlineError != null) {
            Text(
                text = inlineError,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Button(
            onClick = onSubmit,
            enabled = !submitting && canSubmit,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (submitting) stringResource(R.string.stripe_checkout_processing) else payButtonLabel)
        }
        TextButton(
            onClick = onCancel,
            enabled = !submitting,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.cancel))
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun RedirectChallengeContent(
    challenge: StripeCheckoutConfirmOutcome.RequiresRedirect,
    onReturnReached: () -> Unit,
    onSslFailure: () -> Unit,
    onCancel: () -> Unit,
) {
    val sheetBackgroundArgb = MaterialTheme.colorScheme.surfaceContainerLow.toArgb()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val latestOnReturn by rememberUpdatedState(onReturnReached)
    val latestOnSslFailure by rememberUpdatedState(onSslFailure)
    val finished = remember(challenge) { AtomicBoolean(false) }
    val client =
        remember(challenge) {
            ThreeDsChallengeWebViewClient(
                returnUrl = challenge.returnUrl,
                onReturnReached = {
                    if (finished.compareAndSet(false, true)) {
                        mainHandler.post { latestOnReturn() }
                    }
                },
                onSslFailure = {
                    if (finished.compareAndSet(false, true)) {
                        mainHandler.post { latestOnSslFailure() }
                    }
                },
            )
        }
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.stripe_checkout_verify_card),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        AndroidView(
            modifier = Modifier.fillMaxWidth().height(CHALLENGE_WEBVIEW_HEIGHT),
            factory = { context ->
                WebView(context).apply {
                    layoutParams =
                        ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                    setBackgroundColor(sheetBackgroundArgb)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.setSupportMultipleWindows(false)
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.builtInZoomControls = false
                    settings.displayZoomControls = false
                    setOnTouchListener(ChallengeWebViewTouchListener)
                    webViewClient = client
                }
            },
            update = { webView ->
                webView.setBackgroundColor(sheetBackgroundArgb)
                if (webView.tag != challenge.redirectUrl) {
                    webView.tag = challenge.redirectUrl
                    webView.loadUrl(challenge.redirectUrl)
                }
            },
            onRelease = { webView ->
                webView.stopLoading()
                webView.clearHistory()
                webView.clearFormData()
                webView.clearCache(true)
                webView.destroy()
            },
        )
        TextButton(
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        ) {
            Text(stringResource(R.string.cancel))
        }
    }
}

private class ThreeDsChallengeWebViewClient(
    private val returnUrl: String,
    private val onReturnReached: () -> Unit,
    private val onSslFailure: () -> Unit,
) : WebViewClient() {
    override fun shouldOverrideUrlLoading(
        view: WebView?,
        request: WebResourceRequest?,
    ): Boolean {
        val req = request ?: return true
        if (!req.isForMainFrame) return false
        val target = req.url?.toString()
        if (StripeCheckoutFormValidation.matchesReturnUrl(target, returnUrl)) {
            onReturnReached()
            return true
        }
        return !StripeCheckoutFormValidation.isValidHttpsUrl(target)
    }

    override fun onPageStarted(
        view: WebView?,
        url: String?,
        favicon: Bitmap?,
    ) {
        if (StripeCheckoutFormValidation.matchesReturnUrl(url, returnUrl)) {
            view?.stopLoading()
            onReturnReached()
        }
    }

    override fun onReceivedSslError(
        view: WebView?,
        handler: SslErrorHandler?,
        error: SslError?,
    ) {
        Log.error(TAG, "3DS challenge SSL error: primary=${error?.primaryError}")
        handler?.cancel()
        onSslFailure()
    }
}

private object ChallengeWebViewTouchListener : View.OnTouchListener {
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(
        v: View,
        event: MotionEvent,
    ): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                v.parent?.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                v.parent?.requestDisallowInterceptTouchEvent(false)
        }
        return false
    }
}
