plugins {
    id("common-conventions-library")
}

dependencies {
    // LogBuffer (the log ring a report attaches) and CrashCapture (persisted
    // crash files) are logging infrastructure in :library:log. This module
    // is consumed only by :library:ui (the shared activity shell) as an
    // implementation dependency, so app modules never see its types.
    implementation(project(":library:log"))
}
