package com.vayunmathur.rewind
import android.content.Intent
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.rewind.platform.*
import com.vayunmathur.rewind.sync.WearRewindBridge
import com.vayunmathur.rewind.ui.WearMainActivity
class MainActivity:MaActivity(){
 private val vm:RewindViewModel by viewModels{RewindViewModelFactory(application)}
 override fun onCreateBeforeContent(){ if(FormFactor.isWatch(this)){ startActivity(Intent(this,WearMainActivity::class.java)); finish(); return }; WearRewindBridge.get(this) }
 @Composable override fun Content(){ SpatialAppHost{ Navigation(vm) } }
}
