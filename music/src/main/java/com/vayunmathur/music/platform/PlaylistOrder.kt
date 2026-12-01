package com.vayunmathur.music.platform

import com.vayunmathur.music.data.Music

/**
 * The songs of one playlist, in the order its membership rows are stored.
 *
 * Membership order is playlist order: the assistant intent and the Wear
 * companion already play a playlist that way (`orderForPlayback` in
 * `intents/PlayIntent.kt`, `WearMusicSync`). Filtering the library list by
 * membership instead plays the same playlist in library (title) order, so
 * the phone screens and the car tree disagreed with those two about what
 * a playlist is. Every consumer that turns member ids into songs goes
 * through here.
 *
 * Ids no longer in the library are skipped, and a repeated id (a legacy
 * duplicate membership row) keeps only its first position.
 */
fun playlistSongsInOrder(songs: List<Music>, memberIds: List<Long>): List<Music> {
    val byId = songs.associateBy { it.id }
    return memberIds.distinct().mapNotNull { byId[it] }
}
