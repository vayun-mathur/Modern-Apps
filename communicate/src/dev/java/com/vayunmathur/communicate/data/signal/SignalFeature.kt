package com.vayunmathur.communicate.data.signal

/**
 * Single on/off gate for the experimental **Signal** primary client feature.
 *
 * This is the `dev` variant source: the line is present, so the gate is
 * always on here. The `release` variant source of this same object has
 * `enabled = false`, and the dev-only Signal code is not compiled into
 * release at all.
 */
object SignalFeature {
    val enabled: Boolean = true
}
