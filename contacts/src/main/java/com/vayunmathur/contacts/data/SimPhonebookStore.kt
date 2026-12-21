package com.vayunmathur.contacts.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.SimPhonebookContract
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import androidx.core.net.toUri
import com.vayunmathur.contacts.domain.SimAdnCapabilities
import com.vayunmathur.contacts.domain.SimIdentity
import com.vayunmathur.contacts.domain.SimProfile
import com.vayunmathur.contacts.domain.SimRecord
import com.vayunmathur.library.log.Log

/** Outcome of a SIM/eSIM phonebook insert or update operation. */
sealed interface SimWriteResult {
    /** Write succeeded; [record] carries the authoritative post-write record (with slot when known). */
    data class Success(
        val record: SimRecord,
    ) : SimWriteResult

    /** Write was rejected or failed. */
    data object Failed : SimWriteResult
}

/** Parameters for updating an existing SIM/eSIM phonebook record. */
data class SimUpdateRequest(
    val old: SimRecord,
    val name: String,
    val number: String,
    val email: String? = null,
    val subscriptionId: Int? = null,
)

/**
 * Dual-backend SIM and eSIM phonebook store.
 *
 * Primary backend (API 31+): [SimPhonebookContract] (`ElementaryFiles` for per-subscription
 * physical SIM / eSIM `EF_ADN` capability probing, and slot-addressed `SimRecords` for reads,
 * inserts, in-place slot updates, and slot deletes).
 *
 * Delegates USIM email/ANR enrichment and legacy fallback to [LegacyIccAdnBackend].
 */
object SimPhonebookStore {
    private const val TAG = "SimPhonebookStore"
    internal const val LEGACY_ADN_BASE_URI = LegacyIccAdnBackend.BASE_URI
    private const val EF_ADN = SimPhonebookContract.ElementaryFiles.EF_ADN

    /**
     * True when the platform `SimPhonebookContract` provider is registered and reachable.
     * Broad catch is deliberate: OEM providers may throw undocumented RuntimeExceptions.
     */
    @Suppress("TooGenericExceptionCaught")
    fun isSimPhonebookAvailable(context: Context): Boolean =
        try {
            val client =
                context.contentResolver
                    .acquireUnstableContentProviderClient(SimPhonebookContract.AUTHORITY)
            if (client != null) {
                client.close()
                true
            } else {
                false
            }
        } catch (e: Exception) {
            Log.debug(TAG, "SimPhonebookContract probe failed", e)
            false
        }

    /** Returns the `SimPhonebookContract.SimRecords` collection URI for [subscriptionId]. */
    fun simRecordsUri(subscriptionId: Int): Uri = SimPhonebookContract.SimRecords.getContentUri(subscriptionId, EF_ADN)

    /**
     * Returns active subscription IDs (both physical SIMs and eSIMs).
     * Broad catch is deliberate: OEM telephony services throw undocumented RuntimeExceptions.
     */
    @Suppress("TooGenericExceptionCaught")
    fun getActiveSubscriptionIds(context: Context): List<Int> =
        try {
            val subMgr =
                context.getSystemService(SubscriptionManager::class.java)
                    ?: return emptyList()
            queryActiveSubscriptionInfos(subMgr)?.map { it.subscriptionId } ?: emptyList()
        } catch (e: Exception) {
            Log.status(TAG, "getActiveSubscriptionIds failed", e)
            emptyList()
        }

    /**
     * Queries all active physical SIM and eSIM profiles, including each subscription's
     * own phone number (API 33+ `SubscriptionManager.getPhoneNumber` with API 31-32
     * `SubscriptionInfo.number` fallback) and `ElementaryFiles` `EF_ADN` capabilities.
     *
     * Broad catch is deliberate: telephony and SimPhonebookContract throw OEM RuntimeExceptions.
     */
    @Suppress("TooGenericExceptionCaught")
    fun querySimProfiles(context: Context): List<SimProfile> =
        try {
            val subMgr =
                context.getSystemService(SubscriptionManager::class.java)
                    ?: return emptyList()
            val rawInfos = queryActiveSubscriptionInfos(subMgr) ?: return emptyList()
            val capabilities = queryAdnCapabilities(context)
            rawInfos.map { info -> buildSimProfile(subMgr, info, capabilities) }
        } catch (e: Exception) {
            Log.status(TAG, "querySimProfiles failed", e)
            emptyList()
        }

    /**
     * Reads all SIM/eSIM `EF_ADN` records across active subscriptions (or base legacy URI).
     * Broad catch is deliberate: OEM SIM providers throw undocumented RuntimeExceptions.
     */
    @Suppress("TooGenericExceptionCaught")
    fun listRecords(context: Context): List<SimRecord> {
        val collected = mutableListOf<SimRecord>()
        try {
            val subIds = getActiveSubscriptionIds(context)
            val simPhonebookUp = isSimPhonebookAvailable(context)
            if (subIds.isNotEmpty()) {
                for (subId in subIds) {
                    collected += listRecordsForSubscription(context, subId, simPhonebookUp)
                }
            } else {
                collected += LegacyIccAdnBackend.query(context, LEGACY_ADN_BASE_URI.toUri(), null)
            }
        } catch (e: Exception) {
            Log.status(TAG, "listRecords failed", e)
        }
        return SimIdentity.deduplicateRecords(collected)
    }

    /**
     * Inserts a new SIM/eSIM contact. Uses slot-addressed [SimPhonebookContract.SimRecords]
     * when available and no USIM email is present (capturing the assigned `RECORD_NUMBER`),
     * and `content://icc/adn` when storing a USIM email or falling back on legacy hosts.
     *
     * Broad catch is deliberate: OEM SIM providers throw undocumented RuntimeExceptions.
     */
    @Suppress("TooGenericExceptionCaught")
    fun insertRecord(
        context: Context,
        name: String,
        number: String,
        email: String? = null,
        subscriptionId: Int? = null,
    ): SimWriteResult {
        if (name.isBlank() && number.isBlank()) return SimWriteResult.Failed
        return try {
            val cleanEmail = SimIdentity.normalizeDelimited(email, ',')
            val targetSubId = subscriptionId ?: getActiveSubscriptionIds(context).firstOrNull()
            val simPhonebookUp = targetSubId != null && isSimPhonebookAvailable(context)
            if (cleanEmail == null && simPhonebookUp) {
                insertViaSimPhonebook(context, targetSubId, name, number)?.let { return it }
            }
            LegacyIccAdnBackend
                .insert(context, targetSubId, name, number, cleanEmail)
                ?.let { return it }
            if (cleanEmail != null && simPhonebookUp) {
                insertViaSimPhonebook(context, targetSubId, name, number)?.let { return it }
            }
            SimWriteResult.Failed
        } catch (e: Exception) {
            Log.error(TAG, "insertRecord failed", e)
            SimWriteResult.Failed
        }
    }

    /**
     * Updates an existing SIM/eSIM contact in place. Uses exact slot addressing via
     * [SimPhonebookContract.SimRecords.getItemUri] when the record has a slot number and
     * carries no USIM email/ANR changes; otherwise uses whole-record `content://icc/adn`
     * update with count-checked duplicate cleanup.
     *
     * Broad catch is deliberate: OEM SIM providers throw undocumented RuntimeExceptions.
     */
    @Suppress("TooGenericExceptionCaught")
    fun updateRecord(
        context: Context,
        request: SimUpdateRequest,
    ): SimWriteResult {
        if (request.name.isBlank() && request.number.isBlank()) return SimWriteResult.Failed
        return try {
            updateRecordInternal(context, request)
        } catch (e: Exception) {
            Log.error(TAG, "updateRecord failed", e)
            SimWriteResult.Failed
        }
    }

    private fun updateRecordInternal(
        context: Context,
        request: SimUpdateRequest,
    ): SimWriteResult {
        val old = request.old
        val cleanEmail = SimIdentity.normalizeDelimited(request.email, ',')
        val targetSubId = request.subscriptionId ?: old.subscriptionId
        val slotAvailable = targetSubId != null && old.hasSlotAddress && isSimPhonebookAvailable(context)
        val hasEmailOrAnr = hasEmailOrAnrFields(old, cleanEmail)

        if (slotAvailable && !hasEmailOrAnr) {
            updateViaSimPhonebook(context, targetSubId, old, request.name, request.number)
                ?.let { return it }
        }
        LegacyIccAdnBackend
            .updateWithCleanup(context, targetSubId, request, cleanEmail)
            ?.let { return it }
        if (slotAvailable) {
            updateViaSimPhonebook(context, targetSubId, old, request.name, request.number)
                ?.let { return it }
        }
        return SimWriteResult.Failed
    }

    private fun hasEmailOrAnrFields(
        old: SimRecord,
        cleanEmail: String?,
    ): Boolean = !old.emails.isNullOrEmpty() || cleanEmail != null || !old.anrs.isNullOrEmpty()

    /**
     * Deletes one SIM/eSIM record. Uses exact slot deletion via
     * [SimPhonebookContract.SimRecords.getItemUri] when a slot number is known, falling back
     * to [LegacyIccAdnBackend.delete].
     *
     * Broad catch is deliberate: OEM SIM providers throw undocumented RuntimeExceptions.
     */
    @Suppress("TooGenericExceptionCaught")
    fun deleteRecord(
        context: Context,
        record: SimRecord,
    ): Boolean =
        try {
            val subId = record.subscriptionId
            val slot = record.recordNumber?.takeIf { it > 0 }
            val useSlotDelete = slot != null && subId != null && isSimPhonebookAvailable(context)
            if (useSlotDelete && deleteViaSimPhonebook(context, subId, slot)) {
                true
            } else {
                LegacyIccAdnBackend.delete(context, record, getActiveSubscriptionIds(context))
            }
        } catch (e: Exception) {
            Log.error(TAG, "deleteRecord failed", e)
            false
        }

    /** Best-effort change broadcast to SIM and ContactsContract observers after a SIM write. */
    @Suppress("TooGenericExceptionCaught")
    internal fun notifySimChanged(
        context: Context,
        writtenUri: Uri,
        subId: Int?,
    ) {
        try {
            val resolver = context.contentResolver
            resolver.notifyChange(writtenUri, null)
            val base = LEGACY_ADN_BASE_URI.toUri()
            if (writtenUri != base) resolver.notifyChange(base, null)
            if (subId != null) {
                val modernUri = simRecordsUri(subId)
                if (writtenUri != modernUri) resolver.notifyChange(modernUri, null)
            }
            resolver.notifyChange(ContactsContract.Contacts.CONTENT_URI, null)
        } catch (e: Exception) {
            Log.debug(TAG, "notifySimChanged failed", e)
        }
    }

    // ---- Internal helpers ----

    @Suppress("TooGenericExceptionCaught")
    private fun queryActiveSubscriptionInfos(subMgr: SubscriptionManager): List<SubscriptionInfo>? =
        try {
            subMgr.activeSubscriptionInfoList
        } catch (e: SecurityException) {
            Log.status(TAG, "No permission for activeSubscriptionInfoList", e)
            null
        } catch (e: Exception) {
            Log.status(TAG, "Failed to query activeSubscriptionInfoList", e)
            null
        }

    private fun buildSimProfile(
        subMgr: SubscriptionManager,
        info: SubscriptionInfo,
        capabilities: Map<Int, SimAdnCapabilities>?,
    ): SimProfile {
        val subId = info.subscriptionId
        val slotIndex = runCatching { info.simSlotIndex }.getOrDefault(0)
        val displayName = runCatching { info.displayName?.toString() }.getOrNull()
        val carrierName = runCatching { info.carrierName?.toString() }.getOrNull()
        val isEmbedded = runCatching { info.isEmbedded }.getOrDefault(false)
        val phoneNumber = readOwnPhoneNumber(subMgr, info)
        val adnCaps =
            capabilities?.let { map ->
                map[subId] ?: SimAdnCapabilities(0, 0, 0, 0)
            }
        return SimProfile(
            subscriptionId = subId,
            slotIndex = slotIndex,
            displayName = displayName,
            carrierName = carrierName,
            phoneNumber = phoneNumber,
            isEmbedded = isEmbedded,
            adnCapabilities = adnCaps,
        )
    }

    @Suppress("TooGenericExceptionCaught", "DEPRECATION")
    internal fun readOwnPhoneNumber(
        subMgr: SubscriptionManager,
        info: SubscriptionInfo,
    ): String? {
        val modern =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                try {
                    subMgr.getPhoneNumber(info.subscriptionId).trim().takeIf { it.isNotEmpty() }
                } catch (e: SecurityException) {
                    Log.debug(TAG, "No permission for getPhoneNumber(${info.subscriptionId})", e)
                    null
                } catch (e: Exception) {
                    Log.debug(TAG, "getPhoneNumber(${info.subscriptionId}) failed", e)
                    null
                }
            } else {
                null
            }
        if (modern != null) return modern
        return try {
            info.number?.trim()?.takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            Log.debug(TAG, "SubscriptionInfo.number failed", e)
            null
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun queryAdnCapabilities(context: Context): Map<Int, SimAdnCapabilities>? {
        if (!isSimPhonebookAvailable(context)) return null
        return try {
            val cursor =
                context.contentResolver.query(
                    SimPhonebookContract.ElementaryFiles.CONTENT_URI,
                    ELEMENTARY_FILES_PROJECTION,
                    null,
                    null,
                    null,
                ) ?: return null
            cursor.use { readAdnCapabilitiesCursor(it) }
        } catch (e: Exception) {
            Log.status(TAG, "ElementaryFiles query failed", e)
            null
        }
    }

    private fun readAdnCapabilitiesCursor(cursor: Cursor): Map<Int, SimAdnCapabilities> {
        val subIdx = cursor.getColumnIndex(SimPhonebookContract.ElementaryFiles.SUBSCRIPTION_ID)
        val efIdx = cursor.getColumnIndex(SimPhonebookContract.ElementaryFiles.EF_TYPE)
        val maxIdx = cursor.getColumnIndex(SimPhonebookContract.ElementaryFiles.MAX_RECORDS)
        val countIdx = cursor.getColumnIndex(SimPhonebookContract.ElementaryFiles.RECORD_COUNT)
        val nameLenIdx = cursor.getColumnIndex(SimPhonebookContract.ElementaryFiles.NAME_MAX_LENGTH)
        val phoneLenIdx =
            cursor.getColumnIndex(SimPhonebookContract.ElementaryFiles.PHONE_NUMBER_MAX_LENGTH)
        if (subIdx == -1 || efIdx == -1 || maxIdx == -1) return emptyMap()

        val result = mutableMapOf<Int, SimAdnCapabilities>()
        while (cursor.moveToNext()) {
            if (cursor.getInt(efIdx) != EF_ADN) continue
            val subId = cursor.getInt(subIdx)
            result[subId] =
                SimAdnCapabilities(
                    maxRecords = cursor.getInt(maxIdx),
                    recordCount = if (countIdx != -1) cursor.getInt(countIdx) else 0,
                    nameMaxLength = if (nameLenIdx != -1) cursor.getInt(nameLenIdx) else 0,
                    phoneNumberMaxLength = if (phoneLenIdx != -1) cursor.getInt(phoneLenIdx) else 0,
                )
        }
        return result
    }

    private fun listRecordsForSubscription(
        context: Context,
        subId: Int,
        simPhonebookUp: Boolean,
    ): List<SimRecord> {
        val legacyUri = LegacyIccAdnBackend.uriFor(subId)
        if (simPhonebookUp) {
            val modern = querySimPhonebook(context, subId)
            if (modern != null) {
                val legacy = LegacyIccAdnBackend.query(context, legacyUri, subId)
                return LegacyIccAdnBackend.enrichWithExtras(modern, legacy)
            }
        }
        return LegacyIccAdnBackend.query(context, legacyUri, subId)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun querySimPhonebook(
        context: Context,
        subId: Int,
    ): List<SimRecord>? =
        try {
            val cursor =
                context.contentResolver.query(
                    simRecordsUri(subId),
                    SIM_RECORDS_PROJECTION,
                    null,
                    null,
                    null,
                ) ?: return null
            cursor.use { readSimRecordsCursor(it, subId) }
        } catch (e: Exception) {
            Log.status(TAG, "SimPhonebookContract query failed for subId=$subId", e)
            null
        }

    private fun readSimRecordsCursor(
        cursor: Cursor,
        subId: Int,
    ): List<SimRecord> {
        val recIdx = cursor.getColumnIndex(SimPhonebookContract.SimRecords.RECORD_NUMBER)
        val nameIdx = cursor.getColumnIndex(SimPhonebookContract.SimRecords.NAME)
        val phoneIdx = cursor.getColumnIndex(SimPhonebookContract.SimRecords.PHONE_NUMBER)
        val rows = mutableListOf<SimRecord>()
        while (cursor.moveToNext()) {
            val name = if (nameIdx != -1) cursor.getString(nameIdx)?.trim().orEmpty() else ""
            val number = if (phoneIdx != -1) cursor.getString(phoneIdx)?.trim().orEmpty() else ""
            if (name.isEmpty() && number.isEmpty()) continue
            val recordNum = if (recIdx != -1) cursor.getInt(recIdx).takeIf { it > 0 } else null
            rows +=
                SimRecord(
                    rawId = recordNum?.toLong() ?: -1L,
                    name = name,
                    number = number,
                    emails = null,
                    subscriptionId = subId,
                    anrs = null,
                    recordNumber = recordNum,
                )
        }
        return rows
    }

    @Suppress("TooGenericExceptionCaught")
    private fun insertViaSimPhonebook(
        context: Context,
        subId: Int,
        name: String,
        number: String,
    ): SimWriteResult.Success? =
        try {
            val uri = simRecordsUri(subId)
            val values =
                ContentValues().apply {
                    put(SimPhonebookContract.SimRecords.NAME, name)
                    put(SimPhonebookContract.SimRecords.PHONE_NUMBER, number)
                }
            val insertedUri = context.contentResolver.insert(uri, values) ?: return null
            val recordNumber = insertedUri.lastPathSegment?.toIntOrNull()?.takeIf { it > 0 }
            notifySimChanged(context, insertedUri, subId)
            SimWriteResult.Success(
                SimRecord(
                    rawId = recordNumber?.toLong() ?: -1L,
                    name = name,
                    number = number,
                    emails = null,
                    subscriptionId = subId,
                    recordNumber = recordNumber,
                ),
            )
        } catch (e: Exception) {
            Log.status(TAG, "SimPhonebookContract insert failed for subId=$subId", e)
            null
        }

    @Suppress("TooGenericExceptionCaught")
    private fun updateViaSimPhonebook(
        context: Context,
        subId: Int,
        old: SimRecord,
        name: String,
        number: String,
    ): SimWriteResult.Success? {
        val slot = old.recordNumber ?: return null
        return try {
            val itemUri = SimPhonebookContract.SimRecords.getItemUri(subId, EF_ADN, slot)
            val values =
                ContentValues().apply {
                    put(SimPhonebookContract.SimRecords.NAME, name)
                    put(SimPhonebookContract.SimRecords.PHONE_NUMBER, number)
                }
            if (context.contentResolver.update(itemUri, values, null, null) <= 0) return null
            notifySimChanged(context, itemUri, subId)
            SimWriteResult.Success(
                old.copy(
                    name = name,
                    number = number,
                    emails = null,
                    subscriptionId = subId,
                    recordNumber = slot,
                ),
            )
        } catch (e: Exception) {
            Log.status(TAG, "SimPhonebookContract update failed for subId=$subId slot=$slot", e)
            null
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun deleteViaSimPhonebook(
        context: Context,
        subId: Int,
        slot: Int,
    ): Boolean =
        try {
            val itemUri = SimPhonebookContract.SimRecords.getItemUri(subId, EF_ADN, slot)
            val deleted = context.contentResolver.delete(itemUri, null, null) > 0
            if (deleted) notifySimChanged(context, itemUri, subId)
            deleted
        } catch (e: Exception) {
            Log.status(TAG, "SimPhonebookContract delete failed for subId=$subId slot=$slot", e)
            false
        }

    private val ELEMENTARY_FILES_PROJECTION =
        arrayOf(
            SimPhonebookContract.ElementaryFiles.SUBSCRIPTION_ID,
            SimPhonebookContract.ElementaryFiles.EF_TYPE,
            SimPhonebookContract.ElementaryFiles.MAX_RECORDS,
            SimPhonebookContract.ElementaryFiles.RECORD_COUNT,
            SimPhonebookContract.ElementaryFiles.NAME_MAX_LENGTH,
            SimPhonebookContract.ElementaryFiles.PHONE_NUMBER_MAX_LENGTH,
        )

    private val SIM_RECORDS_PROJECTION =
        arrayOf(
            SimPhonebookContract.SimRecords.RECORD_NUMBER,
            SimPhonebookContract.SimRecords.NAME,
            SimPhonebookContract.SimRecords.PHONE_NUMBER,
        )
}
