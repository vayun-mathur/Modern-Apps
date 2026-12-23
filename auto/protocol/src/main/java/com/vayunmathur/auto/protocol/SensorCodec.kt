package com.vayunmathur.auto.protocol

import com.vayunmathur.auto.protocol.gal.AccelerometerReading
import com.vayunmathur.auto.protocol.gal.CompassReading
import com.vayunmathur.auto.protocol.gal.DeadReckoningReading
import com.vayunmathur.auto.protocol.gal.DoorReading
import com.vayunmathur.auto.protocol.gal.DrivingStatusReading
import com.vayunmathur.auto.protocol.gal.EnvironmentReading
import com.vayunmathur.auto.protocol.gal.FuelReading
import com.vayunmathur.auto.protocol.gal.GearReading
import com.vayunmathur.auto.protocol.gal.GpsSatelliteReading
import com.vayunmathur.auto.protocol.gal.GyroscopeReading
import com.vayunmathur.auto.protocol.gal.HvacReading
import com.vayunmathur.auto.protocol.gal.LightReading
import com.vayunmathur.auto.protocol.gal.LocationReading
import com.vayunmathur.auto.protocol.gal.NightReading
import com.vayunmathur.auto.protocol.gal.ObdiiReading
import com.vayunmathur.auto.protocol.gal.OdometerReading
import com.vayunmathur.auto.protocol.gal.ParkingBrakeReading
import com.vayunmathur.auto.protocol.gal.PassengerReading
import com.vayunmathur.auto.protocol.gal.RawEvTripReading
import com.vayunmathur.auto.protocol.gal.RawVehicleEnergyReading
import com.vayunmathur.auto.protocol.gal.RpmReading
import com.vayunmathur.auto.protocol.gal.SensorBatch
import com.vayunmathur.auto.protocol.gal.SensorError
import com.vayunmathur.auto.protocol.gal.SensorEvent
import com.vayunmathur.auto.protocol.gal.SensorRequest
import com.vayunmathur.auto.protocol.gal.SensorResponse
import com.vayunmathur.auto.protocol.gal.SensorType
import com.vayunmathur.auto.protocol.gal.SpeedReading
import com.vayunmathur.auto.protocol.gal.TirePressureReading
import com.vayunmathur.auto.protocol.gal.TollCardReading
import com.vayunmathur.auto.protocol.gal.WireDrivingStatus
import com.vayunmathur.auto.protocol.gal.WireSensorBatch

/** Last-known location fix from a LOCATION batch event, or null before the first one. */
data class LocationFix(
    val latitudeE7: Long,
    val longitudeE7: Long,
    val accuracyM: Int?,
    val timestampMs: Long?,
)

/**
 * The phone-side sensor picture: last-known value per type.
 *
 * Stub defaults: parked until a DRIVING_STATUS event says otherwise,
 * standing still until a SPEED event arrives, night unknown (the owner follows
 * the phone's own night state -- see SensorChannel), location unknown until
 * the first LOCATION batch, every other reading unknown until its first
 * batch. An event that carries no payload changes nothing: the owner keeps
 * its last-known rather than clobbering it with a default.
 *
 * Maps seam (Phase 6, maps-dev): feed live batches through [withEvents] --
 * phone GPS into LOCATION, fused speed into SPEED -- and read the snapshot
 * for the car UI. Nothing here needs to change shape, only the source of
 * the events.
 */
data class SensorSnapshot(
    val parked: Boolean = true,
    val isNight: Boolean? = null,
    val location: LocationFix? = null,
    val speedMps: Double = 0.0,
    val compassHeadingDeg: Int? = null,
    val rpm: RpmReading? = null,
    val odometer: OdometerReading? = null,
    val fuel: FuelReading? = null,
    val parkingBrake: ParkingBrakeReading? = null,
    val gear: GearReading? = null,
    val obdii: ObdiiReading? = null,
    val environment: EnvironmentReading? = null,
    val hvac: HvacReading? = null,
    val deadReckoning: DeadReckoningReading? = null,
    val passenger: PassengerReading? = null,
    val door: DoorReading? = null,
    val light: LightReading? = null,
    val tirePressure: TirePressureReading? = null,
    val accelerometer: AccelerometerReading? = null,
    val gyroscope: GyroscopeReading? = null,
    val gpsSatellite: GpsSatelliteReading? = null,
    val tollCard: TollCardReading? = null,
    val rawVehicleEnergy: RawVehicleEnergyReading? = null,
    val rawEvTrip: RawEvTripReading? = null,
) {
    /**
     * Folds one batch's events into a new snapshot. Payload-less events are
     * skipped; VEHICLE_ENERGY_MODEL_DATA and TRAILER_DATA carry no payload
     * (MISSING -- see `gal/sensors.proto`) and likewise change nothing;
     * unknown sensor types never reach here (the codec drops them).
     */
    fun withEvents(events: List<SensorEvent>): SensorSnapshot {
        var next = this
        for (event in events) {
            next =
                next
                    .withCoreEvent(event)
                    .withComfortEvent(event)
                    .withChassisEvent(event)
                    .withPowertrainEvent(event)
        }
        return next
    }

    /**
     * Folds position and motion events: location, speed, night mode, driving
     * status and compass. Anything else (or a payload-less event) keeps
     * the snapshot unchanged.
     */
    private fun SensorSnapshot.withCoreEvent(event: SensorEvent): SensorSnapshot =
        when (event.sensorType) {
            SensorType.LOCATION -> withLocation(event)
            SensorType.SPEED -> withSpeed(event)
            SensorType.NIGHT_MODE -> withNightMode(event)
            SensorType.DRIVING_STATUS_DATA -> withDrivingStatus(event)
            SensorType.COMPASS -> withCompass(event)
            else -> this
        }

    /** Folds a LOCATION fix; events without a full lat/long pair keep last-known. */
    private fun SensorSnapshot.withLocation(event: SensorEvent): SensorSnapshot {
        if (!event.hasLocation()) return this
        val fix = event.location
        // Both coordinates are optional on the wire: a reading that states
        // only one (or neither) has no fix to fold, exactly like an empty
        // SPEED/NIGHT/COMPASS reading above. Defaulting the absent half to
        // 0 would fabricate a position and clobber the last real fix.
        if (!fix.hasLatitudeE7() || !fix.hasLongitudeE7()) return this
        return copy(
            location =
                LocationFix(
                    latitudeE7 = fix.latitudeE7,
                    longitudeE7 = fix.longitudeE7,
                    accuracyM = if (fix.hasAccuracyM()) fix.accuracyM else null,
                    timestampMs = if (fix.hasTimestampMs()) fix.timestampMs else null,
                ),
        )
    }

    /** Folds a SPEED reading; payload-less events keep last-known. */
    private fun SensorSnapshot.withSpeed(event: SensorEvent): SensorSnapshot =
        if (event.hasSpeed() && event.speed.hasSpeedMps()) {
            copy(speedMps = event.speed.speedMps)
        } else {
            this
        }

    /** Folds a NIGHT_MODE reading; payload-less events keep last-known. */
    private fun SensorSnapshot.withNightMode(event: SensorEvent): SensorSnapshot =
        if (event.hasNight() && event.night.hasIsNight()) {
            copy(isNight = event.night.isNight)
        } else {
            this
        }

    /** Folds a DRIVING_STATUS reading; payload-less events keep last-known. */
    private fun SensorSnapshot.withDrivingStatus(event: SensorEvent): SensorSnapshot =
        if (event.hasDrivingStatus() && event.drivingStatus.hasParked()) {
            copy(parked = event.drivingStatus.parked)
        } else {
            this
        }

    /** Folds a COMPASS heading; payload-less events keep last-known. */
    private fun SensorSnapshot.withCompass(event: SensorEvent): SensorSnapshot =
        if (event.hasCompass() && event.compass.hasHeadingDeg()) {
            copy(compassHeadingDeg = event.compass.headingDeg)
        } else {
            this
        }

    /**
     * Folds cabin and body events: climate, lighting, doors, passengers,
     * parking brake and gear. Anything else keeps the snapshot unchanged.
     */
    private fun SensorSnapshot.withComfortEvent(event: SensorEvent): SensorSnapshot =
        withClimateEvent(event).withBodyEvent(event)

    /** Folds ENVIRONMENT/HVAC readings; anything else keeps the snapshot. */
    private fun SensorSnapshot.withClimateEvent(event: SensorEvent): SensorSnapshot =
        when (event.sensorType) {
            SensorType.ENVIRONMENT_DATA ->
                if (event.hasEnvironment()) {
                    copy(environment = event.environment)
                } else {
                    this
                }
            SensorType.HVAC_DATA -> if (event.hasHvac()) copy(hvac = event.hvac) else this
            else -> this
        }

    /** Folds body readings (doors, lights, brake, gear); else unchanged. */
    private fun SensorSnapshot.withBodyEvent(event: SensorEvent): SensorSnapshot =
        when (event.sensorType) {
            SensorType.PASSENGER_DATA ->
                if (event.hasPassenger()) {
                    copy(passenger = event.passenger)
                } else {
                    this
                }
            SensorType.DOOR_DATA -> if (event.hasDoor()) copy(door = event.door) else this
            SensorType.LIGHT_DATA ->
                if (event.hasLight()) {
                    copy(light = event.light)
                } else {
                    this
                }
            SensorType.PARKING_BRAKE ->
                if (event.hasParkingBrake()) {
                    copy(parkingBrake = event.parkingBrake)
                } else {
                    this
                }
            SensorType.GEAR -> if (event.hasGear()) copy(gear = event.gear) else this
            else -> this
        }

    /**
     * Folds running-gear events: engine, odometer, fuel, diagnostics, tires,
     * motion sensors and satellite fixes. Anything else keeps the snapshot
     * unchanged.
     */
    private fun SensorSnapshot.withChassisEvent(event: SensorEvent): SensorSnapshot =
        withEngineEvent(event).withMotionEvent(event)

    /** Folds engine/drivetrain readings (rpm, odo, fuel, OBD-II); else unchanged. */
    private fun SensorSnapshot.withEngineEvent(event: SensorEvent): SensorSnapshot =
        when (event.sensorType) {
            SensorType.RPM -> if (event.hasRpm()) copy(rpm = event.rpm) else this
            SensorType.ODOMETER ->
                if (event.hasOdometer()) {
                    copy(odometer = event.odometer)
                } else {
                    this
                }
            SensorType.FUEL -> if (event.hasFuel()) copy(fuel = event.fuel) else this
            SensorType.OBDII_DIAGNOSTIC_CODE ->
                if (event.hasObdii()) {
                    copy(obdii = event.obdii)
                } else {
                    this
                }
            else -> this
        }

    /** Folds motion readings (dead-reckoning, tires, IMU, GPS); else unchanged. */
    private fun SensorSnapshot.withMotionEvent(event: SensorEvent): SensorSnapshot =
        when (event.sensorType) {
            SensorType.DEAD_RECKONING_DATA ->
                if (event.hasDeadReckoning()) {
                    copy(deadReckoning = event.deadReckoning)
                } else {
                    this
                }
            SensorType.TIRE_PRESSURE_DATA ->
                if (event.hasTirePressure()) {
                    copy(tirePressure = event.tirePressure)
                } else {
                    this
                }
            SensorType.ACCELEROMETER_DATA ->
                if (event.hasAccelerometer()) {
                    copy(accelerometer = event.accelerometer)
                } else {
                    this
                }
            SensorType.GYROSCOPE_DATA ->
                if (event.hasGyroscope()) {
                    copy(gyroscope = event.gyroscope)
                } else {
                    this
                }
            SensorType.GPS_SATELLITE_DATA ->
                if (event.hasGpsSatellite()) {
                    copy(gpsSatellite = event.gpsSatellite)
                } else {
                    this
                }
            else -> this
        }

    /**
     * Folds energy, toll and trailer events. The last two carry no payload
     * (MISSING -- see `gal/sensors.proto`), so they -- and anything unknown
     * here -- keep the snapshot unchanged.
     */
    private fun SensorSnapshot.withPowertrainEvent(event: SensorEvent): SensorSnapshot =
        when (event.sensorType) {
            SensorType.TOLL_CARD ->
                if (event.hasTollCard()) {
                    copy(tollCard = event.tollCard)
                } else {
                    this
                }
            SensorType.RAW_VEHICLE_ENERGY_MODEL ->
                if (event.hasRawVehicleEnergy()) {
                    copy(rawVehicleEnergy = event.rawVehicleEnergy)
                } else {
                    this
                }
            SensorType.RAW_EV_TRIP_SETTINGS ->
                if (event.hasRawEvTrip()) {
                    copy(rawEvTrip = event.rawEvTrip)
                } else {
                    this
                }
            // MISSING payloads (`gal/sensors.proto`): `xgu` unrecovered,
            // `xon` empty -- nothing to fold, last-known stands.
            SensorType.VEHICLE_ENERGY_MODEL_DATA,
            SensorType.TRAILER_DATA,
            -> this
            else -> this
        }
}

/** A classified inbound sensor-channel message. Anything else on the channel is [Observed]. */
sealed interface InboundSensor {
    /**
     * The head unit answered a subscription (0x8002); [status] 0 means
     * subscribed. The wire (`xnv`/`xow`) carries no sensor type -- the owner
     * attributes answers FIFO in subscribe order (see [SensorCodec]).
     */
    data class Subscribed(
        val status: Int,
    ) : InboundSensor

    /** Streamed readings (0x8003); empty when the batch carried no events. */
    data class Readings(
        val events: List<SensorEvent>,
    ) : InboundSensor

    /**
     * A subscription or stream failure (0x8004).
     *
     * NOTE the alias: 0x8004 is MediaAck on media channels and the messaging
     * ACTION on ch14, so this only ever means SensorError on ch7. Owners must
     * scope by channel id -- the 0x04 CONTROL frame flag never enters routing.
     */
    data class Error(
        val type: SensorType,
        val status: Int,
    ) : InboundSensor

    /** Malformed bytes, a future extension, anything unclassified. Observed, never fatal. */
    data class Observed(
        val type: Int,
    ) : InboundSensor
}

/**
 * Pure sensor-channel (SENSOR_SOURCE, service 7) codecs.
 *
 * Android-free like everything else in this module, so subscribing, batch
 * decoding and the last-known fold are all host-testable. The car owns the
 * sensors: the phone SENDS [GalMessage.Sensor.SENSOR_REQUEST] to subscribe
 * and RECEIVES [GalMessage.Sensor.SENSOR_RESPONSE], [GalMessage.Sensor.SENSOR_BATCH]
 * and [GalMessage.Sensor.SENSOR_ERROR]. Sends go out with
 * `GalConnection.send(channelId, type, payload)` -- always encrypted, never
 * CONTROL-flagged, like all service-channel traffic.
 *
 * Direction ground truth (auto/docs/FINDINGS.md section 2, the `rvb`
 * endpoint): `xnu` request fields are (1 sensor_type, 2 min_update_period).
 * The `xnv` response is a bare status (`xow`: field 1 only, no type echo --
 * gearhead's `jcd.s` waits synchronously per subscribe, so answers need no
 * attribution; batched senders match FIFO in send order). Every other field
 * number here is MA sender-defined -- the teardown never recovered the
 * `xnr`/`xns` layouts -- so exact-bytes tests pin OUR numbering to catch an
 * accidental renumber here, not at a DHU.
 */
object SensorCodec {
    /**
     * How long a subscribe (0x8001) may go unanswered before it is a timeout.
     * The `rvb` endpoint is synchronous with a 2000 ms timeout (documented
     * `GalMessage.Sensor`, `gal/sensors.proto`); enforced by
     * [SensorRequestTracker], which the ch7 owner drives.
     */
    const val REQUEST_TIMEOUT_MS = 2_000L

    /**
     * Status for a locally synthesized timeout error. Never a head-unit
     * status on the wire: timeout errors are built phone-side by
     * [SensorRequestTracker.takeTimedOut], never parsed, so this marker
     * cannot collide with anything the head unit sends.
     */
    const val TIMEOUT_STATUS = -1

    /**
     * Default subscribe period: gearhead's `jcd.s(xoz, long)` always writes
     * `xov` field 2, and every mined subscribe call site (`jqs`, `sbl`)
     * passes 0 (fastest rate; -1 is unsubscribe-only, see `rvp` and
     * [GalMessage.Sensor.UNSUBSCRIBE_PERIOD]). Omitting field 2 earns
     * STATUS_UNEXPECTED_MESSAGE on the DHU loopback.
     */
    const val DEFAULT_SUBSCRIBE_PERIOD_MS = 0L

    /**
     * The subscription set: all 26 `xny` types in dumper order. The name is
     * kept for the ch7 owner, which iterates it for subscribes and
     * unsubscribes; it no longer means "stub-only". The head unit answers
     * each subscribe (or errors per type, observed and non-fatal), and
     * unanswered subscribes surface through [SensorRequestTracker] after
     * [REQUEST_TIMEOUT_MS].
     */
    val STUB_SUBSCRIPTIONS: List<SensorType> =
        listOf(
            SensorType.LOCATION,
            SensorType.COMPASS,
            SensorType.SPEED,
            SensorType.RPM,
            SensorType.ODOMETER,
            SensorType.FUEL,
            SensorType.PARKING_BRAKE,
            SensorType.GEAR,
            SensorType.OBDII_DIAGNOSTIC_CODE,
            SensorType.NIGHT_MODE,
            SensorType.ENVIRONMENT_DATA,
            SensorType.HVAC_DATA,
            SensorType.DRIVING_STATUS_DATA,
            SensorType.DEAD_RECKONING_DATA,
            SensorType.PASSENGER_DATA,
            SensorType.DOOR_DATA,
            SensorType.LIGHT_DATA,
            SensorType.TIRE_PRESSURE_DATA,
            SensorType.ACCELEROMETER_DATA,
            SensorType.GYROSCOPE_DATA,
            SensorType.GPS_SATELLITE_DATA,
            SensorType.TOLL_CARD,
            SensorType.VEHICLE_ENERGY_MODEL_DATA,
            SensorType.TRAILER_DATA,
            SensorType.RAW_VEHICLE_ENERGY_MODEL,
            SensorType.RAW_EV_TRIP_SETTINGS,
        )

    /**
     * Phone -> HU: subscribe to [type]. Field 2 is always written (gearhead's
     * `jcd.s` unconditionally sets it; mined call sites pass 0): omitting it
     * earns STATUS_UNEXPECTED_MESSAGE. Pass a positive value to slow a chatty
     * sensor down, [GalMessage.Sensor.UNSUBSCRIBE_PERIOD] to unsubscribe.
     */
    fun encodeSubscribe(
        type: SensorType,
        minPeriodMs: Long = DEFAULT_SUBSCRIBE_PERIOD_MS,
    ): Pair<Int, ByteArray> {
        val builder = SensorRequest.newBuilder().setSensorType(type)
        builder.minUpdatePeriodMs = minPeriodMs
        return GalMessage.Sensor.SENSOR_REQUEST to builder.build().toByteArray()
    }

    /** Phone -> HU: unsubscribe (a request with period -1). */
    fun encodeUnsubscribe(type: SensorType): Pair<Int, ByteArray> =
        encodeSubscribe(type, GalMessage.Sensor.UNSUBSCRIBE_PERIOD)

    /**
     * Parses a HU -> phone subscription answer, throwing on malformed bytes
     * like every other generated parser here. Callers that must survive
     * hostile traffic use [decodeInbound] instead.
     */
    fun decodeResponse(payload: ByteArray): SensorResponse = SensorResponse.parseFrom(payload)

    /**
     * Classifies one inbound ch7 message, never throwing: malformed bytes,
     * uninitialized payloads (a required field dropped, e.g. an unknown enum
     * the lite runtime refused) and unknown types all decode to
     * [InboundSensor.Observed] -- the pump logs them and carries on.
     *
     * Route by channel id before calling: 0x8004 is aliased across services
     * (MediaAck on media channels, ACTION on ch14), so only ch7 traffic
     * belongs here.
     */
    fun decodeInbound(
        type: Int,
        payload: ByteArray,
    ): InboundSensor =
        when (type) {
            GalMessage.Sensor.SENSOR_RESPONSE ->
                runCatching { SensorResponse.parseFrom(payload) }
                    .getOrNull()
                    ?.takeIf { it.hasStatus() }
                    ?.let { InboundSensor.Subscribed(it.status) }
                    ?: InboundSensor.Observed(type)
            GalMessage.Sensor.SENSOR_BATCH -> decodeSensorBatch(payload) ?: InboundSensor.Observed(type)
            GalMessage.Sensor.SENSOR_ERROR ->
                runCatching { SensorError.parseFrom(payload) }
                    .getOrNull()
                    ?.takeIf { it.isInitialized }
                    ?.let { InboundSensor.Error(it.sensorType, if (it.hasStatus()) it.status else 0) }
                    ?: InboundSensor.Observed(type)
            else -> InboundSensor.Observed(type)
        }

    /**
     * Decodes a `0x8003` sensor batch, supporting both synthetic [SensorBatch.events]
     * and real GAL wire (`zlz`) per-type repeated fields (`night_mode_data = 10`,
     * `driving_status_data = 13`). Falls back to [WireSensorBatch] when field 1
     * carries a live HU LocationData message that does not satisfy synthetic
     * `SensorEvent` required fields.
     */
    private fun decodeSensorBatch(payload: ByteArray): InboundSensor.Readings? {
        val batch = runCatching { SensorBatch.parseFrom(payload) }.getOrNull()
        if (batch != null && batch.isInitialized) {
            val events =
                buildList {
                    addAll(batch.eventsList)
                    addWireReadings(batch.nightModeDataList, batch.drivingStatusDataList)
                }
            return InboundSensor.Readings(events)
        }
        val wire = runCatching { WireSensorBatch.parseFrom(payload) }.getOrNull() ?: return null
        val wireEvents =
            buildList {
                addWireReadings(wire.nightModeDataList, wire.drivingStatusDataList)
            }
        return if (wireEvents.isNotEmpty()) InboundSensor.Readings(wireEvents) else null
    }

    private fun MutableList<SensorEvent>.addWireReadings(
        nights: List<NightReading>,
        drivingStatuses: List<WireDrivingStatus>,
    ) {
        for (night in nights) {
            add(
                SensorEvent
                    .newBuilder()
                    .setSensorType(SensorType.NIGHT_MODE)
                    .setNight(night)
                    .build(),
            )
        }
        for (driving in drivingStatuses) {
            if (driving.hasStatus()) {
                add(
                    SensorEvent
                        .newBuilder()
                        .setSensorType(SensorType.DRIVING_STATUS_DATA)
                        .setDrivingStatus(
                            DrivingStatusReading
                                .newBuilder()
                                .setParked(driving.status == 0),
                        ).build(),
                )
            }
        }
    }

    /** Builds one batch carrying location, for tests and head-unit stand-ins. */
    fun buildLocationBatch(
        latitudeE7: Long,
        longitudeE7: Long,
        accuracyM: Int? = null,
        timestampMs: Long? = null,
    ): ByteArray {
        val fix =
            LocationReading
                .newBuilder()
                .setLatitudeE7(latitudeE7)
                .setLongitudeE7(longitudeE7)
        if (accuracyM != null) fix.accuracyM = accuracyM
        if (timestampMs != null) fix.timestampMs = timestampMs
        return SensorBatch
            .newBuilder()
            .addEvents(
                SensorEvent
                    .newBuilder()
                    .setSensorType(SensorType.LOCATION)
                    .setLocation(fix),
            ).build()
            .toByteArray()
    }

    /** Builds one batch carrying speed, for tests and head-unit stand-ins. */
    fun buildSpeedBatch(speedMps: Double): ByteArray =
        SensorBatch
            .newBuilder()
            .addEvents(
                SensorEvent
                    .newBuilder()
                    .setSensorType(SensorType.SPEED)
                    .setSpeed(SpeedReading.newBuilder().setSpeedMps(speedMps)),
            ).build()
            .toByteArray()

    /** Builds one batch carrying night mode, for tests and head-unit stand-ins. */
    fun buildNightBatch(isNight: Boolean): ByteArray =
        SensorBatch
            .newBuilder()
            .addEvents(
                SensorEvent
                    .newBuilder()
                    .setSensorType(SensorType.NIGHT_MODE)
                    .setNight(NightReading.newBuilder().setIsNight(isNight)),
            ).build()
            .toByteArray()

    /** Builds one batch carrying parked state, for tests and head-unit stand-ins. */
    fun buildDrivingStatusBatch(parked: Boolean): ByteArray =
        SensorBatch
            .newBuilder()
            .addEvents(
                SensorEvent
                    .newBuilder()
                    .setSensorType(SensorType.DRIVING_STATUS_DATA)
                    .setDrivingStatus(DrivingStatusReading.newBuilder().setParked(parked)),
            ).build()
            .toByteArray()

    /** Builds one batch carrying compass heading, for tests and head-unit stand-ins. */
    fun buildCompassBatch(headingDeg: Int): ByteArray =
        SensorBatch
            .newBuilder()
            .addEvents(
                SensorEvent
                    .newBuilder()
                    .setSensorType(SensorType.COMPASS)
                    .setCompass(
                        CompassReading
                            .newBuilder()
                            .setHeadingDeg(headingDeg),
                    ),
            ).build()
            .toByteArray()
}

/**
 * Tracks ch7 subscribes against the 2 s `rvb` timeout.
 *
 * The owner marks each subscribe it sends and each subscription answer it
 * receives; [takeTimedOut] reports the subscribes that went unanswered as
 * synthesized [InboundSensor.Error]s (status [SensorCodec.TIMEOUT_STATUS]),
 * each exactly once. Timestamps are explicit millisecond values (not a
 * clock) so the whole thing stays Android-free and host-testable.
 *
 * Wiring note: the ch7 owner does not drive this yet -- subscribes go out
 * fire-and-forget from `SensorChannel.onChannelOpen`. When it is wired, mark
 * answers in the `Subscribed` branch and sweep timeouts on a 2 s tick or
 * before each new subscribe round.
 */
class SensorRequestTracker {
    private val requestedAt = mutableMapOf<SensorType, Long>()

    /** Records a subscribe sent at [nowMs]. Re-sending restarts the timeout. */
    fun markRequested(
        type: SensorType,
        nowMs: Long,
    ) {
        requestedAt[type] = nowMs
    }

    /** Records the subscription answer: no timeout can fire for [type] now. */
    fun markAnswered(type: SensorType) {
        requestedAt.remove(type)
    }

    /**
     * Subscribes older than [timeoutMs] with no answer, as errors. Each is
     * reported once: taking them clears them, so a still-silent head unit
     * must be re-marked (re-subscribed) to time out again.
     */
    fun takeTimedOut(
        nowMs: Long,
        timeoutMs: Long = SensorCodec.REQUEST_TIMEOUT_MS,
    ): List<InboundSensor.Error> {
        val timedOut =
            requestedAt
                .filter { nowMs - it.value >= timeoutMs }
                .keys
                .toList()
        timedOut.forEach { requestedAt.remove(it) }
        return timedOut.map { InboundSensor.Error(it, SensorCodec.TIMEOUT_STATUS) }
    }
}
