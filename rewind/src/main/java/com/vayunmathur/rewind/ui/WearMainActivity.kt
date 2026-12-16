package com.vayunmathur.rewind.ui
import androidx.compose.runtime.Composable
import com.vayunmathur.library.wearlink.WearShellActivity
import com.vayunmathur.rewind.data.WearRewindStore
import com.vayunmathur.rewind.sync.WearRewindBridge
class WearMainActivity:WearShellActivity<WearRoute,WearRewindStore>(WearRoute.Home){
 override fun createStore()=WearRewindStore.get(this).also{WearRewindBridge.get(this)}
 @Composable override fun Screen(route:WearRoute,navigate:(WearRoute)->Unit){ when(route){ WearRoute.Home->WearHomeScreen(store){navigate(WearRoute.Transcript)}; WearRoute.Transcript->WearTranscriptScreen(store) } }
}
