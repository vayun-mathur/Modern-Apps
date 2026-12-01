package com.vayunmathur.games.solitaire.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.games.solitaire.domain.SolitaireDeals
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
class SolitaireProgressCodecTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun midGameKlondike(): SolitaireUiState {
        val dealt = SolitaireDeals.klondike(12345L, GameConfig())
        // One stock card drawn to the waste: a real mid-game position on the same seed.
        val mid = dealt.copy(
            stock = dealt.stock.drop(1),
            waste = dealt.waste + dealt.stock.first(),
            moveCount = 1,
            elapsedSeconds = 33,
        )
        return SolitaireUiState(
            gameMode = GameMode.KLONDIKE,
            klondike = mid,
            history = listOf(dealt),
        )
    }

    @Test
    fun midGameKlondikeRoundTripsThroughCodec() {
        val state = midGameKlondike()
        val decoded = SolitaireProgressCodec.decode(
            SolitaireProgressCodec.encode(state),
            GameMode.KLONDIKE,
        )
        assertEquals(state, decoded)
        assertEquals(12345L, decoded!!.klondike!!.seed)
        assertEquals(1, decoded.history.size)
    }

    @Test
    fun midGameFreeCellRoundTripsThroughCodec() {
        val dealt = SolitaireDeals.freeCell(777L)
        val mid = dealt.copy(
            tableauPiles = dealt.tableauPiles.mapIndexed { i, pile ->
                if (i == 0) pile.drop(1) else pile
            },
            freeCells = dealt.freeCells.mapIndexed { i, c ->
                if (i == 0) dealt.tableauPiles[0].first() else c
            },
            moveCount = 1,
            elapsedSeconds = 9,
        )
        val state = SolitaireUiState(
            gameMode = GameMode.FREECELL,
            freeCell = mid,
            history = listOf(dealt),
        )
        assertEquals(
            state,
            SolitaireProgressCodec.decode(SolitaireProgressCodec.encode(state), GameMode.FREECELL),
        )
    }

    @Test
    fun wrongModeAndCorruptJsonAreDropped() {
        val encoded = SolitaireProgressCodec.encode(midGameKlondike())
        assertNull(SolitaireProgressCodec.decode(encoded, GameMode.SPIDER))
        assertNull(SolitaireProgressCodec.decode("not json", GameMode.KLONDIKE))
        assertNull(SolitaireProgressCodec.decode("""{"v":2}""", GameMode.KLONDIKE))
    }

    @Test
    fun savedKlondikeWithDuplicatedCardIsDropped() {
        // Still 52 cards in total, but the stock's first card is duplicated
        // onto the first tableau column and that column's own card is gone:
        // no legal single-deck game can contain this position, and the
        // missing card can make the restored game unwinnable.
        val dealt = SolitaireDeals.klondike(12345L, GameConfig())
        val duplicated = dealt.stock.first()
        val corrupted = dealt.copy(
            tableauPiles = dealt.tableauPiles.mapIndexed { i, pile ->
                if (i == 0) pile.copy(faceUp = listOf(duplicated)) else pile
            },
        )
        val state = SolitaireUiState(gameMode = GameMode.KLONDIKE, klondike = corrupted)
        assertNull(
            SolitaireProgressCodec.decode(SolitaireProgressCodec.encode(state), GameMode.KLONDIKE),
        )
    }

    @Test
    fun savedFreeCellWithDuplicatedCardIsDropped() {
        val dealt = SolitaireDeals.freeCell(777L)
        val duplicated = dealt.tableauPiles[1].first()
        val corrupted = dealt.copy(
            tableauPiles = dealt.tableauPiles.mapIndexed { i, pile ->
                if (i == 0) listOf(duplicated) + pile.drop(1) else pile
            },
        )
        val state = SolitaireUiState(gameMode = GameMode.FREECELL, freeCell = corrupted)
        assertNull(
            SolitaireProgressCodec.decode(SolitaireProgressCodec.encode(state), GameMode.FREECELL),
        )
    }

    @Test
    fun savedPyramidWithDuplicatedCardIsDropped() {
        // Removed pairs legitimately shrink the remaining card count, but
        // the cards that remain still come from one deck: no duplicates.
        val dealt = SolitaireDeals.pyramid(4242L, GameConfig())
        val duplicated = dealt.pyramid[0][0]!!
        val corrupted = dealt.copy(stock = listOf(duplicated) + dealt.stock.drop(1))
        val state = SolitaireUiState(gameMode = GameMode.PYRAMID, pyramid = corrupted)
        assertNull(
            SolitaireProgressCodec.decode(SolitaireProgressCodec.encode(state), GameMode.PYRAMID),
        )
    }

    @Test
    fun savedSpiderWithTooManyCopiesOfACardIsDropped() {
        // A four-suit Spider deck holds exactly two copies of each card;
        // a third copy of the second column's top card cannot be in play.
        val dealt = SolitaireDeals.spider(99L, GameConfig(spiderSuits = 4))
        val duplicated = dealt.tableauPiles[1].faceUp.first()
        val corrupted = dealt.copy(
            tableauPiles = dealt.tableauPiles.mapIndexed { i, pile ->
                if (i == 0) pile.copy(faceUp = listOf(duplicated)) else pile
            },
        )
        val state = SolitaireUiState(gameMode = GameMode.SPIDER, spider = corrupted)
        assertNull(
            SolitaireProgressCodec.decode(SolitaireProgressCodec.encode(state), GameMode.SPIDER),
        )
    }

    @Test
    fun midGameRoundTripsThroughStore() {
        val store = InProgressGame(app)
        store.clear(GameMode.KLONDIKE)
        val state = midGameKlondike()
        store.save(state)
        assertEquals(state, assertNotNull(InProgressGame(app).load(GameMode.KLONDIKE)))
        assertNull(store.load(GameMode.FREECELL))
        store.clear(GameMode.KLONDIKE)
        assertNull(store.load(GameMode.KLONDIKE))
    }
}
