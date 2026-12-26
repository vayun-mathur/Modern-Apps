package com.vayunmathur.rewind.data
import androidx.room3.*
import com.vayunmathur.library.room.RoomRepository
import com.vayunmathur.library.util.DatabaseItem
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
const val DB_NAME="rewind-db"
@Serializable @Entity data class Segment(@PrimaryKey(autoGenerate=true) override val id:Long=0,val syncId:String="",val startedAt:Long=0,val text:String="",val speaker:String="Speaker 1",val conversationId:String=""):DatabaseItem
@Dao interface SegmentDao{
 @Query("SELECT * FROM Segment ORDER BY startedAt DESC") fun allFlow():Flow<List<Segment>>
 @Insert(onConflict=OnConflictStrategy.IGNORE) suspend fun insert(v:Segment):Long
 @Query("SELECT COUNT(*) FROM Segment WHERE syncId=:s") suspend fun countSync(s:String):Int
 @Query("SELECT * FROM Segment WHERE syncId=:s LIMIT 1") suspend fun bySync(s:String):Segment?
 @Update suspend fun update(v:Segment)
 @Query("DELETE FROM Segment") suspend fun clear()
}
@Database(entities=[Segment::class],version=1,exportSchema=true) abstract class RewindDatabase:RoomDatabase(){abstract fun dao():SegmentDao; companion object:com.vayunmathur.library.util.DatabaseMigrations{override val migrations:List<androidx.room3.migration.Migration> = emptyList()}}
class RewindRepository private constructor(ctx:android.content.Context):RoomRepository<RewindDatabase>(ctx,RewindDatabase::class,DB_NAME){
 private val dao get()=db.dao(); val segments:Flow<List<Segment>> get()=dao.allFlow()
 suspend fun add(s:Segment){ val existing=if(s.syncId.isNotEmpty()) dao.bySync(s.syncId) else null; if(existing!=null) dao.update(existing.copy(text=s.text,speaker=s.speaker,conversationId=s.conversationId)) else dao.insert(s) }
 suspend fun clear()=dao.clear()
 companion object{ @Volatile private var i:RewindRepository?=null; fun get(c:android.content.Context)=i?:synchronized(this){i?:RewindRepository(c).also{i=it}} }
}
