
package com.vayunmathur.wallet.data

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * Stored pass row. [id] is `passTypeIdentifier:serialNumber`, so the serial +
 * pass-type pair is unique; re-importing the same pass replaces its row.
 * Field lists and the barcode are stored as JSON text (see WalletRepository).
 */
@Entity(indices = [Index(value = ["serialNumber", "passTypeIdentifier"], unique = true)])
data class Pass(
    @PrimaryKey val id: String,
    val serialNumber: String,
    val passTypeIdentifier: String,
    val kind: String,
    val organizationName: String,
    val description: String,
    val logoText: String,
    val fileName: String,
    val importedAt: Long,
    val trust: String,
    val relevantDate: String,
    val expirationDate: String,
    val backgroundColor: String,
    val foregroundColor: String,
    val primaryFieldsJson: String,
    val secondaryFieldsJson: String,
    val auxiliaryFieldsJson: String,
    val backFieldsJson: String,
    val barcodeFormat: String,
    val barcodeMessage: String,
)
