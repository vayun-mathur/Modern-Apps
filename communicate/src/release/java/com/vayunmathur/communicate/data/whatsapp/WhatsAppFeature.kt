package com.vayunmathur.communicate.data.whatsapp

/**
 * Single on/off gate for the experimental **WhatsApp primary client** feature.
 *
 * This is the `release` variant source: the dev-only WhatsApp line is not
 * compiled into release, so the gate is always off here and every
 * `if (WhatsAppFeature.enabled)` branch in shared code is dead.
 */
object WhatsAppFeature {
    val enabled: Boolean = false
}
