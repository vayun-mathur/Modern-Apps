package com.vayunmathur.weather.sync
import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.weather.data.WearWeatherStore
import com.vayunmathur.library.wearlink.weather.WearWeatherProtocol
import com.vayunmathur.library.wearlink.weather.WearWeatherSnapshot
import com.vayunmathur.library.wearlink.weather.WearWatchState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
/**
 * Watch side of the Watch conduit client for Weather: snapshot data items
 * land in [WearWeatherStore], watch state goes back as a data item, and
 * request-sync is a message. Transport is `WearLinkClientNode` (Messenger
 * to the Watch app's conduit service); this app owns no RFCOMM link.
 * Delivery is bound to this process being alive; there is no
 * Play-services listener service. With the Watch app absent the node
 * reports NotInstalled/Unavailable and the watch keeps rendering the
 * locally stored snapshot.
 */
object WearLinkBridge {
    private const val TAG="WearLinkBridge"; private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    @Volatile private var node:WearLinkClientNode?=null
    fun get(c:Context):WearLinkClientNode{ val a=c.applicationContext; return node?:synchronized(this){node?:create(a).also{node=it}} }
    private fun create(c:Context):WearLinkClientNode{
        val l=object:WearLinkListener{ override fun onData(path:String,body:ByteArray){ if(path!=WearWeatherProtocol.SNAPSHOT_PATH)return
            val s=runCatching{WearWeatherProtocol.json.decodeFromString<WearWeatherSnapshot>(body.decodeToString())}.getOrNull()?:run{Log.status(TAG,"malformed snapshot");return}
            WearWeatherStore.get(c).setSnapshot(s) } }
        // Conduit appId = first path segment of the weather paths (the
        // ConduitProtocol route key), not the RFCOMM handshake capability.
        return WearLinkClientNode(
            c,
            ConduitProtocol.routeKey(WearWeatherProtocol.SNAPSHOT_PATH),
            l,
        ).also{it.start()}
    }
    fun publishWatchState(c:Context,s:WearWeatherSnapshot){ scope.launch{ get(c).putData(WearWeatherProtocol.WATCH_STATE_PATH, WearWeatherProtocol.json.encodeToString(WearWatchState(s.generatedAtMillis,s.locations.size)).encodeToByteArray()) } }
    suspend fun requestSync(c:Context):Boolean=get(c).sendMessage(WearWeatherProtocol.REQUEST_SYNC_PATH,ByteArray(0))
}
/**
 * Asks the phone for a fresh snapshot over the conduit. Returns false when
 * the conduit link is not connected — the watch keeps rendering its last
 * synced copy, and the UI says exactly that instead of pretending a sync
 * happened.
 */
suspend fun requestWearSync(c:Context):Boolean=WearLinkBridge.requestSync(c)
