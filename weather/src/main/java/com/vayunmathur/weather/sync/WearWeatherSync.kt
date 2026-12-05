package com.vayunmathur.weather.sync
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.weather.data.WeatherRepository
import com.vayunmathur.weather.data.weatherJson
import com.vayunmathur.library.wearlink.weather.WearWeatherCurrent
import com.vayunmathur.library.wearlink.weather.WearWeatherDay
import com.vayunmathur.library.wearlink.weather.WearWeatherHour
import com.vayunmathur.library.wearlink.weather.WearWeatherLocation
import com.vayunmathur.library.wearlink.weather.WearWeatherProtocol
import com.vayunmathur.library.wearlink.weather.WearWeatherSnapshot
import com.vayunmathur.library.wearlink.weather.WearWatchState
import com.vayunmathur.library.wearlink.weather.buildWearWeatherSnapshot
import com.vayunmathur.weather.domain.roundCoord
import com.vayunmathur.weather.domain.todayIndex
import com.vayunmathur.weather.network.Daily
import com.vayunmathur.weather.network.ForecastResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

data class WearSyncState(val companionPresent:Boolean=false, val lastPublishedAtMillis:Long?=null, val lastWatchAppliedAtMillis:Long?=null, val lastPublishedLocationCount:Int=0)

/**
 * Phone side of the wear sync over the Watch conduit client
 * (:library:wearlink `WearLinkClientNode`: a Messenger binding to the
 * Watch app's conduit service, not an RFCOMM link this app owns):
 * presence is the peer-link Connected state the conduit reports, the
 * weather snapshot is a data item, and the watch's request-sync is a
 * message handled here while this process lives. There is no
 * Play-services listener service: a request arriving while the phone app
 * is dead waits until it next runs, and the snapshot republishes on
 * reconnect and on every forecast refresh. Absence of a watch (or of
 * the Watch app, reported as NotInstalled/Unavailable) is a normal
 * state, never an error.
 */
class WearWeatherSync private constructor(context:Context){
 companion object{ private const val TAG="WearWeatherSync"; @Volatile private var i:WearWeatherSync?=null
  fun get(c:Context):WearWeatherSync=i?:synchronized(this){i?:WearWeatherSync(c.applicationContext).also{i=it}} }
 private val appContext=context.applicationContext; private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
 private val _state=MutableStateFlow(WearSyncState()); val state:StateFlow<WearSyncState> = _state.asStateFlow()
 private val listener=object:WearLinkListener{
  override fun onData(path:String,body:ByteArray){ if(path!=WearWeatherProtocol.WATCH_STATE_PATH)return
   val ws=runCatching{WearWeatherProtocol.json.decodeFromString<WearWatchState>(body.decodeToString())}.getOrNull()?:return
   _state.update{it.copy(lastWatchAppliedAtMillis=ws.appliedGeneratedAtMillis.takeIf{a->a>0L})} }
  override fun onMessage(path:String,body:ByteArray){ if(path.endsWith("/open-on-phone")){ runCatching{ appContext.startActivity(Intent(appContext, com.vayunmathur.weather.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("wear_open_id", body.decodeToString())) }; return }; if(path==WearWeatherProtocol.REQUEST_SYNC_PATH) scope.launch{publishSnapshot()} }
 }
 // Conduit appId = first path segment of the weather paths (the
 // ConduitProtocol route key), not the RFCOMM handshake capability.
 private val node=WearLinkClientNode(
  appContext,
  ConduitProtocol.routeKey(WearWeatherProtocol.SNAPSHOT_PATH),
  listener,
 ); private var started=false
 fun start(){ if(started)return; started=true; scope.launch{ node.state.collect{ ls-> val p=ls is WearLinkState.Connected; val was=_state.value.companionPresent; _state.update{it.copy(companionPresent=p)}; if(p&&!was) publishSnapshot() } }; node.start() }
 fun onForecastRefreshed(){ scope.launch{publishSnapshot()} }
 fun syncNow(){ scope.launch{publishSnapshot()} }
 suspend fun publishSnapshot(){ val s=buildSnapshot()?:return; val sent=node.putData(WearWeatherProtocol.SNAPSHOT_PATH, WearWeatherProtocol.json.encodeToString(s).encodeToByteArray())
  if(sent) _state.update{it.copy(lastPublishedAtMillis=s.generatedAtMillis,lastPublishedLocationCount=s.locations.size)} else Log.status(TAG,"publish snapshot not delivered (conduit link not connected)") }
 private suspend fun buildSnapshot():WearWeatherSnapshot?=runCatching{
  val repo=WeatherRepository.get(appContext); val locs=repo.getLocations().sortedWith(compareByDescending<com.vayunmathur.weather.data.SavedLocation>{it.isCurrent}.thenBy{it.displayOrder})
  val candidates=locs.mapNotNull{ loc-> val cache=repo.getCache(roundCoord(loc.latitude),roundCoord(loc.longitude))?:return@mapNotNull null
   val f=runCatching{weatherJson.decodeFromString<ForecastResponse>(cache.forecastJson)}.getOrNull()?:return@mapNotNull null; mapLocation(loc,f) }
  if(candidates.isEmpty()) null else buildWearWeatherSnapshot(candidates, System.currentTimeMillis())
 }.onFailure{Log.status(TAG,"build failed: ${it.message}")}.getOrNull()

 private fun mapLocation(loc:com.vayunmathur.weather.data.SavedLocation, f:ForecastResponse):WearWeatherLocation{
  val cur=f.current; val hourlyDto=f.hourly; val dailyDto=f.daily; val startIdx=if(cur!=null&&hourlyDto!=null) hourlyDto.time.indexOfFirst{it>=cur.time}.let{if(it<0)0 else it} else 0
  val hourly=hourlyDto?.time?.drop(startIdx)?.mapIndexedNotNull{ i, t-> val idx=startIdx+i; WearWeatherHour(t, hourlyDto.temperature.getOrElse(idx){0.0}, hourlyDto.weatherCode.getOrElse(idx){-1}, hourlyDto.precipitationProbability.getOrElse(idx){0}, hourlyDto.isDay.getOrElse(idx){1}==1) }?:emptyList()
  val daily=wearDailyForecast(dailyDto, cur?.time)
  return WearWeatherLocation(loc.id, loc.name, loc.country, loc.isCurrent, f.timezone?:"UTC", cur?.let{WearWeatherCurrent(it.time,it.temperature,it.apparentTemperature,it.relativeHumidity,it.weatherCode,it.isDay==1,it.windSpeed,it.windDirection,it.pressureMsl)}, hourly, daily)
 }
}

/**
 * The watch's daily forecast starting today. The bundle's daily array
 * carries 7 past days before today (15 entries: today-7 .. today+7), so
 * slicing must start at [todayIndex] — taking from index 0 would publish
 * the past week as the forecast once the snapshot caps the list at
 * `MAX_DAILY` entries. Mirrors how the hourly series above starts at the
 * current hour, not the first (past) hour.
 */
internal fun wearDailyForecast(daily: Daily?, currentTime: String?): List<WearWeatherDay> {
 val dto = daily ?: return emptyList()
 val start = todayIndex(dto, currentTime)
 return dto.time.drop(start).mapIndexed { j, d ->
  val i = start + j
  WearWeatherDay(d, dto.weatherCode.getOrElse(i){-1}, dto.temperatureMax.getOrElse(i){0.0}, dto.temperatureMin.getOrElse(i){0.0}, dto.precipitationProbabilityMax.getOrElse(i){0})
 }
}
