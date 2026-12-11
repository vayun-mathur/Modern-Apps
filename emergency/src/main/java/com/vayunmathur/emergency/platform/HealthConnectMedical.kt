@file:OptIn(androidx.health.connect.client.feature.ExperimentalPersonalHealthRecordApi::class)

package com.vayunmathur.emergency.platform

import android.content.Context
import android.os.RemoteException
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.MedicalResource
import androidx.health.connect.client.request.ReadMedicalResourcesInitialRequest
import androidx.health.connect.client.request.ReadMedicalResourcesPageRequest
import com.vayunmathur.emergency.data.ImportedAllergy
import com.vayunmathur.emergency.data.ImportedCondition
import com.vayunmathur.emergency.data.ImportedMedication
import com.vayunmathur.emergency.domain.FhirMedicalParse
import com.vayunmathur.library.log.Log
import java.io.IOException

private const val TAG = "EmergencyHealthConnect"

/**
 * Read-only window onto Health Connect's Personal Health Record store, for allergies,
 * active conditions, and current medications.
 *
 * PHR needs Android 15 with an updated Health Connect module, so [isAvailable] gates everything
 * and every method degrades to empty rather than throwing on older devices or when permissions
 * are refused. Narrow exception catches ensure CancellationException always propagates and
 * FHIR payloads are never logged.
 */
class HealthConnectMedical(
    context: Context,
) {
    private val appContext = context.applicationContext

    private val client: HealthConnectClient? by lazy {
        try {
            if (HealthConnectClient.getSdkStatus(appContext) == HealthConnectClient.SDK_AVAILABLE) {
                HealthConnectClient.getOrCreate(appContext)
            } else {
                null
            }
        } catch (e: SecurityException) {
            Log.status(TAG, "Health Connect client unavailable", e)
            null
        } catch (e: IllegalStateException) {
            Log.status(TAG, "Health Connect client unavailable", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "Health Connect client unavailable", e)
            null
        } catch (e: UnsupportedOperationException) {
            Log.status(TAG, "Health Connect client unavailable", e)
            null
        }
    }

    /** True when the device's Health Connect module exposes the Personal Health Record feature. */
    fun isAvailable(): Boolean {
        val client = client ?: return false
        return try {
            client.features.getFeatureStatus(
                HealthConnectFeatures.FEATURE_PERSONAL_HEALTH_RECORD,
            ) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
        } catch (e: SecurityException) {
            Log.status(TAG, "Could not query the Personal Health Record feature status", e)
            false
        } catch (e: IllegalStateException) {
            Log.status(TAG, "Could not query the Personal Health Record feature status", e)
            false
        } catch (e: UnsupportedOperationException) {
            Log.status(TAG, "Could not query the Personal Health Record feature status", e)
            false
        }
    }

    /** Whether all medical read permissions this feature needs are currently granted. */
    suspend fun hasPermissions(): Boolean {
        val client = client ?: return false
        return try {
            client.permissionController.getGrantedPermissions().containsAll(PERMISSIONS)
        } catch (e: SecurityException) {
            Log.status(TAG, "Could not query Health Connect permissions", e)
            false
        } catch (e: RemoteException) {
            Log.status(TAG, "Could not query Health Connect permissions", e)
            false
        } catch (e: IllegalStateException) {
            Log.status(TAG, "Could not query Health Connect permissions", e)
            false
        } catch (e: IOException) {
            Log.status(TAG, "Could not query Health Connect permissions", e)
            false
        }
    }

    /** Active allergies, most critical first; empty when unavailable, denied, or none recorded. */
    suspend fun readAllergies(): List<ImportedAllergy> {
        val parsed =
            readCategory(MedicalResource.MEDICAL_RESOURCE_TYPE_ALLERGIES_INTOLERANCES)
                .mapNotNull { FhirMedicalParse.parseAllergy(it) }
        return FhirMedicalParse.sortAllergies(parsed).distinctBy { it.displayName }
    }

    /** Current medications; empty when unavailable, denied, or none recorded. */
    suspend fun readCurrentMedications(): List<ImportedMedication> =
        readCategory(MedicalResource.MEDICAL_RESOURCE_TYPE_MEDICATIONS)
            .mapNotNull { FhirMedicalParse.parseCurrentMedication(it) }
            .distinctBy { it.displayName }

    /** Active conditions; empty when unavailable, denied, or none recorded. */
    suspend fun readConditions(): List<ImportedCondition> =
        readCategory(MedicalResource.MEDICAL_RESOURCE_TYPE_CONDITIONS)
            .mapNotNull { FhirMedicalParse.parseCondition(it) }
            .distinctBy { it.displayName }

    /** Every FHIR resource of [medicalResourceType] as raw JSON, paging until exhausted. */
    private suspend fun readCategory(medicalResourceType: Int): List<String> {
        if (!isAvailable()) return emptyList()
        val client = client ?: return emptyList()
        return try {
            val out = mutableListOf<String>()
            var response =
                client.readMedicalResources(
                    ReadMedicalResourcesInitialRequest(medicalResourceType, emptySet(), PAGE_SIZE),
                )
            out += response.medicalResources.map { it.fhirResource.data }
            var token = response.nextPageToken
            while (token != null) {
                response = client.readMedicalResources(ReadMedicalResourcesPageRequest(token, PAGE_SIZE))
                out += response.medicalResources.map { it.fhirResource.data }
                token = response.nextPageToken
            }
            out
        } catch (e: SecurityException) {
            Log.status(TAG, "Could not read medical resources of type $medicalResourceType", e)
            emptyList()
        } catch (e: RemoteException) {
            Log.status(TAG, "Could not read medical resources of type $medicalResourceType", e)
            emptyList()
        } catch (e: IllegalStateException) {
            Log.status(TAG, "Could not read medical resources of type $medicalResourceType", e)
            emptyList()
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "Could not read medical resources of type $medicalResourceType", e)
            emptyList()
        } catch (e: IOException) {
            Log.status(TAG, "Could not read medical resources of type $medicalResourceType", e)
            emptyList()
        }
    }

    /** Health Connect permissions and paging constants for [HealthConnectMedical]. */
    companion object {
        /** The read permissions the emergency card needs. Requested from the edit screen. */
        val PERMISSIONS =
            setOf(
                HealthPermission.PERMISSION_READ_MEDICAL_DATA_ALLERGIES_INTOLERANCES,
                HealthPermission.PERMISSION_READ_MEDICAL_DATA_MEDICATIONS,
                HealthPermission.PERMISSION_READ_MEDICAL_DATA_CONDITIONS,
            )

        private const val PAGE_SIZE = 500
    }
}
