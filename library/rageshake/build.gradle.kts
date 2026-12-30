plugins {
    id("common-conventions-library")
}

dependencies {
    // LogBuffer (the log ring a report attaches) and CrashCapture (persisted
    // crash files) are logging infrastructure in :library:log. :library:e2ee-p2p
    // provides ML-KEM-768 + AES-256-GCM public-key encryption for reports.
    // Both dependencies declare zero Android permissions. This module is
    // consumed only by :library:ui (the shared activity shell) as an
    // implementation dependency, so app modules never see its types.
    implementation(project(":library:log"))
    implementation(project(":library:e2ee-p2p"))
}

// Quarantine unit-test classes that invoke Pqc (libe2ee_pqc via JNI) into
// forkEvery = 1 so plain JVM and Robolectric classloaders never collide.
rustNativeTests {
    nativeClasses.addAll(
        listOf(
            "com.vayunmathur.library.rageshake.RageShakeDialogTest",
            "com.vayunmathur.library.rageshake.RageShakeEncryptionTest",
        ),
    )
}
