package com.vayunmathur.photos.data

import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.PrimaryKey
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow

/**
 * One person found by face clustering (see [com.vayunmathur.photos.domain.clusterFaces]).
 *
 * [centroid] is the normalised mean of the person's clusterable face embeddings, packed
 * as bytes, and [faceCount] counts every face assigned to it; both are rewritten by each
 * clustering pass. The row id survives re-clustering when the new cluster mostly holds
 * this person's faces ([com.vayunmathur.photos.domain.resolveIdentities]).
 *
 * [name] is the individual cluster's user-chosen name from the contact picker, or null
 * until named. There is no representative face here: the cluster's best face is a pure
 * function of the [PhotoFace] rows, picked at read time.
 *
 * [groupId] and [groupName] represent user-created lossless face merges: when two or
 * more clusters are dragged together, all constituent rows share a non-null [groupId]
 * (the drop target's canonical id) and [groupName] while keeping each original cluster's
 * [id], [name], and [PhotoFace.clusterId] assignments intact so ungrouping restores the
 * original clusters without re-running clustering.
 *
 * [sortOrder] persists the user's custom People-grid position across restarts and
 * re-clustering; null means newly discovered / unordered (appends after ordered tiles
 * sorted by photo count descending).
 */
@Entity(indices = [Index(value = ["groupId"])])
data class Person(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val centroid: ByteArray,
    val faceCount: Int,
    val name: String?,
    val groupId: Long? = null,
    val groupName: String? = null,
    val sortOrder: Int? = null,
)

/**
 * A face detected in a library photo. [clusterId] is the [Person] it was grouped into,
 * or null if it belongs to no person. [embedding] is kept so every clustering pass can
 * re-group all faces without re-scanning photos. [clusterable] records whether the face
 * passed [com.vayunmathur.photos.domain.FaceQuality]; only clusterable faces form
 * persons, the rest can only attach to one.
 *
 * [left]/[top]/[right]/[bottom] are the detector's box normalised 0..1, and
 * [srcWidth]/[srcHeight] are the dimensions of the bitmap it was measured
 * against. ImageDecoder applies EXIF rotation, so those are *display*
 * orientation — unlike [Photo.width]/[Photo.height], which come from MediaStore
 * un-corrected and are transposed for rotated JPEGs. They are duplicated across
 * a photo's face rows, which is the price of not needing a second table.
 */
@Entity(indices = [Index(value = ["photoId"]), Index(value = ["clusterId"])])
data class PhotoFace(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val photoId: Long,
    val clusterId: Long?,
    val embedding: ByteArray,
    val clusterable: Boolean,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val srcWidth: Int,
    val srcHeight: Int,
)

/**
 * A face's geometry without its 512-float [PhotoFace.embedding] BLOB.
 *
 * The UI needs where a face is and which cluster it belongs to, never the
 * vector — and the vector dwarfs everything else on the row. Selecting it for
 * the three view flows meant shipping the whole embedding table into memory on
 * every face write during a scan.
 */
data class FaceGeometry(
    val photoId: Long,
    val clusterId: Long?,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val srcWidth: Int,
    val srcHeight: Int,
)

/** What one clustering pass reads per face. */
data class FaceClusterRow(
    val id: Long,
    val clusterId: Long?,
    val embedding: ByteArray,
    val clusterable: Boolean,
)

/** Contract for face dao. */
@Dao
interface FaceDao {
    @Insert
    suspend fun insertPerson(person: Person): Long

    @Query("SELECT * FROM Person")
    suspend fun getPersons(): List<Person>

    /** All clusters, for the People view. */
    @Query("SELECT * FROM Person")
    fun personsFlow(): Flow<List<Person>>

    @Query("DELETE FROM Person")
    suspend fun clearPersons()

    @Query("DELETE FROM Person WHERE id = :id")
    suspend fun deletePerson(id: Long)

    /** Name an individual cluster (or clear its name with null). */
    @Query("UPDATE Person SET name = :name WHERE id = :id")
    suspend fun setPersonName(id: Long, name: String?)

    /** Name every constituent cluster in a merged group; returns the number of rows updated. */
    @Query("UPDATE Person SET groupName = :name WHERE groupId = :groupId")
    suspend fun setGroupName(groupId: Long, name: String?): Int

    /** Link constituent clusters [ids] into one merged face group. */
    @Query("UPDATE Person SET groupId = :groupId, groupName = :groupName, sortOrder = :sortOrder WHERE id IN (:ids)")
    suspend fun assignGroup(ids: List<Long>, groupId: Long, groupName: String?, sortOrder: Int?)

    /** Losslessly ungroup a merged face group back into its constituent clusters. */
    @Query("UPDATE Person SET groupId = NULL, groupName = NULL WHERE groupId = :groupId")
    suspend fun clearGroup(groupId: Long)

    /** Persist custom People-grid position for an individual cluster or a merged group. */
    @Query("UPDATE Person SET sortOrder = :sortOrder WHERE id = :id OR groupId = :id")
    suspend fun setSortOrderForIdOrGroup(id: Long, sortOrder: Int)

    /**
     * Dissolve any merged group reduced to a single surviving member (e.g. after a
     * sibling's photos were deleted or re-clustering retired a member), carrying the
     * group's name onto that survivor if it was unnamed.
     */
    @Query(
        "UPDATE Person SET name = COALESCE(name, groupName), groupId = NULL, groupName = NULL " +
            "WHERE groupId IN (" +
            "SELECT groupId FROM Person WHERE groupId IS NOT NULL GROUP BY groupId HAVING COUNT(*) < 2" +
            ")"
    )
    suspend fun dissolveSingletonGroups()

    /** Persons no face points at any more (e.g. after their photos were deleted). */
    @Query("DELETE FROM Person WHERE NOT EXISTS (SELECT 1 FROM PhotoFace WHERE PhotoFace.clusterId = Person.id)")
    suspend fun deletePersonsWithNoFaces()

    /**
     * Update only the columns the clustering pass owns.
     *
     * Deliberately not an `@Update` of the whole [Person]: clustering works from a
     * snapshot, so writing the entire row would clobber a [Person.name] the user
     * entered *while* it was running.
     */
    @Query("UPDATE Person SET centroid = :centroid, faceCount = :faceCount WHERE id = :id")
    suspend fun updateClusterCentroid(id: Long, centroid: ByteArray, faceCount: Int)

    @Insert
    suspend fun insertPhotoFaces(faces: List<PhotoFace>)

    @Query("DELETE FROM PhotoFace WHERE photoId IN (:photoIds)")
    suspend fun deletePhotoFacesByPhotoIds(photoIds: List<Long>)

    @Query("DELETE FROM PhotoFace")
    suspend fun clearPhotoFaces()

    /** Every face's embedding and current person, for a clustering pass. */
    @Query("SELECT id, clusterId, embedding, clusterable FROM PhotoFace")
    suspend fun getClusterRows(): List<FaceClusterRow>

    @Query("UPDATE PhotoFace SET clusterId = NULL")
    suspend fun clearClusterAssignments()

    /** Keep [ids] under SQLite's bound-parameter limit; see [FaceRepository.applyClustering]. */
    @Query("UPDATE PhotoFace SET clusterId = :clusterId WHERE id IN (:ids)")
    suspend fun assignFaces(ids: List<Long>, clusterId: Long)

    /**
     * Every detected face's geometry, for grouping photos by cluster in the UI.
     * Excludes [PhotoFace.embedding]; see [FaceGeometry].
     */
    @Query("SELECT photoId, clusterId, `left`, `top`, `right`, `bottom`, srcWidth, srcHeight FROM PhotoFace")
    fun faceGeometryFlow(): Flow<List<FaceGeometry>>

    @Query(
        "SELECT DISTINCT photoId FROM PhotoFace " +
            "WHERE clusterId = :clusterId " +
            "OR clusterId IN (SELECT id FROM Person WHERE groupId = :clusterId)"
    )
    suspend fun photoIdsForCluster(clusterId: Long): List<Long>
}
