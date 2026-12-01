package com.vayunmathur.communicate.data.rcs

/**
 * Single on/off gate for the experimental **RCS single-registration** line.
 *
 * This is the `dev` variant source: the line is present, so the gate is
 * always on here. The `release` variant source of this same object has
 * `enabled = false`, and the dev-only RCS code is not compiled into
 * release at all.
 */
object RcsFeature {
    val enabled: Boolean = true
}
