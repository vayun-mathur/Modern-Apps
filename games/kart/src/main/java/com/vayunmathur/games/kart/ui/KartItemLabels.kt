package com.vayunmathur.games.kart.ui

import androidx.annotation.StringRes
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.data.KartItem

/** Pure mapping from every clean-room [KartItem] to its English string resource id. */
@StringRes
internal fun itemStringRes(item: KartItem): Int =
    when (item) {
        KartItem.NONE -> R.string.item_none
        KartItem.MUSHROOM -> R.string.item_mushroom
        KartItem.TRIPLE_MUSHROOM -> R.string.item_triple_mushroom
        KartItem.GOLDEN_MUSHROOM -> R.string.item_golden_mushroom
        KartItem.GREEN_SHELL -> R.string.item_green_shell
        KartItem.TRIPLE_GREEN -> R.string.item_triple_green
        KartItem.RED_SHELL -> R.string.item_red_shell
        KartItem.TRIPLE_RED -> R.string.item_triple_red
        KartItem.BLUE_SHELL -> R.string.item_blue_shell
        KartItem.BANANA -> R.string.item_banana
        KartItem.TRIPLE_BANANA -> R.string.item_triple_banana
        KartItem.BOMB -> R.string.item_bomb
        KartItem.SONIC_HORN -> R.string.item_sonic_horn
        KartItem.LIGHTNING -> R.string.item_lightning
        KartItem.BULLET -> R.string.item_bullet
        KartItem.STAR -> R.string.item_star
        KartItem.COIN_PACK -> R.string.item_coin_pack
        KartItem.PHANTOM -> R.string.item_phantom
    }
