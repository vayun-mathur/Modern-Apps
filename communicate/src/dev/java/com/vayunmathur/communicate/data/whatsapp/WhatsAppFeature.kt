package com.vayunmathur.communicate.data.whatsapp

/**
 * Single on/off gate for the experimental **WhatsApp primary client** feature.
 *
 * This is the `dev` variant source: the line is present, so the gate is
 * always on here. The `release` variant source of this same object has
 * `enabled = false`, and the dev-only WhatsApp code is not compiled into
 * release at all, so the release variant never registers, connects, or
 * exposes WhatsApp UI/lines.
 *
 * WhatsApp is an unofficial primary-client reimplementation and carries real ToS/ban risk (a live
 * test number was banned with `violation_type:15`), so it must not ship in the release variant.
 */
object WhatsAppFeature {
    val enabled: Boolean = true
}
