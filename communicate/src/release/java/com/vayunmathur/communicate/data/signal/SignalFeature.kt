package com.vayunmathur.communicate.data.signal

/**
 * Single on/off gate for the experimental **Signal** primary client feature.
 *
 * This is the `release` variant source: the dev-only Signal line is not
 * compiled into release, so the gate is always off here.
 */
object SignalFeature {
    val enabled: Boolean = false
}
