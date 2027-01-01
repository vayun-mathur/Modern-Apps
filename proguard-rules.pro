-dontwarn java.beans.**
# Enable R8 name obfuscation & package flattening for third-party dependencies
# (androidx.**, kotlin.**, kotlinx.**, etc., which ship their own consumer R8
# rules), while preserving own-code names (com.vayunmathur.**, org.schabi.**,
# org.signal.**) and Throwable class names. `allowshrinking,allowoptimization`
# keeps full R8 inlining, dead-code elimination, and class merging active on
# own code while leaving surviving class/member names unrenamed for readable
# stack traces, Navigation route names, and reflection (explicit JNI/Room/
# Glance entry points below remain pinned without `allowoptimization`).
-repackageclasses 'o'
-keep,allowshrinking,allowoptimization class !com.vayunmathur.**$$*, !com.vayunmathur.**$0*, !com.vayunmathur.**$1*, !com.vayunmathur.**$2*, !com.vayunmathur.**$3*, !com.vayunmathur.**$4*, !com.vayunmathur.**$5*, !com.vayunmathur.**$6*, !com.vayunmathur.**$7*, !com.vayunmathur.**$8*, !com.vayunmathur.**$9*, com.vayunmathur.** { *; }
-keep,allowshrinking,allowoptimization class !org.schabi.**$$*, !org.schabi.**$0*, !org.schabi.**$1*, !org.schabi.**$2*, !org.schabi.**$3*, !org.schabi.**$4*, !org.schabi.**$5*, !org.schabi.**$6*, !org.schabi.**$7*, !org.schabi.**$8*, !org.schabi.**$9*, org.schabi.** { *; }
-keep,allowshrinking,allowoptimization class org.signal.** { *; }
-keep,allowshrinking,allowoptimization class * extends java.lang.Throwable
-keepclassmembers class * extends java.lang.Throwable {
    *** statusCode;
    *** code;
    *** status;
}

# Annotation metadata is read reflectively by Room, kotlinx.serialization and
# protobuf-lite, so these stay repo-wide. MethodParameters is deliberately NOT
# here: it stores a name string for every parameter of every method in the app,
# and no app reflects on parameter names.
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,AnnotationDefault,Signature

# Protobuf Lite - the generated runtime schema accesses message fields (e.g.
# platform_) reflectively, so R8 must not strip them on live message types.
# Using -keepclassmembers (matching androidx.datastore and health.connect's own
# rules) lets R8 tree-shake unused proto classes and unused builder/accessor
# methods instead of retaining every GeneratedMessageLite subclass wholesale.
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite {
    <fields>;
}

-keepclasseswithmembernames class * {
    native <methods>;
}

# --- Classes that Rust resolves by literal name over JNI ---
# The rule above only covers a class that DECLARES a native method. These are
# looked up from Rust with FindClass/GetMethodID against a hardcoded string while
# declaring no native members of their own, so renaming them breaks the lookup.
# Worse, most degrade silently instead of throwing: jni_http::init just returns
# false, and callers treat that as "no network" — maps renders blank tiles and
# youpipe returns error envelopes, both logging a missing-dependency message that
# points nowhere near the real cause.

# library/jni-http/src/main/rust/src/lib.rs:78,121 — every .so reaches the network
# through this one bridge, so this covers maps, youpipe, weather, ...
# Both methods must be kept: `request` serves single range reads (archive header
# open, sub-two-range batches) and `requestBatch` serves every tile wave of two
# or more ranges. `requestBatch` is only referenced from Rust over JNI, so R8
# sees no Java-side caller and strips it in release builds — which fails every
# tile with "Method not found: requestBatch" and renders a blank map (issue 792).
-keep class com.vayunmathur.library.network.NativeHttpBridge {
    public static byte[] request(int, java.lang.String, byte[], byte[]);
    public static byte[] requestBatch(java.lang.String, java.lang.String[]);
}

# maps/src/main/rust/src/lib.rs:138 — call_method(thiz, "fetchTrafficData", ...).
# OfflineRouter itself has native methods so its name survives, but this is a
# plain private method and its name does not.
-keepclassmembers class com.vayunmathur.maps.util.OfflineRouter {
    private void fetchTrafficData(double, double, double, double, int, boolean);
}

# maps/src/main/rust/src/jni/** — FindClass + new_object on these nested
# result types. None declare a native method.
-keep class com.vayunmathur.maps.util.OfflineRouter$RawStep { <init>(...); }
-keep class com.vayunmathur.maps.util.OfflineRouter$RawDeparture { <init>(...); }
-keep class com.vayunmathur.maps.util.OfflineRouter$RawTripStop { <init>(...); }
-keep class com.vayunmathur.maps.util.OfflineRouter$RawTripItinerary { <init>(...); }
-keep class com.vayunmathur.maps.util.OfflineRouter$RawRailLine { <init>(...); }
-keep class com.vayunmathur.maps.util.OfflineRouter$RawVehicle { <init>(...); }

# euicc/src/main/rust/src/jni.rs:29 — call_static_method("transmitApdu", "([B)[B").
-keep class com.vayunmathur.euicc.EuiccNative {
    public static byte[] transmitApdu(byte[]);
}

# App-specific keeps live beside the app (auto-included by
# common-conventions-app when <app>/proguard-rules.pro exists), e.g. gRPC/OkHttp
# keeps in appstore/proguard-rules.pro. They were previously in this shared file,
# where every app carried rules for libraries it does not ship.

# --- Room migrations — keep reflective Companion access (see SqlCipher.kt:81, FFDatabase.kt:249) ---
# androidx.room3:room3-runtime already keeps `<init>()` on RoomDatabase subclasses.
# SqlCipher.kt reads `dbClass.getDeclaredField("Companion")` and casts it to
# DatabaseMigrations, so only the Companion field/class on live RoomDatabase
# subclasses and their DatabaseMigrations getters need to be retained (non-Room
# apps retain zero Room classes).
-keepclassmembers class * extends androidx.room3.RoomDatabase {
    *** Companion;
}
-if class * extends androidx.room3.RoomDatabase
-keep class <1>$Companion implements com.vayunmathur.library.util.DatabaseMigrations {
    public java.util.List getMigrations();
    public java.util.Set getDestructiveMigrationFrom();
}
-keepclassmembers class * implements com.vayunmathur.library.util.DatabaseMigrations {
    public java.util.List getMigrations();
    public java.util.Set getDestructiveMigrationFrom();
}

# --- PreviewStringCapture (host-side :metadata screenshot tests only) ---
# modernapps.stringCaptureDir is only ever set during host-side :metadata runs,
# never in release APKs. Returning null lets R8 strip PreviewStringCaptureHost,
# dumpSemantics, and popup capture hooks from every release DEX.
-assumenosideeffects class com.vayunmathur.library.ui.PreviewStringCaptureKt {
    public static java.lang.String previewCaptureDir*() return null;
}

# --- Glance widgets — keep classes instantiated reflectively ---
# Glance instantiates ActionCallbacks via
# Class.forName(name).getDeclaredConstructor().newInstance(), and GenericWidgetWorker
# (library/widgets Widgets.kt) does the same for GlanceAppWidget subclasses. The
# reified generics at the call sites (actionRunCallback<FooAction>()) keep the class
# names, but R8 sees no direct constructor call and strips the no-arg <init> — every
# tap then dies with "NoSuchMethodException: FooAction.<init> []" and Glance logs
# "BroadcastReceiver execution failed". Calculator's keypad widget hit exactly this:
# taps vibrated (launcher touch feedback) but onAction never ran, so nothing typed.
-keep class * implements androidx.glance.appwidget.action.ActionCallback {
    public <init>();
}
-keep class * extends androidx.glance.appwidget.GlanceAppWidget {
    public <init>();
}
