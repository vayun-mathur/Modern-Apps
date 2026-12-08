# Jetpack XR references android.extensions.xr.* / com.android.extensions.xr.*,
# which are provided by the XR system image at runtime and do not exist on
# phones, watches or TVs. Every code path that reaches them is gated on the
# spatial capabilities (all-false off XR), so the classes are never loaded
# off XR devices; R8 only needs to not demand them at shrink time.
-dontwarn android.extensions.xr.**
-dontwarn com.android.extensions.xr.**
