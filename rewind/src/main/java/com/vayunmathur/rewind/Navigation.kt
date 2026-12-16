package com.vayunmathur.rewind
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.library.util.*
import com.vayunmathur.rewind.platform.RewindViewModel
import com.vayunmathur.rewind.ui.*
@Composable fun Navigation(vm:RewindViewModel){
 val loaded by vm.hasLoaded.collectAsStateWithLifecycle(); val segs by vm.segments.collectAsStateWithLifecycle(); val q by vm.query.collectAsStateWithLifecycle(); val listening by vm.captureEnabled.collectAsStateWithLifecycle()
 val filtered=remember(segs,q){ if(q.isBlank()) segs else segs.filter{it.text.contains(q,true)||it.speaker.contains(q,true)} }
 val stack=rememberLoadingNavBackStack<Route>(Route.Loading,loaded,{Route.Journal})
 MainNavigation(stack){ entry<Route.Loading>(metadata=LoadingPage()){ JournalScreen(emptyList(),"",{},listening,vm::setCapture){} }; entry<Route.Journal>(metadata=ListPage()){ JournalScreen(filtered,q,vm::setQuery,listening,vm::setCapture){stack.add(Route.Day(it))} }; entry<Route.Day>(metadata=DetailPage()){ DayScreen(it.epochDay,segs){stack.pop()} } }
}
