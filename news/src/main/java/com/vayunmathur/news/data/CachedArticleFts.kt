package com.vayunmathur.news.data

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Fts4
import androidx.room3.FtsOptions
import androidx.room3.PrimaryKey

/**
 * Full-text index over [CachedArticle.title] and [CachedArticle.keywords],
 * backed by [CachedArticle] as its content table (unicode61, diacritics
 * removed) so on-device search avoids full-table `LIKE` scans over the
 * uncapped article corpus.
 */
@Fts4(
    tokenizer = FtsOptions.TOKENIZER_UNICODE61,
    tokenizerArgs = ["remove_diacritics=1"],
    contentEntity = CachedArticle::class,
)
@Entity(tableName = "CachedArticleFts")
data class CachedArticleFts(
    @PrimaryKey
    @ColumnInfo(name = "rowid")
    var rowid: Long = 0,
    val title: String = "",
    val keywords: String = "",
)
