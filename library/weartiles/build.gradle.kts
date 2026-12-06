plugins {
    id("common-conventions-library")
}

android {
    namespace = "com.vayunmathur.library.weartiles"
}

dependencies {
    api(libs.androidx.wear.tiles)
    api(libs.androidx.wear.protolayout)
    api(libs.androidx.concurrent.futures)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlin.test.junit)
}
