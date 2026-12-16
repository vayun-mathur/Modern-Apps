package com.vayunmathur.rewind.service
import android.app.*
import android.content.*
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.vayunmathur.rewind.R
import com.vayunmathur.rewind.data.*
import com.vayunmathur.rewind.domain.Diarization
import com.vayunmathur.rewind.domain.Utterance
import com.vayunmathur.rewind.platform.OnDeviceTranscriber
import com.vayunmathur.rewind.sync.WearRewindBridge
import com.vayunmathur.library.wearlink.rewind.WearRewindSegment
import kotlinx.coroutines.*
import java.util.UUID
/** Foreground continuous capture: mic -> on-device transcription -> diarization -> Room (phone) / watch store + conduit publish (watch). Audio is never persisted; only text segments are kept. */
class CaptureService:Service(){
 private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO); private var engine:OnDeviceTranscriber?=null; private val utterances=mutableListOf<Utterance>()
 override fun onBind(i:Intent?):IBinder?=null
 override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
  if(intent?.action==ACTION_STOP){stopCapture(); stopSelf(); return START_NOT_STICKY}
  val channel="rewind_capture"; (getSystemService(NotificationManager::class.java)).createNotificationChannel(NotificationChannel(channel,getString(R.string.capture_channel),NotificationManager.IMPORTANCE_LOW))
  val notif=NotificationCompat.Builder(this,channel).setContentTitle(getString(R.string.app_name)).setContentText(getString(R.string.capture_notification)).setSmallIcon(android.R.drawable.ic_btn_speak_now).build()
  startForeground(1,notif,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
  if(engine==null){ val e=OnDeviceTranscriber(this); engine=e; e.start({at,text-> scope.launch{ utterances+=Utterance(at,text); val seg=Diarization.assign(utterances).lastOrNull()?:return@launch
   val wear=WearRewindSegment(UUID.randomUUID().toString(),seg.startedAt,seg.text,seg.speaker,seg.conversationId)
   WearRewindStore.get(this@CaptureService).add(wear); RewindRepository.get(this@CaptureService).add(Segment(syncId=wear.syncId,startedAt=wear.startedAt,text=wear.text,speaker=wear.speaker,conversationId=wear.conversationId)); WearRewindBridge.publish(this@CaptureService) } },{ scope.launch{ RewindPrefs.get(this@CaptureService).setEnabled(false) } }) }
  return START_STICKY }
 private fun stopCapture(){ engine?.stop(); engine=null; scope.launch{RewindPrefs.get(this@CaptureService).setEnabled(false)} }
 override fun onDestroy(){ stopCapture(); scope.cancel(); super.onDestroy() }
 companion object{ const val ACTION_STOP="com.vayunmathur.rewind.STOP"; fun start(c:Context){c.startForegroundService(Intent(c,CaptureService::class.java))}; fun stop(c:Context){c.startService(Intent(c,CaptureService::class.java).setAction(ACTION_STOP))} }
}
