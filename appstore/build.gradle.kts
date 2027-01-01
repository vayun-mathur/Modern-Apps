plugins {
    id("common-conventions-app")
    // androidx.tv, so the TV entry is built on a design system that knows what a D-pad is
    // (the cast:tv precedent: name it alongside, not instead — the launcherIcon/nativeAbis
    // accessors below are generated from directly-applied plugins).
    id("common-conventions-tv")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:appstore:metadata` task name either way.
    id("common-conventions-preview-metadata")
    alias(libs.plugins.ksp)
}

launcherIcon {
    symbol = "store"
}

networkSecurity {
    allowFirstParty("api.maproj.org", "static.maproj.org")
    // Opt-in Google Play Store source (Google Trust Services -> FIRST_PARTY; Aurora dispenser -> STANDARD).
    allowDomains("android.clients.google.com", "play.google.com", trust = TrustTier.FIRST_PARTY)
    allowSubdomains("gvt1.com", "googleusercontent.com", "ggpht.com", "googleapis.com", trust = TrustTier.FIRST_PARTY)
    allowDomains("auroraoss.com", trust = TrustTier.STANDARD)
}

// Google TV hardware runs a 32-bit userspace: an arm64-only APK is rejected at install.
nativeAbis {
    armv7 = true
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.appstore"
    }
    packaging {
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/INDEX.LIST",
                "META-INF/*.kotlin_module",
            )
        }
    }
}

// Quarantine shared-JVM polluters into testDevUnitTestNative (forkEvery = 1);
// the remaining classes batch 20-per-JVM in testDevUnitTest, which depends on
// the quarantine task so the usual invocation still runs everything.
rustNativeTests {
    // Shared-JVM polluters keep forkEvery = 1 in the companion task:
    // batching them at forkEvery = 20 hangs deterministically (a leaked
    // ViewModel's viewModelScope keeps collecting the process-wide
    // appstore-settings DataStore on the paused Robolectric main looper, so
    // a later class's main-thread runBlocking DataStore edit never resumes;
    // persisted DataStore state also leaks into classes expecting defaults).
    // Audit rule: any test instantiating AppStoreViewModel/TvStoreViewModel
    // or a DataStore-backed repository (SettingsRepository, PlayRepository)
    // belongs here. All other classes batch.
    isolatedClasses.addAll(
        listOf(
            "com.vayunmathur.appstore.data.CacheAndSettingsW5Test",
            "com.vayunmathur.appstore.data.CatalogParallelSyncTest",
            "com.vayunmathur.appstore.data.FDroidAppProviderSyncTest",
            "com.vayunmathur.appstore.data.IzzyGateTest",
            "com.vayunmathur.appstore.data.SettingsRepositoryTest",
            "com.vayunmathur.appstore.data.UpdateCheckWorkerDoWorkTest",
            "com.vayunmathur.appstore.data.installer.InstallCoordinatorAccrescentTest",
            "com.vayunmathur.appstore.data.installer.InstallCoordinatorAuthErrorTest",
            "com.vayunmathur.appstore.data.installer.InstallCoordinatorDownloadTest",
            "com.vayunmathur.appstore.data.installer.InstallCoordinatorHappyPathTest",
            "com.vayunmathur.appstore.data.installer.InstallCoordinatorPlayFakeTest",
            "com.vayunmathur.appstore.data.installer.InstallCoordinatorPlayTest",
            "com.vayunmathur.appstore.data.installer.InstallCoordinatorSplitInstallTest",
            "com.vayunmathur.appstore.data.installer.InstallCoordinatorTest",
            "com.vayunmathur.appstore.data.installer.InstallCoordinatorVariantResolutionTest",
            "com.vayunmathur.appstore.data.play.AnonymousAuthSingleFlightCooldownTest",
            "com.vayunmathur.appstore.data.play.PlayRepositoryAuthFailureTest",
            "com.vayunmathur.appstore.data.play.PlayRepositoryRestoreTest",
            "com.vayunmathur.appstore.data.play.PlayRestorePersistedTest",
            "com.vayunmathur.appstore.data.play.PlayRestoreValidJsonTest",
            "com.vayunmathur.appstore.data.play.PlayWithApiTest",
            "com.vayunmathur.appstore.tv.TvActionIntentsTest",
            "com.vayunmathur.appstore.tv.TvCheckBranchesTest",
            "com.vayunmathur.appstore.tv.TvDetailWrapperAndActionsTest",
            "com.vayunmathur.appstore.tv.TvHomeBranchesTest",
            "com.vayunmathur.appstore.tv.TvLibraryOpsPlayTest",
            "com.vayunmathur.appstore.tv.TvLibraryTest",
            "com.vayunmathur.appstore.tv.TvLoadHomePlayAccrescentTest",
            "com.vayunmathur.appstore.tv.TvMainActivityTest",
            "com.vayunmathur.appstore.tv.TvSearchLiveSourcesTest",
            "com.vayunmathur.appstore.tv.TvSearchOpsTest",
            "com.vayunmathur.appstore.tv.TvStartupNonBlockingTest",
            "com.vayunmathur.appstore.tv.TvStoreLoadHomeTest",
            "com.vayunmathur.appstore.tv.TvStoreSourcesScreenTest",
            "com.vayunmathur.appstore.tv.TvStoreViewModelTest",
            "com.vayunmathur.appstore.tv.TvUpdateAllEligibleTest",
            "com.vayunmathur.appstore.tv.TvUpdateCheckTest",
            "com.vayunmathur.appstore.tv.TvWrapperScreensTest",
            "com.vayunmathur.appstore.ui.PagesWrapperTest",
            "com.vayunmathur.appstore.ui.SourcesPageAllDisabledTest",
            "com.vayunmathur.appstore.ui.SourcesPageTest",
            "com.vayunmathur.appstore.util.AccrescentLoadTest",
            "com.vayunmathur.appstore.util.AccrescentVmOpsW5Test",
            "com.vayunmathur.appstore.util.ActionOpsTest",
            "com.vayunmathur.appstore.util.AppStoreViewModelTest",
            "com.vayunmathur.appstore.util.DetailAndBrowseOpsTest",
            "com.vayunmathur.appstore.util.FilteredDeepLinkTest",
            "com.vayunmathur.appstore.util.HomeOpsTest",
            "com.vayunmathur.appstore.util.LoadHomeTest",
            "com.vayunmathur.appstore.util.OnClearedTest",
            "com.vayunmathur.appstore.util.OpenAppActionTest",
            "com.vayunmathur.appstore.util.PhoneCheckAccrescentTest",
            "com.vayunmathur.appstore.util.PhoneInstallTest",
            "com.vayunmathur.appstore.util.PhoneLoadHomePlayTest",
            "com.vayunmathur.appstore.util.PhoneSearchLiveTest",
            "com.vayunmathur.appstore.util.PhoneSourceToggleTest",
            "com.vayunmathur.appstore.util.PhoneSyncSourcesTest",
            "com.vayunmathur.appstore.util.PhoneUpdateAllEligibleTest",
            "com.vayunmathur.appstore.util.UpdateAllTest",
            "com.vayunmathur.appstore.util.UpdateCheckPlayBranchTest",
            "com.vayunmathur.appstore.util.UpdateCheckTest",
        )
    )
}

dependencies {
    implementRoom(libs)
    implementation(project(":library:room"))
    implementation(project(":library:network"))
    implementation(project(":library:work"))
    implementation(libs.androidx.datastore.preferences)
    implementation(project(":library:image"))
    implementation(project(":library:tv"))
    // Both sides of the Wear OS sync live in this one APK (same
    // applicationId and signing, as the WearLink handshake requires):
    // sync/WearSyncManager publishes the phone catalog, sync/WearLinkBridge
    // receives it on a watch. FormFactor picks the side at runtime.
    implementation(project(":library:wearlink"))
    // Watch experience (ui/Wear*): Wear Compose + the repo log facade the
    // watch platform/sync code writes through.
    implementation(libs.androidx.wear.compose.material)
    implementation(libs.androidx.wear.compose.foundation)
    implementation(project(":library:log"))
    // Android XR: same APK runs flat on phone/watch/TV and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
    // APK source-stamp verification. The stamp is a second signing identity that
    // survives Play App Signing re-signing, so it can be pinned per package where the
    // APK signing key (held by Google) cannot be.
    implementation(libs.apksig)
    // Pure-Kotlin Play DFE client over :library:network + JSON serialization for Play auth persistence
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.androidx.sqlite.bundled.jvm)
    testImplementation(libs.androidx.work.testing)
}
