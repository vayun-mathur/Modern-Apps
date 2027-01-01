package com.vayunmathur.wallet.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.room.RoomRepository
import com.vayunmathur.wallet.domain.FlightStatusParser
import com.vayunmathur.wallet.domain.LiveFlightStatus
import com.vayunmathur.wallet.domain.PassBarcode
import com.vayunmathur.wallet.domain.PassField
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Single owner of the wallet Room database. */
open class WalletRepository internal constructor(
    context: Context,
) : RoomRepository<WalletDatabase>(
        context = context,
        dbClass = WalletDatabase::class,
        dbName = DB_NAME,
        migrations = WalletDatabase.migrations,
    ) {
    private val dao: PassDao get() = db.passDao()
    private val identityDao: IdentityDocumentDao get() = db.identityDocumentDao()
    private val json = Json { ignoreUnknownKeys = true }
    private val fieldListSerializer = ListSerializer(PassField.serializer())

    open fun observePasses(): Flow<List<Pass>> = dao.observeAll()

    open fun observePass(id: String): Flow<Pass?> = dao.observeById(id)

    open suspend fun getPass(id: String): Pass? = dao.byId(id)

    open suspend fun getPasses(): List<Pass> = dao.all()

    open suspend fun upsertPass(pass: Pass) = dao.upsert(pass)

    open suspend fun setPinned(
        id: String,
        pinned: Boolean,
    ) = dao.setPinned(id, pinned)

    open suspend fun updateNotes(
        id: String,
        notes: String,
    ) = dao.updateNotes(id, notes)

    open suspend fun updateFlightStatus(
        id: String,
        status: LiveFlightStatus,
    ) = dao.updateFlightStatus(id, FlightStatusParser.encode(status))

    open suspend fun deletePass(id: String) = dao.deleteById(id)

    open fun observeIdentityDocuments(): Flow<List<IdentityDocument>> = identityDao.observeAll()

    open fun observeIdentityDocument(id: String): Flow<IdentityDocument?> = identityDao.observeById(id)

    open suspend fun getIdentityDocument(id: String): IdentityDocument? = identityDao.byId(id)

    open suspend fun getIdentityDocuments(): List<IdentityDocument> = identityDao.all()

    open suspend fun upsertIdentityDocument(document: IdentityDocument) = identityDao.upsert(document)

    open suspend fun setIdentityPinned(
        id: String,
        pinned: Boolean,
        updatedAt: Long,
    ) = identityDao.setPinned(id, pinned, updatedAt)

    open suspend fun deleteIdentityDocument(id: String) = identityDao.deleteById(id)

    fun encodeFields(fields: List<PassField>): String = json.encodeToString(fieldListSerializer, fields)

    fun decodeFields(text: String): List<PassField> {
        if (text.isBlank()) return emptyList()
        return runCatching { json.decodeFromString(fieldListSerializer, text) }
            .onFailure { Log.status(TAG, "failed decoding pass fields JSON", it) }
            .getOrDefault(emptyList())
    }

    fun decodeFlightStatus(text: String): LiveFlightStatus? = FlightStatusParser.decode(text)

    fun encodeBarcode(barcode: PassBarcode?): Pair<String, String> =
        (barcode?.format.orEmpty()) to (barcode?.message.orEmpty())

    /** Process-wide [WalletRepository] singleton accessor. */
    companion object {
        private const val TAG = "WalletRepository"

        @Volatile private var instance: WalletRepository? = null

        fun get(context: Context): WalletRepository =
            instance ?: synchronized(this) {
                instance ?: WalletRepository(context).also { instance = it }
            }
    }
}
