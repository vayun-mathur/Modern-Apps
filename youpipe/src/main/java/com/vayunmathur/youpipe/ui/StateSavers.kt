package com.vayunmathur.youpipe.ui

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.snapshots.SnapshotStateList

/** [Saver] for `Set<Long>` selection state across rotation and process death. */
internal val LongSetSaver: Saver<Set<Long>, Any> = listSaver<Set<Long>, Long>(
    save = { it.toList() },
    restore = { it.toSet() },
)

/** [Saver] for `SnapshotStateList<Long>` selection state across rotation and process death. */
internal val LongStateListSaver: Saver<SnapshotStateList<Long>, Any> =
    listSaver<SnapshotStateList<Long>, Long>(
        save = { it.toList() },
        restore = { restored -> mutableStateListOf<Long>().apply { addAll(restored) } },
    )
