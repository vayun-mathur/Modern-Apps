# gRPC + okhttp + protobuf-lite (Accrescent source). grpc-okhttp is the first
# okhttp in the repo. grpc looks up its transport/name-resolver providers via reflection and
# META-INF/services; okhttp/okio and grpc reference optional compile-time deps (Conscrypt,
# error-prone, javax.annotation, animal-sniffer) that are absent at runtime on Android.
# Broad keeps: narrowing these needs grpc/okhttp consumer-rule coverage plus a
# release smoke test of the Accrescent source; do not narrow blind.
-keep class io.grpc.** { *; }
-dontwarn io.grpc.**
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }
-dontwarn okhttp3.**
-keep class okio.** { *; }
-dontwarn okio.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn org.conscrypt.**
# Accrescent's generated protobuf-lite messages (app.accrescent.appstore.v1, com.android.bundle)
# are covered by the GeneratedMessageLite keep in the shared root file; grpc
# service descriptors are under io.grpc.
