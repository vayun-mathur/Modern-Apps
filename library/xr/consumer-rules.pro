# Jetpack XR references android.extensions.xr.* / com.android.extensions.xr.*,
# which are provided by the XR system image at runtime and do not exist on
# phones, watches or TVs. Every code path that reaches them is gated on the
# spatial capabilities (all-false off XR), so the classes are never loaded
# off XR devices; R8 only needs to not demand them at shrink time.
-dontwarn android.extensions.xr.**
-dontwarn com.android.extensions.xr.**

# StubProcessLifecycleOwner (Jetpack XR runtime-openxr) constructs its
# LifecycleRegistry with its own singleton INSTANCE as the LifecycleOwner.
# LifecycleRegistry holds the owner only weakly, so INSTANCE is the one
# strong reference keeping that owner alive until the stub's delayed
# RESUMED dispatch runs. Nothing reads INSTANCE, so without this rule R8
# eliminates the field as write-only dead code; the owner is then garbage
# collected and the dispatch crashes with "LifecycleOwner of this
# LifecycleRegistry is already garbage collected" shortly after launch on
# XR (observed on the Android XR emulator). Keep the field so the owner
# survives for the life of the process.
-keep class androidx.xr.runtime.openxr.StubProcessLifecycleOwner {
    public static androidx.xr.runtime.openxr.StubProcessLifecycleOwner INSTANCE;
}

# The XR shared library's callback interfaces are present in the program
# via the same-FQN stubs in this module (see
# com/android/extensions/xr/function/Consumer.java). Keep their abstract
# methods: R8 otherwise strips them as never-invoked-in-program, which
# leaves the generated callback implementations with nothing to
# implement and surfaces as AbstractMethodError when the system jar
# delivers a callback on XR.
-keep class com.android.extensions.xr.function.Consumer {
    void accept(java.lang.Object);
}
-keep class com.android.extensions.xr.splitengine.MessageGroupCallback {
    void onMessageGroupComplete(int);
}
-keep class com.android.extensions.xr.splitengine.RequestCallback {
    void onResult(byte[]);
}

# Implementations of those callbacks (the lambdas Jetpack XR and impress
# register with XrExtensions / SystemRendererConnection, e.g. for
# spatial-state and split-engine delivery) are invoked from the system
# extensions jar. Keep every implementation's dispatch methods so R8
# never strips them as dead code.
-keep class * implements com.android.extensions.xr.function.Consumer {
    *;
}
-keep class * implements com.android.extensions.xr.splitengine.MessageGroupCallback {
    *;
}
-keep class * implements com.android.extensions.xr.splitengine.RequestCallback {
    *;
}

# Jetpack XR scenecore and the impress/split-engine classes are entry
# points reached from the XR system image through the interfaces above.
# Keep those packages so R8 does not shrink or re-share the callback
# implementations the system reaches by interface.
-keep class androidx.xr.scenecore.** {
    *;
}
-keep class com.google.imp.splitengine.** {
    *;
}
-keep class com.google.androidxr.splitengine.** {
    *;
}
