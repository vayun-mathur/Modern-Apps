package com.vayunmathur.rewind.data
import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.*
/** Sole preferences owner: whether continuous capture is enabled. */
class RewindPrefs private constructor(private val ctx:Context){
 private val Context.ds by preferencesDataStore(name="rewind_prefs")
 val captureEnabled:Flow<Boolean> get()=ctx.ds.data.map{it[KEY]?:false}
 suspend fun setEnabled(v:Boolean){ctx.ds.edit{it[KEY]=v}}
 companion object{private val KEY=booleanPreferencesKey("capture_enabled"); @Volatile private var i:RewindPrefs?=null; fun get(c:Context)=i?:synchronized(this){i?:RewindPrefs(c.applicationContext).also{i=it}}}
}
