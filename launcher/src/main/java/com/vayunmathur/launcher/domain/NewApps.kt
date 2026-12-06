package com.vayunmathur.launcher.domain

/** Pure seen-set diff behind GrapheneOS `pref_add_icon_to_home`. */
object NewApps {
    /** Activities in [current] that were not in the persisted [known] set, in current order. */
    fun unseen(known: Set<String>, current: List<String>): List<String> =
        current.filter { it !in known }.distinct()
}
