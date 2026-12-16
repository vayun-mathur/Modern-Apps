package com.vayunmathur.rewind.ui
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.wear.compose.material.*
import com.vayunmathur.rewind.R
import com.vayunmathur.rewind.data.WearRewindStore
import com.vayunmathur.rewind.service.CaptureService
import kotlinx.coroutines.flow.collectLatest
sealed interface WearRoute{ data object Home:WearRoute; data object Transcript:WearRoute }
/** Watch home: continuous-listening toggle + today's count. Never mentions the phone (silent conduit sync). */
@Composable fun WearHomeScreen(store:WearRewindStore,onOpen:()->Unit){
 val segs by store.segments.collectAsState(); var listening by remember{mutableStateOf(false)}
 val ctx=androidx.compose.ui.platform.LocalContext.current
 ScalingLazyColumn(Modifier.fillMaxSize()){ item{Text(stringResource(R.string.app_name))}; item{Text(if(listening) stringResource(R.string.listening) else stringResource(R.string.not_listening))}; item{ Button(onClick={ listening=!listening; if(listening) CaptureService.start(ctx) else CaptureService.stop(ctx) }){ Text(stringResource(if(listening) R.string.stop_listening else R.string.start_listening)) } }; item{ Button(onClick=onOpen){ Text("${segs.size} segments") } } }
}
