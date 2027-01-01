package com.vayunmathur.library.util

/** A database entity identified by a numeric primary key. */
interface DatabaseItem {
    val id: Long
}

/** A [DatabaseItem] with a sortable position that can be rewritten on reorder. */
interface ReorderableDatabaseItem<T : ReorderableDatabaseItem<T>> : DatabaseItem {
    val position: Double

    fun withPosition(position: Double): T
}
