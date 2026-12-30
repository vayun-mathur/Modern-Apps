package com.vayunmathur.library.ui

import java.net.URI
import java.net.URISyntaxException

/** Outcome reported by [StripeCheckoutSheet] and [rememberStripeCheckout]. */
sealed interface StripeCheckoutResult {
    /** PaymentIntent confirmed (`succeeded`, `requires_capture`, or `processing`). */
    data object Completed : StripeCheckoutResult

    /** User dismissed or canceled the checkout sheet before payment completed. */
    data object Canceled : StripeCheckoutResult

    /** Stripe.js failed to load or declined/failed confirmation with a user-facing [message]. */
    data class Failed(
        val message: String,
    ) : StripeCheckoutResult
}

/**
 * Input parameters for a single Stripe.js v3 PaymentIntent confirmation.
 * Redacts [clientSecret] in [toString] so secrets never leak into logs.
 */
data class StripeCheckoutRequest(
    val clientSecret: String,
    val publishableKey: String,
    val merchantDisplayName: String,
    val payButtonLabel: String = "",
) {
    override fun toString(): String =
        "StripeCheckoutRequest(clientSecret=[REDACTED], publishableKey=${publishableKey.take(12)}…, " +
            "merchantDisplayName=$merchantDisplayName, payButtonLabel=$payButtonLabel)"
}

/** Material 3 palette colors passed into the Stripe.js checkout HTML document. */
internal data class StripeCheckoutTheme(
    val surfaceHex: String,
    val surfaceVariantHex: String,
    val onSurfaceHex: String,
    val onSurfaceVariantHex: String,
    val primaryHex: String,
    val onPrimaryHex: String,
    val outlineHex: String,
    val errorHex: String,
    val isDark: Boolean,
)

/** Localized labels rendered inside the Stripe.js checkout HTML document. */
internal data class StripeCheckoutLabels(
    val cardDetailsLabel: String,
    val payButtonLabel: String,
    val processingLabel: String,
    val loadingLabel: String,
    val loadFailedLabel: String,
    val paymentFailedLabel: String,
)

/**
 * Pure document builder and input/bridge validator for [StripeCheckoutSheet].
 *
 * Hosts Stripe's official `https://js.stripe.com/v3/` Card Element on a synthetic
 * HTTPS origin so raw card details stay inside Stripe's hosted iframe (PCI SAQ A)
 * and 3DS2 / SCA challenges run natively in-page.
 */
object StripeCheckoutDocument {
    internal const val SYNTHETIC_HOST = "checkout.maproj.org"
    internal const val BASE_URL = "https://$SYNTHETIC_HOST/"
    internal const val BRIDGE_NAME = "StripeCheckoutBridge"
    internal const val STRIPE_JS_HOST = "js.stripe.com"

    private const val MAX_ERROR_MESSAGE_CHARS = 240
    private val PUBLISHABLE_KEY_REGEX = Regex("^pk_(?:live|test)_[A-Za-z0-9_]+$")
    private val CLIENT_SECRET_REGEX = Regex("^pi_[A-Za-z0-9]+_secret_[A-Za-z0-9]+$")

    /**
     * Strict validation for Stripe checkout credentials before opening a WebView.
     * Prevents malformed or injection-bearing values from ever entering the document.
     */
    fun isValidRequest(
        clientSecret: String,
        publishableKey: String,
    ): Boolean = CLIENT_SECRET_REGEX.matches(clientSecret) && PUBLISHABLE_KEY_REGEX.matches(publishableKey)

    /**
     * Only the synthetic document URL itself may load in the WebView's main frame;
     * every other top-level navigation is blocked so untrusted pages can never reach
     * the JS bridge. Cross-origin subframes (Stripe Elements + 3DS2 ACS challenges)
     * are unaffected because they do not navigate the main frame.
     */
    fun isAllowedMainFrameNavigation(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val uri =
            try {
                URI(url)
            } catch (_: URISyntaxException) {
                return false
            }
        return uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals(SYNTHETIC_HOST, ignoreCase = true)
    }

    /** Maps a JS bridge result payload to a bounded [StripeCheckoutResult]. */
    fun parseBridgeOutcome(
        status: String?,
        errorMessage: String?,
        fallbackError: String,
    ): StripeCheckoutResult =
        when (status) {
            "succeeded" -> StripeCheckoutResult.Completed
            "canceled" -> StripeCheckoutResult.Canceled
            "failed" -> StripeCheckoutResult.Failed(sanitizeMessage(errorMessage, fallbackError))
            else -> StripeCheckoutResult.Failed(fallbackError)
        }

    internal fun build(
        request: StripeCheckoutRequest,
        theme: StripeCheckoutTheme,
        labels: StripeCheckoutLabels,
    ): String {
        require(isValidRequest(request.clientSecret, request.publishableKey)) {
            "Invalid Stripe checkout request"
        }
        val effectivePayLabel = request.payButtonLabel.ifBlank { labels.payButtonLabel }
        val colorScheme = if (theme.isDark) "dark" else "light"
        return buildString {
            append("<!DOCTYPE html>\n<html lang=\"en\"><head>\n")
            append("<meta charset=\"utf-8\">\n")
            append(
                "<meta name=\"viewport\" " +
                    "content=\"width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no\">\n",
            )
            append("<meta http-equiv=\"Content-Security-Policy\" content=\"")
            append("default-src 'none'; ")
            append("script-src 'unsafe-inline' https://js.stripe.com https://m.stripe.network; ")
            append("frame-src https:; ")
            append(
                "connect-src https://api.stripe.com https://m.stripe.network " +
                    "https://m.stripe.com https://r.stripe.com https://errors.stripe.com; ",
            )
            append("style-src 'unsafe-inline'; ")
            append("img-src https: data:;\">\n")
            append("<style>\n")
            append(":root { color-scheme: ").append(colorScheme).append("; }\n")
            append("* { box-sizing: border-box; }\n")
            append("html, body { margin: 0; padding: 0; width: 100%; background: ")
            append(theme.surfaceHex).append("; color: ").append(theme.onSurfaceHex)
            append("; font-family: system-ui, -apple-system, Roboto, sans-serif; }\n")
            append(".container { padding: 8px 16px 24px 16px; }\n")
            append(".field-label { font-size: 13px; font-weight: 500; color: ")
            append(theme.onSurfaceVariantHex).append("; margin: 0 0 8px 0; }\n")
            append("#card-wrapper { background: ").append(theme.surfaceVariantHex)
            append("; border: 1px solid ").append(theme.outlineHex)
            append("; border-radius: 12px; padding: 14px 12px; min-height: 52px; }\n")
            append("#loading-hint { font-size: 14px; color: ").append(theme.onSurfaceVariantHex)
            append("; margin: 0; }\n")
            append("#error-message { min-height: 20px; margin: 10px 0 0 0; font-size: 13px; color: ")
            append(theme.errorHex).append("; }\n")
            append("#pay-button { width: 100%; margin-top: 16px; min-height: 48px; padding: 12px 16px; ")
            append("border: none; border-radius: 24px; font-size: 15px; font-weight: 600; ")
            append("background: ").append(theme.primaryHex).append("; color: ").append(theme.onPrimaryHex)
            append("; cursor: pointer; }\n")
            append("#pay-button:disabled { opacity: 0.45; cursor: default; }\n")
            append("</style>\n</head><body>\n")
            append("<div class=\"container\">\n")
            append("<form id=\"payment-form\">\n")
            append("<p class=\"field-label\">").append(escapeHtml(labels.cardDetailsLabel)).append("</p>\n")
            append("<div id=\"card-wrapper\">\n")
            append("<p id=\"loading-hint\">").append(escapeHtml(labels.loadingLabel)).append("</p>\n")
            append("<div id=\"card-element\"></div>\n")
            append("</div>\n")
            append("<div id=\"error-message\" role=\"alert\" aria-live=\"polite\"></div>\n")
            append("<button id=\"pay-button\" type=\"submit\" disabled>")
            append(escapeHtml(effectivePayLabel))
            append("</button>\n")
            append("</form>\n</div>\n")
            append("<script src=\"https://js.stripe.com/v3/\" onerror=\"window.__stripeLoadFailed=true\"></script>\n")
            append("<script>\n(function() {\n")
            append("  var PK = ").append(jsonString(request.publishableKey)).append(";\n")
            append("  var SECRET = ").append(jsonString(request.clientSecret)).append(";\n")
            append("  var PAY_LABEL = ").append(jsonString(effectivePayLabel)).append(";\n")
            append("  var PROCESSING_LABEL = ").append(jsonString(labels.processingLabel)).append(";\n")
            append("  var LOAD_FAILED_LABEL = ").append(jsonString(labels.loadFailedLabel)).append(";\n")
            append("  var PAYMENT_FAILED_LABEL = ").append(jsonString(labels.paymentFailedLabel)).append(";\n")
            append("  var TEXT_COLOR = ").append(jsonString(theme.onSurfaceHex)).append(";\n")
            append("  var HINT_COLOR = ").append(jsonString(theme.onSurfaceVariantHex)).append(";\n")
            append("  var ERROR_COLOR = ").append(jsonString(theme.errorHex)).append(";\n")
            append("  var form = document.getElementById('payment-form');\n")
            append("  var payBtn = document.getElementById('pay-button');\n")
            append("  var errorEl = document.getElementById('error-message');\n")
            append("  var loadingHint = document.getElementById('loading-hint');\n")
            append("  var cardComplete = false;\n")
            append("  var submitting = false;\n")
            append("  function notify(status, msg) {\n")
            append("    if (window.").append(BRIDGE_NAME).append(") {\n")
            append("      window.").append(BRIDGE_NAME).append(".onResult(status, msg || '');\n")
            append("    }\n")
            append("  }\n")
            append("  function setSubmitting(busy) {\n")
            append("    submitting = busy;\n")
            append("    payBtn.disabled = busy || !cardComplete;\n")
            append("    payBtn.textContent = busy ? PROCESSING_LABEL : PAY_LABEL;\n")
            append("    if (window.").append(BRIDGE_NAME).append(") {\n")
            append("      window.").append(BRIDGE_NAME).append(".onSubmitting(busy);\n")
            append("    }\n")
            append("  }\n")
            append("  if (window.__stripeLoadFailed || typeof window.Stripe !== 'function') {\n")
            append("    if (loadingHint) loadingHint.style.display = 'none';\n")
            append("    errorEl.textContent = LOAD_FAILED_LABEL;\n")
            append("    notify('failed', LOAD_FAILED_LABEL);\n")
            append("    return;\n")
            append("  }\n")
            append("  var stripe = window.Stripe(PK);\n")
            append("  var elements = stripe.elements();\n")
            append("  var card = elements.create('card', {\n")
            append("    hidePostalCode: false,\n")
            append("    style: {\n")
            append("      base: {\n")
            append("        color: TEXT_COLOR,\n")
            append("        fontFamily: 'system-ui, -apple-system, Roboto, sans-serif',\n")
            append("        fontSize: '16px',\n")
            append("        iconColor: HINT_COLOR,\n")
            append("        '::placeholder': { color: HINT_COLOR }\n")
            append("      },\n")
            append("      invalid: { color: ERROR_COLOR, iconColor: ERROR_COLOR }\n")
            append("    }\n")
            append("  });\n")
            append("  card.on('ready', function() {\n")
            append("    if (loadingHint) loadingHint.style.display = 'none';\n")
            append("  });\n")
            append("  card.on('change', function(event) {\n")
            append("    cardComplete = !!(event && event.complete);\n")
            append(
                "    errorEl.textContent = " +
                    "(event && event.error && event.error.message) ? event.error.message : '';\n",
            )
            append("    if (!submitting) payBtn.disabled = !cardComplete;\n")
            append("  });\n")
            append("  card.mount('#card-element');\n")
            append("  form.addEventListener('submit', function(ev) {\n")
            append("    ev.preventDefault();\n")
            append("    if (submitting || !cardComplete) return;\n")
            append("    errorEl.textContent = '';\n")
            append("    setSubmitting(true);\n")
            append("    stripe.confirmCardPayment(SECRET, { payment_method: { card: card } })\n")
            append("      .then(function(result) {\n")
            append("        if (result && result.error) {\n")
            append("          setSubmitting(false);\n")
            append("          errorEl.textContent = result.error.message || PAYMENT_FAILED_LABEL;\n")
            append("        } else if (result && result.paymentIntent) {\n")
            append("          var st = result.paymentIntent.status;\n")
            append("          if (st === 'succeeded' || st === 'requires_capture' || st === 'processing') {\n")
            append("            notify('succeeded', '');\n")
            append("          } else {\n")
            append("            setSubmitting(false);\n")
            append("            errorEl.textContent = PAYMENT_FAILED_LABEL;\n")
            append("          }\n")
            append("        } else {\n")
            append("          setSubmitting(false);\n")
            append("          errorEl.textContent = PAYMENT_FAILED_LABEL;\n")
            append("        }\n")
            append("      })\n")
            append("      .catch(function(err) {\n")
            append("        setSubmitting(false);\n")
            append("        errorEl.textContent = (err && err.message) ? err.message : PAYMENT_FAILED_LABEL;\n")
            append("      });\n")
            append("  });\n")
            append("})();\n</script>\n</body></html>")
        }
    }

    private fun sanitizeMessage(
        raw: String?,
        fallback: String,
    ): String {
        val cleaned =
            raw
                ?.filter { !it.isISOControl() }
                ?.trim()
                ?.take(MAX_ERROR_MESSAGE_CHARS)
        return cleaned?.takeIf { it.isNotEmpty() } ?: fallback
    }

    private fun escapeHtml(text: String): String =
        buildString(text.length) {
            for (ch in text) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&#39;")
                    else -> append(ch)
                }
            }
        }

    private fun jsonString(text: String): String =
        buildString(text.length + 2) {
            append('"')
            for (ch in text) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    '<' -> append("\\u003c")
                    '>' -> append("\\u003e")
                    '&' -> append("\\u0026")
                    '\u2028' -> append("\\u2028")
                    '\u2029' -> append("\\u2029")
                    else -> append(ch)
                }
            }
            append('"')
        }
}
