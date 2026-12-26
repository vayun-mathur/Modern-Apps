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
import com.vayunmathur.contacts.domain.SimAdnPolicy
import com.vayunmathur.contacts.domain.SimIdentity
import com.vayunmathur.contacts.domain.SimIdentity.trimEfPadding
import com.vayunmathur.contacts.domain.SimProfile
import com.vayunmathur.contacts.domain.SimRecord
import com.vayunmathur.contacts.domain.SimWriteFailureReason
import com.vayunmathur.library.log.Log

/** Outcome of a SIM/eSIM phonebook insert or update operation. */
sealed interface SimWriteResult {
    /**
     * Write succeeded; [record] carries the authoritative post-write record (with slot when known).
     * [emailDropped] is true when the SIM/host did not support storing the requested USIM email
     * and fell back to storing name + phone number only.
     */
    data class Success(
        val record: SimRecord,
        val emailDropped: Boolean = false,
    ) : SimWriteResult

    /** Write was rejected or failed for [reason]. */
    data class Failed(
        val reason: SimWriteFailureReason = SimWriteFailureReason.UNKNOWN,
    ) : SimWriteResult
}

/** Outcome of reading SIM/eSIM `EF_ADN` rows, separating genuine empty cards from provider errors. */
internal sealed interface SimListResult {
    data class Loaded(
        val records: List<SimRecord>,
    ) : SimListResult

    data object Failed : SimListResult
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
    fun listRecords(context: Context): List<SimRecord> =
        when (val result = listRecordsWithStatus(context)) {
            is SimListResult.Loaded -> result.records
            SimListResult.Failed -> emptyList()
        }

    /**
     * Reads all SIM/eSIM `EF_ADN` records while preserving whether every attempted backend failed
     * transiently (so refreshes can keep cached SIM contacts instead of blanking the list).
     *
     * Broad catch is deliberate: OEM SIM providers throw undocumented RuntimeExceptions.
     */
    @Suppress("TooGenericExceptionCaught")
    internal fun listRecordsWithStatus(context: Context): SimListResult {
        val collected = mutableListOf<SimRecord>()
        var anySucceeded = false
        var anyFailed = false
        try {
            val subIds = getActiveSubscriptionIds(context)
            val simPhonebookUp = isSimPhonebookAvailable(context)
            if (subIds.isNotEmpty()) {
                for (subId in subIds) {
                    when (val subResult = listRecordsForSubscription(context, subId, simPhonebookUp)) {
                        is SimListResult.Loaded -> {
                            anySucceeded = true
                            collected += subResult.records
                        }
                        SimListResult.Failed -> anyFailed = true
                    }
                }
            } else {
                when (val legacy = LegacyIccAdnBackend.queryWithStatus(context, LEGACY_ADN_BASE_URI.toUri(), null)) {
                    is SimListResult.Loaded -> {
                        anySucceeded = true
                        collected += legacy.records
                    }
                    SimListResult.Failed -> anyFailed = true
                }
            }
        } catch (e: Exception) {
            Log.status(TAG, "listRecords failed", e)
            anyFailed = true
        }
        return if (!anySucceeded && anyFailed) {
            SimListResult.Failed
        } else {
            SimListResult.Loaded(SimIdentity.deduplicateRecords(collected))
        }
    }

    /**
     * Inserts a new SIM/eSIM contact. Sanitizes phone formatting, validates against `EF_ADN`
     * capabilities when known, uses slot-addressed [SimPhonebookContract.SimRecords] when
     * available and no USIM email is present (capturing `RECORD_NUMBER`), and `content://icc/adn`
     * when storing a USIM email or falling back on legacy hosts.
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
    ): SimWriteResult =
        try {
            insertRecordInternal(
                context = context,
                trimmedName = name.trimEfPadding(),
                sanitizedNumber = SimAdnPolicy.sanitizePhoneNumber(number),
                rawNumber = number,
                cleanEmail = SimIdentity.normalizeDelimited(email, ','),
                targetSubId = subscriptionId ?: getActiveSubscriptionIds(context).firstOrNull(),
            )
        } catch (e: Exception) {
            Log.error(TAG, "insertRecord failed", e)
            SimWriteResult.Failed(SimAdnPolicy.classifyProviderException(e))
        }

    private fun insertRecordInternal(
        context: Context,
        trimmedName: String,
        sanitizedNumber: String,
        rawNumber: String,
        cleanEmail: String?,
        targetSubId: Int?,
    ): SimWriteResult {
        val simPhonebookUp = targetSubId != null && isSimPhonebookAvailable(context)
        validateForSubscription(context, targetSubId, simPhonebookUp, trimmedName, sanitizedNumber, rawNumber, true)
            ?.let { return SimWriteResult.Failed(it) }

        var lastFailure: SimWriteFailureReason = SimWriteFailureReason.UNKNOWN
        if (cleanEmail == null && simPhonebookUp) {
            when (val modern = insertViaSimPhonebook(context, targetSubId, trimmedName, sanitizedNumber)) {
                is SimWriteResult.Success -> return modern
                is SimWriteResult.Failed -> {
                    if (modern.reason != SimWriteFailureReason.UNKNOWN) return modern
                    lastFailure = modern.reason
                }
            }
        }
        LegacyIccAdnBackend
            .insert(context, targetSubId, trimmedName, sanitizedNumber, cleanEmail)
            ?.let { return it }
        if (cleanEmail != null && simPhonebookUp) {
            return insertViaSimPhonebook(context, targetSubId, trimmedName, sanitizedNumber, emailDropped = true)
        }
        return SimWriteResult.Failed(lastFailure)
    }

    /**
     * Updates an existing SIM/eSIM contact in place. Sanitizes phone formatting, validates against
     * `EF_ADN` capabilities when known, uses exact slot addressing via
     * [SimPhonebookContract.SimRecords.getItemUri] when the record has a slot number and carries
     * no USIM email/ANR changes; otherwise uses whole-record `content://icc/adn` update with
     * count-checked duplicate cleanup.
     *
     * Broad catch is deliberate: OEM SIM providers throw undocumented RuntimeExceptions.
     */
    @Suppress("TooGenericExceptionCaught")
    fun updateRecord(
        context: Context,
        request: SimUpdateRequest,
    ): SimWriteResult {
        val trimmedName = request.name.trimEfPadding()
        val sanitizedNumber = SimAdnPolicy.sanitizePhoneNumber(request.number)
        return try {
            updateRecordInternal(
                context,
                request.copy(name = trimmedName, number = sanitizedNumber),
                rawNumber = request.number,
            )
        } catch (e: Exception) {
            Log.error(TAG, "updateRecord failed", e)
            SimWriteResult.Failed(SimAdnPolicy.classifyProviderException(e))
        }
    }

    private fun updateRecordInternal(
        context: Context,
        request: SimUpdateRequest,
        rawNumber: String,
    ): SimWriteResult {
        val old = request.old
        val cleanEmail = SimIdentity.normalizeDelimited(request.email, ',')
        val targetSubId = request.subscriptionId ?: old.subscriptionId
        val simPhonebookUp = targetSubId != null && isSimPhonebookAvailable(context)
        val slotAvailable = simPhonebookUp && old.hasSlotAddress
        validateForSubscription(
            context = context,
            targetSubId = targetSubId,
            simPhonebookUp = simPhonebookUp,
            trimmedName = request.name,
            sanitizedNumber = request.number,
            rawNumber = rawNumber,
            isInsert = false,
            requirePhoneOverride = slotAvailable,
        )?.let { return SimWriteResult.Failed(it) }

        if (slotAvailable && !hasEmailOrAnrFields(old, cleanEmail)) {
            // Never fall through to search-based LegacyIccAdnBackend when exact slot addressing
            // is available: Android 16's IccProvider inserts a duplicate row on search miss.
            return updateViaSimPhonebook(context, targetSubId, old, request.name, request.number, null, false)
        }
        LegacyIccAdnBackend
            .updateWithCleanup(context, targetSubId, request, cleanEmail)
            ?.let { return it }
        if (slotAvailable) {
            val oldCleanEmail = SimIdentity.normalizeDelimited(old.emails, ',')
            return updateViaSimPhonebook(
                context,
                targetSubId,
                old,
                request.name,
                request.number,
                preservedEmails = oldCleanEmail,
                emailDropped = cleanEmail != oldCleanEmail,
            )
        }
        return SimWriteResult.Failed(SimWriteFailureReason.UNKNOWN)
    }

    private fun validateForSubscription(
        context: Context,
        targetSubId: Int?,
        simPhonebookUp: Boolean,
        trimmedName: String,
        sanitizedNumber: String,
        rawNumber: String,
        isInsert: Boolean,
        requirePhoneOverride: Boolean? = null,
    ): SimWriteFailureReason? {
        val caps = if (simPhonebookUp && targetSubId != null) queryAdnCapabilities(context)?.get(targetSubId) else null
        val encodedNameLen = if (simPhonebookUp) queryEncodedNameLength(context, trimmedName) else null
        return SimAdnPolicy.validateWrite(
            name = trimmedName,
            sanitizedNumber = sanitizedNumber,
            rawNumber = rawNumber,
            isInsert = isInsert,
            capabilities = caps,
            requirePhoneNumber = requirePhoneOverride ?: (simPhonebookUp && caps != null),
            encodedNameLengthOverride = encodedNameLen,
        )
    }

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

    /**
     * Deletes [old]'s exact `SimPhonebookContract` slot if and only if that slot still holds
     * [old]'s name and phone number. Used to clean up un-replaced old rows left behind by
     * `IccProvider`'s insert-on-miss email updates without risking deletion of a newly updated slot.
     */
    internal fun deleteSlotIfMatchesOld(
        context: Context,
        subId: Int,
        old: SimRecord,
    ): Boolean {
        val slot = old.recordNumber?.takeIf { it > 0 } ?: return false
        if (!isSimPhonebookAvailable(context)) return false
        val current = querySimPhonebook(context, subId) ?: return false
        val atSlot = current.firstOrNull { it.recordNumber == slot } ?: return false
        val sameSlotContent =
            atSlot.name.trim() == old.name.trim() &&
                SimAdnPolicy.sanitizePhoneNumber(atSlot.number) == SimAdnPolicy.sanitizePhoneNumber(old.number)
        if (!sameSlotContent) return false
        return deleteViaSimPhonebook(context, subId, slot)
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
            cursor.use { readAdnCapabilitiesCursor(it, EF_ADN) }
        } catch (e: Exception) {
            Log.status(TAG, "ElementaryFiles query failed", e)
            null
        }
    }

    private fun listRecordsForSubscription(
        context: Context,
        subId: Int,
        simPhonebookUp: Boolean,
    ): SimListResult {
        val legacyUri = LegacyIccAdnBackend.uriFor(subId)
        if (simPhonebookUp) {
            val modern = querySimPhonebook(context, subId)
            if (modern != null) {
                val legacy = LegacyIccAdnBackend.query(context, legacyUri, subId)
                return SimListResult.Loaded(LegacyIccAdnBackend.enrichWithExtras(modern, legacy))
            }
        }
        return LegacyIccAdnBackend.queryWithStatus(context, legacyUri, subId)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun queryEncodedNameLength(
        context: Context,
        name: String,
    ): Int? {
        if (name.isEmpty()) return 0
        return try {
            val len = SimPhonebookContract.SimRecords.getEncodedNameLength(context.contentResolver, name)
            len.takeIf { it >= 0 }
        } catch (e: Exception) {
            Log.debug(TAG, "getEncodedNameLength unavailable; using pure estimator", e)
            null
        }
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
            val name = if (nameIdx != -1) cursor.getString(nameIdx)?.trimEfPadding().orEmpty() else ""
            val number = if (phoneIdx != -1) cursor.getString(phoneIdx)?.trimEfPadding().orEmpty() else ""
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
        emailDropped: Boolean = false,
    ): SimWriteResult =
        try {
            val uri = simRecordsUri(subId)
            val values =
                ContentValues().apply {
                    put(SimPhonebookContract.SimRecords.NAME, name)
                    put(SimPhonebookContract.SimRecords.PHONE_NUMBER, number)
                }
            val insertedUri =
                context.contentResolver.insert(uri, values)
                    ?: return SimWriteResult.Failed(SimWriteFailureReason.UNKNOWN)
            val recordNumber = insertedUri.lastPathSegment?.toIntOrNull()?.takeIf { it > 0 }
            notifySimChanged(context, insertedUri, subId)
            SimWriteResult.Success(
                record =
                    SimRecord(
                        rawId = recordNumber?.toLong() ?: -1L,
                        name = name,
                        number = number,
                        emails = null,
                        subscriptionId = subId,
                        recordNumber = recordNumber,
                    ),
                emailDropped = emailDropped,
            )
        } catch (e: Exception) {
            Log.status(TAG, "SimPhonebookContract insert failed for subId=$subId", e)
            SimWriteResult.Failed(SimAdnPolicy.classifyProviderException(e))
        }

    @Suppress("TooGenericExceptionCaught")
    private fun updateViaSimPhonebook(
        context: Context,
        subId: Int,
        old: SimRecord,
        name: String,
        number: String,
        preservedEmails: String?,
        emailDropped: Boolean,
    ): SimWriteResult {
        val slot = old.recordNumber ?: return SimWriteResult.Failed(SimWriteFailureReason.UNKNOWN)
        return try {
            val itemUri = SimPhonebookContract.SimRecords.getItemUri(subId, EF_ADN, slot)
            val values =
                ContentValues().apply {
                    put(SimPhonebookContract.SimRecords.NAME, name)
                    put(SimPhonebookContract.SimRecords.PHONE_NUMBER, number)
                }
            if (context.contentResolver.update(itemUri, values, null, null) <= 0) {
                return SimWriteResult.Failed(SimWriteFailureReason.UNKNOWN)
            }
            notifySimChanged(context, itemUri, subId)
            SimWriteResult.Success(
                record =
                    old.copy(
                        name = name,
                        number = number,
                        emails = preservedEmails,
                        subscriptionId = subId,
                        recordNumber = slot,
                    ),
                emailDropped = emailDropped,
            )
        } catch (e: Exception) {
            Log.status(TAG, "SimPhonebookContract update failed for subId=$subId slot=$slot", e)
            SimWriteResult.Failed(SimAdnPolicy.classifyProviderException(e))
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

private fun hasEmailOrAnrFields(
    old: SimRecord,
    cleanEmail: String?,
): Boolean = !old.emails.isNullOrEmpty() || cleanEmail != null || !old.anrs.isNullOrEmpty()

private fun readAdnCapabilitiesCursor(
    cursor: Cursor,
    efAdn: Int,
): Map<Int, SimAdnCapabilities> {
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
        if (cursor.getInt(efIdx) != efAdn) continue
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
