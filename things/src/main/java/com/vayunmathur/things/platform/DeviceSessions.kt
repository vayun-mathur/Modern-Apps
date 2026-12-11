package com.vayunmathur.things.platform

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.things.R
import com.vayunmathur.things.data.ThingsPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import kotlin.random.Random

/**
 * Bottle/scale session logic for [DeviceController], kept in this file so the controller object
 * itself stays under detekt's TooManyFunctions cap.
 *
 * These are extension functions, so every call site keeps reading `DeviceController.foo(...)`
 * and no caller — including other agents' files — needs to change.
 */

private const val SESSIONS_TAG = "DeviceSessions"
private const val SCALE_SEX_KEY = "scale_sex"
private const val SCALE_AGE_KEY = "scale_age"
private const val SCALE_HEIGHT_KEY = "scale_height"
private const val SCALE_ATHLETE_KEY = "scale_athlete"

// --- Callbacks invoked by the BLE managers ---

fun DeviceController.onDrinkLog(reading: HydrationReading) {
    // Health data is owned by the Health app; this app only writes it to Health Connect and
    // never displays it. Body of the record stays; the on-screen total/list is gone.
    writeHydrationToHealthConnect(reading)
}

fun DeviceController.onBottleStatus(status: BottleStatus) {
    // Merge rather than replace: the bottle sends single-field RT updates, and its cache is
    // cleared on every reconnect, so assigning all five would blank whatever this particular
    // packet happened not to carry.
    status.tempC?.let { waterTempC.value = it }
    status.tds?.let { tds.value = it }
    status.batteryPct?.let { batteryPct.value = it }
    status.volumePct?.let { bottleVolumePct.value = it }
    charging.value = status.charging
    bottleLastUpdated.value = System.currentTimeMillis()
    persistBottleTelemetry()
}

fun DeviceController.onScaleRealtimeWeight(weight: Double) {
    scaleRealtimeWeight.value = weight
    scaleConnectionState.value = "Weighing... %.1f kg".format(weight)
}

fun DeviceController.onScaleMeasurement(
    weightKg: Double,
    r50: Int,
    r500: Int,
    segmental: SegmentalImpedance? = null,
    measuredAtMillis: Long = System.currentTimeMillis(),
) {
    scaleRealtimeWeight.value = null
    scaleWeight.value = weightKg
    scaleR50.value = if (r50 == 0) null else r50
    scaleR500.value = if (r500 == 0) null else r500
    scaleConnectionState.value = "Scale: %.1f kg".format(weightKg)
    // Recompute metrics with current profile.
    val profile =
        readScaleProfile(
            fallbackAge = scaleProfile.value.age,
            fallbackHeightCm = scaleProfile.value.heightCm,
        )
    scaleProfile.value = profile
    val metrics = BodyComposition.calculate(profile, ScaleMeasurement(weightKg, r50, r500, segmental))
    scaleMetrics.value = metrics
    persistScaleProfile(profile)
    writeBodyCompositionToHealthConnect(weightKg, metrics, measuredAtMillis, clientRecordId = null)
}

/**
 * A measurement the scale buffered while the phone was away. It is archived to Health Connect
 * under its own timestamp but must not touch the live state, which describes right now. The
 * scale replays its whole buffer on every connect, so the record ID lets Health Connect
 * upsert instead of accumulating duplicates.
 */
fun DeviceController.onScaleHistory(
    weightKg: Double,
    r50: Int,
    r500: Int,
    measuredAtMillis: Long,
) {
    val metrics =
        BodyComposition.calculate(
            scaleProfile.value,
            ScaleMeasurement(weightKg, r50, r500, null),
        )
    writeBodyCompositionToHealthConnect(
        weightKg = weightKg,
        metrics = metrics,
        measuredAtMillis = measuredAtMillis,
        clientRecordId = "scale-$measuredAtMillis",
    )
}

// --- Scale advertisement traits ---

/**
 * The scale's category and impedance-encryption flag only exist in its advertisement, so they
 * are remembered for the launch-time reconnect, which connects straight to a saved address.
 */
fun DeviceController.saveScaleAdvertisedTraits(
    category: Int,
    encryptsResistance: Boolean,
) {
    ThingsPrefs.safeEdit(devicePrefs, "save scale advertised traits") {
        putInt(SCALE_CATEGORY_KEY, category)
        putBoolean(SCALE_ENCRYPT_RES_KEY, encryptsResistance)
    }
}

fun DeviceController.savedScaleCategory(): Int? = ThingsPrefs.getIntOrNull(devicePrefs, SCALE_CATEGORY_KEY)

fun DeviceController.savedScaleEncryptsResistance(): Boolean =
    ThingsPrefs.getBoolean(devicePrefs, SCALE_ENCRYPT_RES_KEY, false)

// --- Scale user slot ---

/**
 * Our slot on the scale, or null if we have not registered yet.
 *
 * The slot's key cannot be read back off the scale (that needs characteristics this hardware
 * does not expose), so once assigned it has to survive forever — losing it strands the slot,
 * recoverable only by resetting the scale.
 */
fun DeviceController.scaleUserIndex(): Int? = ThingsPrefs.getIntOrNull(devicePrefs, SCALE_USER_INDEX_KEY)

/** Stable per-slot secret. Generated once; the scale expects the same value on every visit. */
fun DeviceController.scaleUserKey(): Int {
    val existing = ThingsPrefs.getIntOrNull(devicePrefs, SCALE_USER_KEY_KEY) ?: 0
    if (existing in MIN_SCALE_USER_KEY..MAX_SCALE_USER_KEY) return existing
    val generated = Random.nextInt(MIN_SCALE_USER_KEY, SCALE_USER_KEY_BOUND)
    ThingsPrefs.safeEdit(devicePrefs, "save scale user key") { putInt(SCALE_USER_KEY_KEY, generated) }
    return generated
}

fun DeviceController.saveScaleUserIndex(index: Int) {
    ThingsPrefs.safeEdit(devicePrefs, "save scale user index") { putInt(SCALE_USER_INDEX_KEY, index) }
    scaleUserSlot.value = index
}

/** Stops any active bottle scan if the controller has been initialized. */
fun DeviceController.stopBottleScan() {
    if (initialized) bleManager.stopScan()
}

/** Stops any active scale scan if the controller has been initialized. */
fun DeviceController.stopScaleScan() {
    if (initialized) scaleBleManager.stopScan()
}

/**
 * Wipe every user slot on the scale. It is powered off between weigh-ins, so this is recorded
 * and carried out on the next connection rather than attempted now.
 */
fun DeviceController.requestScaleReset() {
    ThingsPrefs.safeEdit(devicePrefs, "schedule scale reset") { putBoolean(SCALE_PENDING_RESET_KEY, true) }
    clearScaleUserSlot()
    AppMessages.show(appContext.getString(R.string.scale_reset_scheduled))
}

fun DeviceController.scaleResetPending(): Boolean = ThingsPrefs.getBoolean(devicePrefs, SCALE_PENDING_RESET_KEY, false)

fun DeviceController.onScaleResetDone() {
    ThingsPrefs.safeEdit(devicePrefs, "clear scale reset flag") { remove(SCALE_PENDING_RESET_KEY) }
    clearScaleUserSlot()
}

fun DeviceController.recalcScaleMetrics() {
    val profile =
        readScaleProfile(
            fallbackAge = scaleProfile.value.age,
            fallbackHeightCm = scaleProfile.value.heightCm,
        )
    scaleProfile.value = profile
    persistScaleProfile(profile)
    val w = scaleWeight.value ?: return
    val r50 = scaleR50.value ?: 0
    val r500 = scaleR500.value ?: 0
    scaleMetrics.value = BodyComposition.calculate(profile, ScaleMeasurement(w, r50, r500, null))
}

private fun DeviceController.persistScaleProfile(profile: ScaleProfile) {
    ThingsPrefs.safeEdit(devicePrefs, "persist scale profile") {
        putString(SCALE_SEX_KEY, profile.sex.name)
        putInt(SCALE_AGE_KEY, profile.age)
        putString(SCALE_HEIGHT_KEY, profile.heightCm.toString())
        putString(SCALE_ATHLETE_KEY, profile.athlete.toString())
    }
}

/** Profile from the UI text fields, clamped into the scale's operating range. */
internal fun DeviceController.readScaleProfile(
    fallbackAge: Int,
    fallbackHeightCm: Double,
): ScaleProfile =
    ScaleProfile(
        sex = scaleSex.value,
        age = scaleAge.value.toIntOrNull()?.coerceIn(MIN_SCALE_AGE, MAX_SCALE_AGE) ?: fallbackAge,
        heightCm = scaleHeight.value.toDoubleOrNull()?.coerceIn(MIN_HEIGHT_CM, MAX_HEIGHT_CM) ?: fallbackHeightCm,
        athlete = scaleAthlete.value,
    )

internal fun DeviceController.clearScaleUserSlot() {
    ThingsPrefs.safeEdit(devicePrefs, "clear scale user slot") {
        remove(SCALE_USER_INDEX_KEY)
        remove(SCALE_USER_KEY_KEY)
    }
    scaleUserSlot.value = null
}

internal fun DeviceController.loadScaleProfile() {
    scaleSex.value = ThingsPrefs.getSex(devicePrefs, SCALE_SEX_KEY, Sex.Male)
    val ageInt = ThingsPrefs.getIntOrNull(devicePrefs, SCALE_AGE_KEY)
    if (ageInt != null && ageInt != -1) {
        scaleAge.value = ageInt.toString()
    }
    val heightStr = ThingsPrefs.getString(devicePrefs, SCALE_HEIGHT_KEY)
    if (heightStr != null) {
        scaleHeight.value = heightStr
    }
    scaleAthlete.value = ThingsPrefs.getAthlete(devicePrefs, SCALE_ATHLETE_KEY, false)
    scaleProfile.value =
        ScaleProfile(
            sex = scaleSex.value,
            age = scaleAge.value.toIntOrNull()?.coerceIn(MIN_SCALE_AGE, MAX_SCALE_AGE) ?: DEFAULT_SCALE_AGE,
            heightCm = scaleHeight.value.toDoubleOrNull()?.coerceIn(MIN_HEIGHT_CM, MAX_HEIGHT_CM) ?: DEFAULT_HEIGHT_CM,
            athlete = scaleAthlete.value,
        )
}

// Health Connect seams: production always talks to the real provider; tests substitute a
// fake client because the provider does not exist under Robolectric or on the emulator.
internal var healthStatusProvider: (Context) -> Int = { HealthConnectHelper.availabilityStatus(it) }
internal var healthClientProvider: (Context) -> HealthConnectClient = { HealthConnectClient.getOrCreate(it) }

// Broad catch is deliberate: Health Connect client lookup/IPC can throw provider-side
// RuntimeExceptions; cancellation is rethrown and failures are logged and surfaced.
@Suppress("TooGenericExceptionCaught")
internal fun DeviceController.writeHydrationToHealthConnect(reading: HydrationReading) {
    // Check Health Connect availability synchronously; writes are async.
    val status = healthStatusProvider(appContext)
    if (status != HealthConnectClient.SDK_AVAILABLE) return
    deviceScope.launch {
        try {
            val client = healthClientProvider(appContext)
            if (!HealthConnectHelper.hasAllPermissions(client)) {
                Log.status(SESSIONS_TAG, "Skipping hydration write: Health Connect permissions missing")
                return@launch
            }
            // The bottle's clock runs a little ahead of the phone's, and Health Connect
            // rejects any future-dated record outright, so a few seconds of skew would
            // otherwise silently discard every drink log.
            val now = System.currentTimeMillis()
            val stamp = if (reading.epochMillis > now) now else reading.epochMillis
            val instant = Instant.ofEpochMilli(stamp)
            val written = HealthConnectHelper.writeHydration(client, instant, reading.amountMl / ML_PER_LITER)
            if (!written) {
                AppMessages.show(appContext.getString(R.string.health_connect_sync_failed))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error(SESSIONS_TAG, "Failed to sync hydration reading to Health Connect", e)
            AppMessages.show(appContext.getString(R.string.health_connect_sync_failed))
        }
    }
}

// Broad catch is deliberate: Health Connect client lookup/IPC can throw provider-side
// RuntimeExceptions; cancellation is rethrown and live failures are logged and surfaced.
@Suppress("TooGenericExceptionCaught")
internal fun DeviceController.writeBodyCompositionToHealthConnect(
    weightKg: Double,
    metrics: BodyMetrics,
    measuredAtMillis: Long,
    clientRecordId: String?,
) {
    val status = healthStatusProvider(appContext)
    if (status != HealthConnectClient.SDK_AVAILABLE) return
    deviceScope.launch {
        try {
            val client = healthClientProvider(appContext)
            if (!HealthConnectHelper.hasAllPermissions(client)) {
                Log.status(SESSIONS_TAG, "Skipping body composition write: Health Connect permissions missing")
                // Otherwise a missing grant looks identical to the scale not reporting at all.
                // Only surfaced for live readings, so a history replay can't spam it.
                if (clientRecordId == null) {
                    AppMessages.show(appContext.getString(R.string.health_connect_permission_required))
                }
                return@launch
            }
            val instant = Instant.ofEpochMilli(measuredAtMillis)
            val waterMassKg = if (metrics.waterPercent > 0) weightKg * metrics.waterPercent / PERCENT_SCALE else null
            val written =
                HealthConnectHelper.writeBodyComposition(
                    client = client,
                    instant = instant,
                    weightKg = weightKg,
                    bodyFatPct = metrics.bodyFatPercent.takeIf { it > 0 },
                    leanMassKg = metrics.lbmKg.takeIf { it > 0 },
                    boneMassKg = metrics.boneKg.takeIf { it > 0 },
                    bodyWaterMassKg = waterMassKg,
                    bmrKcal = metrics.bmrKcal.takeIf { it > 0 },
                    clientRecordId = clientRecordId,
                )
            if (!written && clientRecordId == null) {
                AppMessages.show(appContext.getString(R.string.health_connect_sync_failed))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error(SESSIONS_TAG, "Failed to sync body composition to Health Connect", e)
            if (clientRecordId == null) {
                AppMessages.show(appContext.getString(R.string.health_connect_sync_failed))
            }
        }
    }
}
