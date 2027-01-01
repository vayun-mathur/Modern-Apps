plugins {
    id("common-conventions-library")
    alias(libs.plugins.ksp)
}

dependencies {
    // SqlCipherDbCodec implements the DbBackupCodec interface from :library, so
    // this edge stays: both modules are permission-free (documented in #884).
    implementation(project(":library"))

    // Room 3 + OS sqlite-framework (AndroidSQLiteDriver). Exposed via `api`
    // because RoomRepository, DatabaseMigrations, and inline `buildDatabase`
    // expose RoomDatabase/Migration on this module's ABI.
    api(libs.androidx.room3.runtime)
    implementRoom(libs)
    // The test database's generated impl, for repository/buildDatabase tests.
    add("kspTest", libs.androidx.room3.compiler)
    // Same for the device tests, which open real Room/SQLite databases.
    add("kspAndroidTest", libs.androidx.room3.compiler)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    api(libs.androidx.sqlite.framework)
    implementation(libs.androidx.sqlite)
    testImplementation(libs.androidx.sqlite.bundled.jvm)
}
