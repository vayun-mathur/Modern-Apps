package com.vayunmathur.communicate.data.rcs

/**
 * Single on/off gate for the experimental **RCS single-registration** line.
 *
 * This is the `release` variant source: the dev-only RCS line is not
 * compiled into release, so the gate is always off here.
 */
object RcsFeature {
    val enabled: Boolean = false
}
