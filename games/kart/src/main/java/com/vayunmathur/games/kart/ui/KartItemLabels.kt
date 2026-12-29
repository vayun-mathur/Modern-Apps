package com.vayunmathur.games.kart.ui

import androidx.annotation.StringRes
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.data.KartItem

/** Pure mapping from every original Kado-universe [KartItem] to its English string resource id. */
@StringRes
internal fun itemStringRes(item: KartItem): Int =
    when (item) {
        KartItem.NONE -> R.string.item_none
        KartItem.TURBO_CELL -> R.string.item_mushroom
        KartItem.TRIPLE_TURBO -> R.string.item_triple_mushroom
        KartItem.OVERDRIVE_CORE -> R.string.item_golden_mushroom
        KartItem.BUMPER_DISC -> R.string.item_green_shell
        KartItem.TRIPLE_DISCS -> R.string.item_triple_green
        KartItem.SEEKER_DRONE -> R.string.item_red_shell
        KartItem.TRIPLE_SEEKERS -> R.string.item_triple_red
        KartItem.SKY_STRIKER -> R.string.item_blue_shell
        KartItem.SLIME_POD -> R.string.item_banana
        KartItem.TRIPLE_SLIME -> R.string.item_triple_banana
        KartItem.SPARK_MINE -> R.string.item_bomb
        KartItem.SHOCK_RING -> R.string.item_sonic_horn
        KartItem.EMP_PULSE -> R.string.item_lightning
        KartItem.ROCKET_POD -> R.string.item_bullet
        KartItem.SOLAR_PRISM -> R.string.item_star
        KartItem.KADO_TOKEN -> R.string.item_coin_pack
        KartItem.SOOT_CLOUD -> R.string.item_phantom
    }
