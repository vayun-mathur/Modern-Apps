package com.vayunmathur.home.data

import androidx.room3.ColumnTypeConverter
import androidx.room3.ColumnTypeConverters
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
import androidx.room3.migration.Migration
import androidx.sqlite.execSQL
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

const val DB_NAME = "home-db"

/** A persisted room in the hub home. */
@Entity
data class HubRoomRow(
    @PrimaryKey val id: String,
    val name: String,
)

/**
 * A persisted device in the hub registry. [endpointsJson] maps endpoint id
 * to cluster ids (Matter-shaped; see domain model). [backend] is the
 * DeviceBackend name that drives the device today.
 */
@Entity
data class HubDeviceRow(
    @PrimaryKey val nodeId: Long,
    val name: String,
    val roomId: String?,
    val backend: String,
    val endpointsJson: String,
    val reachable: Boolean = true,
    // Matter node records (v2): fabric/vendor/product/device-type plus the
    // commissioning lifecycle name. Null/absent for hub-local devices.
    val fabricId: Long? = null,
    val vendorId: Int? = null,
    val productId: Int? = null,
    val deviceType: Int? = null,
    val commissioningState: String = "OPERATIONAL",
)

/** A persisted attribute value (the hub's current state for one attribute). */
@Entity(primaryKeys = ["nodeId", "endpointId", "clusterId", "attributeId"])
data class HubAttributeRow(
    val nodeId: Long,
    val endpointId: Int,
    val clusterId: Int,
    val attributeId: Int,
    val value: String,
)

/** Converters for the endpoints map. Decoding never throws. */
class HomeConverters {
    @ColumnTypeConverter
    fun fromEndpoints(value: Map<Int, List<Int>>): String = Json.encodeToString(value)

    /** Tolerant: a malformed value reads as no endpoints, never a failed query. */
    @ColumnTypeConverter
    fun toEndpoints(value: String): Map<Int, List<Int>> =
        try {
            Json.decodeFromString<Map<Int, List<Int>>>(value)
        } catch (_: SerializationException) {
            emptyMap()
        } catch (_: IllegalArgumentException) {
            emptyMap()
        }
}

/** DAO for rooms. */
@Dao
interface HubRoomDao {
    @Query("SELECT * FROM HubRoomRow ORDER BY name")
    fun getAllFlow(): Flow<List<HubRoomRow>>

    @Upsert
    suspend fun upsert(row: HubRoomRow)

    @Query("DELETE FROM HubRoomRow")
    suspend fun deleteAll()
}

/** DAO for devices. */
@Dao
interface HubDeviceDao {
    @Query("SELECT * FROM HubDeviceRow ORDER BY name")
    fun getAllFlow(): Flow<List<HubDeviceRow>>

    @Query("SELECT * FROM HubDeviceRow WHERE nodeId = :nodeId")
    suspend fun getById(nodeId: Long): HubDeviceRow?

    @Upsert
    suspend fun upsert(row: HubDeviceRow)

    @Query("DELETE FROM HubDeviceRow")
    suspend fun deleteAll()
}

/** DAO for attribute values. */
@Dao
interface HubAttributeDao {
    @Query("SELECT * FROM HubAttributeRow")
    fun getAllFlow(): Flow<List<HubAttributeRow>>

    @Upsert
    suspend fun upsert(row: HubAttributeRow)

    @Query("DELETE FROM HubAttributeRow")
    suspend fun deleteAll()
}

/** Hub database: homes/rooms/devices/endpoints with Matter-shaped state. */
@Database(
    entities = [HubRoomRow::class, HubDeviceRow::class, HubAttributeRow::class],
    version = 2,
    exportSchema = true,
)
@ColumnTypeConverters(HomeConverters::class)
abstract class HomeDatabase : RoomDatabase() {
    abstract fun roomDao(): HubRoomDao

    abstract fun deviceDao(): HubDeviceDao

    abstract fun attributeDao(): HubAttributeDao

    /** Constants and factories for this type. */
    companion object {
        // v2 adds the Matter node record columns. Existing rows are
        // hub-local devices: nullable ids stay null and the lifecycle
        // default keeps them OPERATIONAL, exactly as v1 behaved.
        val MIGRATION_1_2: Migration =
            Migration(1, 2) {
                it.execSQL("ALTER TABLE `HubDeviceRow` ADD COLUMN `fabricId` INTEGER")
                it.execSQL("ALTER TABLE `HubDeviceRow` ADD COLUMN `vendorId` INTEGER")
                it.execSQL("ALTER TABLE `HubDeviceRow` ADD COLUMN `productId` INTEGER")
                it.execSQL("ALTER TABLE `HubDeviceRow` ADD COLUMN `deviceType` INTEGER")
                it.execSQL(
                    "ALTER TABLE `HubDeviceRow` ADD COLUMN `commissioningState` TEXT NOT NULL DEFAULT 'OPERATIONAL'",
                )
            }

        val migrations: List<Migration> = listOf(MIGRATION_1_2)
    }
}
