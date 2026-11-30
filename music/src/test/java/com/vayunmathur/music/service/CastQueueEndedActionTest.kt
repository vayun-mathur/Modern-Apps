package com.vayunmathur.music.service

import androidx.media3.common.Player
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pins what a finished track on the television does to the phone's queue.
 *
 * The television plays single resources and knows nothing of repeat, so the phone's
 * repeat mode has to be honoured where the `ended` snapshot is acted on. Before this
 * was decided explicitly, [CastQueue] advanced (or stopped at the end) whatever the
 * mode: with repeat-one set, a cast track played once and the queue moved on - or, on
 * the last track, simply stayed ended - while the same queue repeated correctly on
 * the phone itself.
 *
 * `hasNext` here is `Player.hasNextMediaItem`, whose navigation semantics wrap at
 * the end under repeat-all and disregard repeat-one; the cases below are stated in
 * those terms, which is why repeat-all at the last track arrives as `hasNext = true`.
 */
class CastQueueEndedActionTest {

    @Test
    fun `repeat one replays the finished track instead of advancing`() {
        assertEquals(
            CastQueue.EndedAction.REPLAY,
            CastQueue.endedAction(Player.REPEAT_MODE_ONE, hasNext = true),
        )
    }

    @Test
    fun `repeat one replays the last track instead of stopping`() {
        assertEquals(
            CastQueue.EndedAction.REPLAY,
            CastQueue.endedAction(Player.REPEAT_MODE_ONE, hasNext = false),
        )
    }

    @Test
    fun `repeat off advances while there is a next track`() {
        assertEquals(
            CastQueue.EndedAction.ADVANCE,
            CastQueue.endedAction(Player.REPEAT_MODE_OFF, hasNext = true),
        )
    }

    @Test
    fun `repeat off stops at the end of the queue`() {
        assertEquals(
            CastQueue.EndedAction.STOP,
            CastQueue.endedAction(Player.REPEAT_MODE_OFF, hasNext = false),
        )
    }

    @Test
    fun `repeat all advances, including the wrap at the end of the queue`() {
        assertEquals(
            CastQueue.EndedAction.ADVANCE,
            CastQueue.endedAction(Player.REPEAT_MODE_ALL, hasNext = true),
        )
    }

    @Test
    fun `an unknown repeat mode behaves as off`() {
        assertEquals(
            CastQueue.EndedAction.ADVANCE,
            CastQueue.endedAction(repeatMode = 99, hasNext = true),
        )
        assertEquals(
            CastQueue.EndedAction.STOP,
            CastQueue.endedAction(repeatMode = 99, hasNext = false),
        )
    }
}
