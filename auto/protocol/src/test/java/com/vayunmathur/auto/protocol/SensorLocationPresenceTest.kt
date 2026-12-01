package com.vayunmathur.auto.protocol

import com.vayunmathur.auto.protocol.gal.LocationReading
import com.vayunmathur.auto.protocol.gal.SensorEvent
import com.vayunmathur.auto.protocol.gal.SensorType
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Regression: a LOCATION event whose reading carries no latitude/longitude
 * pair is a payload-object-but-no-leaf-value event, like the empty SPEED /
 * NIGHT / DRIVING_STATUS / COMPASS readings the snapshot already ignores.
 * It must keep last-known instead of fabricating a fix at (0, 0).
 */
class SensorLocationPresenceTest {

    private val seeded = SensorSnapshot(
        location = LocationFix(
            latitudeE7 = 377_699_060L,
            longitudeE7 = -1_224_195_609L,
            accuracyM = 8,
            timestampMs = 42L,
        ),
    )

    @Test
    fun `an empty location reading on the wire keeps last known`() {
        // SensorBatch{events:[{sensor_type:LOCATION, location:{}}]}:
        //   0A 04          batch field 1, 4 bytes
        //     08 01        event field 1, LOCATION = 1
        //     12 00        event field 2, empty LocationReading
        val batch = byteArrayOf(0x0A, 0x04, 0x08, 0x01, 0x12, 0x00)
        val inbound = SensorCodec.decodeInbound(GalMessage.Sensor.SENSOR_BATCH, batch)
        val events = (inbound as InboundSensor.Readings).events

        assertEquals(seeded.location, seeded.withEvents(events).location)
    }

    @Test
    fun `a location reading with only latitude keeps last known`() {
        val event = SensorEvent.newBuilder()
            .setSensorType(SensorType.LOCATION)
            .setLocation(LocationReading.newBuilder().setLatitudeE7(100_000_000L))
            .build()

        assertEquals(seeded.location, seeded.withEvents(listOf(event)).location)
    }

    @Test
    fun `a location reading with only longitude keeps last known`() {
        val event = SensorEvent.newBuilder()
            .setSensorType(SensorType.LOCATION)
            .setLocation(LocationReading.newBuilder().setLongitudeE7(100_000_000L))
            .build()

        assertEquals(seeded.location, seeded.withEvents(listOf(event)).location)
    }

    @Test
    fun `an explicit zero-zero fix still updates`() {
        // Presence, not non-zero-ness, is the guard: (0, 0) stated with both
        // fields present is a real fix and replaces last-known.
        val event = SensorEvent.newBuilder()
            .setSensorType(SensorType.LOCATION)
            .setLocation(
                LocationReading.newBuilder().setLatitudeE7(0L).setLongitudeE7(0L),
            )
            .build()

        assertEquals(
            LocationFix(0L, 0L, null, null),
            seeded.withEvents(listOf(event)).location,
        )
    }
}
