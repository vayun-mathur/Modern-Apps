plugins {
    id("common-conventions-library")
}

dependencies {
    // Pure-Kotlin HTTP/2 multiplexing + ALPN pooled engine for buffered/JSON NetworkClient paths
    // + HttpURLConnection fallback for cleartext/HTTP/1.1/streaming/custom-factory calls + own RFC6455 WebSocket.
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.brotli.dec) // manual br decoding – keep catalog entry
    implementation(libs.kotlinx.coroutines.android)
}
