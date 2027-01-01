package com.vayunmathur.wallet.data

import androidx.room3.Entity
import androidx.room3.PrimaryKey

/**
 * Stored sensitive identity document row in Room v3 (`IdentityDocument` table).
 *
 * Strictly excluded from watch sync (`WearWalletSync`) and external media storage:
 * typed fields live in [fieldsJson] as a serialized [com.vayunmathur.wallet.domain.IdentityFields]
 * subtype, and optional document photos live strictly under app-private `files/identity_photos/`.
 */
@Entity(tableName = "IdentityDocument")
data class IdentityDocument(
    @PrimaryKey val id: String,
    val type: String,
    val title: String,
    val subtitle: String,
    val fieldsJson: String,
    val frontPhotoFileName: String = "",
    val backPhotoFileName: String = "",
    val isPinned: Boolean = false,
    val notes: String = "",
    val createdAt: Long,
    val updatedAt: Long,
)
