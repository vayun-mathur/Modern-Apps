package com.vayunmathur.rewind.platform
import android.content.Context
import android.content.pm.PackageManager
object FormFactor{ fun isWatch(c:Context)=c.packageManager.hasSystemFeature(PackageManager.FEATURE_WATCH) }
