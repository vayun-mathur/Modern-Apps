plugins {
    id("common-conventions-library")
}

dependencies {
    // Shared pooled OkHttp HTTP/2 engine for buffered/JSON NetworkClient paths + HttpURLConnection
    // fallback for streaming/custom-factory calls + own RFC6455 WebSocket.
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.brotli.dec) // manual br decoding – keep catalog entry
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
}
