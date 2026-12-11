package com.vayunmathur.emergency.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.vayunmathur.emergency.intents.EmergencyIntents
import com.vayunmathur.library.log.Log

private const val TAG = "EmergencyPrefs"

/**
 * Sole preferences owner for `:emergency`.
 *
 * Opens both device-protected preference stores (`emergency_info` for owner medical details and
 * emergency contact URIs, and `local_emergency_number_override_shared_pref` for Settings' SOS
 * number override) and recovers from type mismatches or corrupt entries with documented defaults
 * without logging private medical or contact values.
 */
class EmergencyPrefs(
    context: Context,
) {
    private val deviceContext: Context =
        context.applicationContext.createDeviceProtectedStorageContext()

    internal val infoPrefs: SharedPreferences =
        deviceContext.getSharedPreferences(INFO_PREFS_NAME, Context.MODE_PRIVATE)

    internal val overridePrefs: SharedPreferences =
        deviceContext.getSharedPreferences(OVERRIDE_PREFS_NAME, Context.MODE_PRIVATE)

    fun readName(): String = readStringSafe(infoPrefs, EmergencyKeys.NAME)

    fun readAddress(): String = readStringSafe(infoPrefs, EmergencyKeys.ADDRESS)

    fun readBloodType(): String = normalizeBloodType(readStringSafe(infoPrefs, EmergencyKeys.BLOOD_TYPE))

    fun readOrganDonor(): String = normalizeOrganDonor(readStringSafe(infoPrefs, EmergencyKeys.ORGAN_DONOR))

    /**
     * Reads raw serialized contact URIs; recovers from legacy string-set storage (b/28194605) or
     * corrupt preference entries by returning `""`.
     */
    fun readContactsRaw(): String = readStringSafe(infoPrefs, EmergencyKeys.CONTACTS)

    fun saveOwnerIdentity(
        name: String,
        address: String,
    ) {
        writeSafe(infoPrefs, "owner_identity") {
            putString(EmergencyKeys.NAME, name)
            putString(EmergencyKeys.ADDRESS, address)
        }
    }

    fun saveMedicalInfo(
        bloodType: String,
        organDonor: String,
    ) {
        writeSafe(infoPrefs, "medical_info") {
            putString(EmergencyKeys.BLOOD_TYPE, bloodType)
            putString(EmergencyKeys.ORGAN_DONOR, organDonor)
        }
    }

    fun saveContactsRaw(serialized: String) {
        writeSafe(infoPrefs, EmergencyKeys.CONTACTS) {
            putString(EmergencyKeys.CONTACTS, serialized)
        }
    }

    /** Returns the sanitized SOS number override, or null when unset or corrupt. */
    fun readNumberOverride(): String? =
        EmergencyIntents.sanitizeNumberOverride(
            readNullableStringSafe(overridePrefs, EXTRA_CALL_NUMBER),
        )

    /** Stores a sanitized SOS number override, or clears it when null/blank/invalid. */
    fun saveNumberOverride(number: String?) {
        val sanitized = EmergencyIntents.sanitizeNumberOverride(number)
        writeSafe(overridePrefs, EXTRA_CALL_NUMBER) {
            if (sanitized == null) {
                remove(EXTRA_CALL_NUMBER)
            } else {
                putString(EXTRA_CALL_NUMBER, sanitized)
            }
        }
    }

    private fun readStringSafe(
        prefs: SharedPreferences,
        key: String,
    ): String = readNullableStringSafe(prefs, key).orEmpty()

    private fun readNullableStringSafe(
        prefs: SharedPreferences,
        key: String,
    ): String? =
        try {
            prefs.getString(key, null)
        } catch (e: ClassCastException) {
            Log.status(TAG, "corrupt preference type for key=$key; using default", e)
            null
        } catch (e: IllegalStateException) {
            Log.status(TAG, "unable to read preference key=$key; using default", e)
            null
        } catch (e: SecurityException) {
            Log.status(TAG, "unable to read preference key=$key; using default", e)
            null
        }

    private fun writeSafe(
        prefs: SharedPreferences,
        label: String,
        block: SharedPreferences.Editor.() -> Unit,
    ) {
        try {
            prefs.edit(action = block)
        } catch (e: SecurityException) {
            Log.error(TAG, "unable to persist preference $label", e)
        } catch (e: IllegalStateException) {
            Log.error(TAG, "unable to persist preference $label", e)
        } catch (e: IllegalArgumentException) {
            Log.error(TAG, "unable to persist preference $label", e)
        }
    }

    /** Preference file and key constants owned by [EmergencyPrefs]. */
    companion object {
        const val INFO_PREFS_NAME = "emergency_info"
        const val OVERRIDE_PREFS_NAME = "local_emergency_number_override_shared_pref"
        const val EXTRA_CALL_NUMBER = "emergency_gesture_call_number"
    }
}
