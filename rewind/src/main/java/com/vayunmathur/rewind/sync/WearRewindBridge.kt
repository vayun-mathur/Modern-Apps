package com.vayunmathur.rewind.sync
import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.rewind.*
import com.vayunmathur.rewind.data.*
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
/** Both sides over the Watch conduit: watch publishes its segment snapshot, phone ingests into Room. No Bluetooth permission here; the Watch app owns it. */
object WearRewindBridge{
 private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO); @Volatile private var node:WearLinkClientNode?=null
 fun get(c:Context):WearLinkClientNode{ val app=c.applicationContext; return node?:synchronized(this){ node?:create(app).also{node=it} } }
 private fun create(c:Context):WearLinkClientNode{ val listener=object:WearLinkListener{ override fun onData(path:String,body:ByteArray){ if(path!=WearRewindProtocol.SEGMENTS_PATH) return; val snap=runCatching{WearRewindProtocol.json.decodeFromString<WearRewindSnapshot>(body.decodeToString())}.getOrNull()?:return; scope.launch{ val repo=RewindRepository.get(c); snap.segments.forEach{repo.add(Segment(syncId=it.syncId,startedAt=it.startedAt,text=it.text,speaker=it.speaker,conversationId=it.conversationId))} } } }
  return WearLinkClientNode(c,ConduitProtocol.routeKey(WearRewindProtocol.SEGMENTS_PATH),listener).also{it.start()} }
 fun publish(c:Context){ scope.launch{ val segs=WearRewindStore.get(c).segments.value.takeLast(WearRewindProtocol.MAX_SEGMENTS); val snap=WearRewindSnapshot(System.currentTimeMillis(),segs,segs.size>=WearRewindProtocol.MAX_SEGMENTS); runCatching{get(c).putData(WearRewindProtocol.SEGMENTS_PATH,WearRewindProtocol.json.encodeToString(snap).encodeToByteArray())}.onFailure{Log.status("WearRewindBridge","publish failed: ${it.message}")} } }
}
