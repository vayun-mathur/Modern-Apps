plugins {
    id("common-conventions-library")
}

val materialIconsExtendedSource by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    attributes {
        attribute(
            org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE,
            objects.named(org.gradle.api.attributes.Usage.JAVA_RUNTIME),
        )
        attribute(
            com.android.build.api.attributes.BuildTypeAttr.ATTRIBUTE,
            objects.named("release"),
        )
    }
}

dependencies {
    materialIconsExtendedSource(platform(libs.androidx.compose.bom))
    materialIconsExtendedSource(libs.androidx.compose.material.icons.extended)
}

val extractUsedMaterialIcons = tasks.register<ExtractUsedMaterialIconsTask>("extractUsedMaterialIcons") {
    sourceArchives.from(materialIconsExtendedSource)
    manifest.set(layout.projectDirectory.file("icons.tsv"))
    kotlinSources.from(fileTree(layout.projectDirectory.dir("src/main/java")) { include("**/*.kt") })
    outputJar.set(layout.buildDirectory.file("generated/trimmed-icons/material-icons-used.jar"))
}

// Icons codegen: the IconXxx() wrappers are generated at build time from the
// checked-in manifest icons.tsv (see GenerateIconsTask in build-logic), so no
// hand-written wrapper source exists. The generated dir lands under build/,
// which keeps it out of the structure line ratchet, ktlint (its filter already
// excludes **/generated/**) and lint's src/** scans. Hand-written icon code is
// only Icons.kt (AppIcon + the IconNavigation back buttons) and
// IconsCustom.kt (the local ImageVectors the manifest references as vector:).
extensions.configure<com.android.build.api.variant.LibraryAndroidComponentsExtension> {
    onVariants { variant ->
        val generateIcons = tasks.register(
            "generate${variant.name.replaceFirstChar { it.uppercase() }}Icons",
            GenerateIconsTask::class.java,
        ) {
            manifest.set(layout.projectDirectory.file("icons.tsv"))
        }
        variant.sources.kotlin?.addGeneratedSourceDirectory(
            generateIcons,
            GenerateIconsTask::outputDir,
        )
    }
}

dependencies {
    implementation(project(":library"))
    // Shake-to-report for every app on this shell: MaActivity wraps content
    // in RageShakeHost. Implementation only — app modules never see the
    // :library:rageshake types.
    implementation(project(":library:rageshake"))

    // Expose Material 3 to consumers via `api` so the same-named wrappers/aliases in this
    // module compile in app code. Apps depend only on `:library:ui` and must not import
    // `androidx.compose.material*` directly (enforced by convention + repo grep check).
    api(libs.androidx.compose.material3)
    // MaFragmentActivity extends FragmentActivity, so the fragment classes must resolve
    // on every app's compile classpath. R8 strips them from APKs whose app never touches
    // a fragment (only passwords/photos keep them, and they already ship fragment anyway).
    api(libs.androidx.fragment.ktx)
    // MaActivity/MaFragmentActivity install the Android 12+ splash (see library
    // Theme.General for its icon/background). Apps never name this type, but the
    // splash view is created against the activity, so it ships as implementation.
    implementation(libs.androidx.core.splashscreen)
    // NavigationSuiteScaffold / currentWindowAdaptiveInfo used (via the facade) by openassistant.
    api(libs.androidx.compose.material3.adaptive.navigation.suite)
    // V2 adaptive info (currentWindowAdaptiveInfoV2) used by the facade in MaterialFunctions.kt.
    // implementation (not api): app modules must use the facade, not name adaptive types directly.
    implementation(libs.androidx.compose.adaptive.navigation3)
    // Core icons (~35 icons, tiny JAR); extended icons are trimmed below to only
    // the ~350 classes referenced by icons.tsv + library/ui/src/main so R8 across
    // all 76 apps never parses the full 84 MB / 11,105-class extended JAR.
    implementation(libs.androidx.compose.material.icons.core)
    implementation(files(extractUsedMaterialIcons.flatMap { it.outputJar }))
    testImplementation(libs.androidx.compose.material.icons.extended)
    // Health Connect client for the consolidated permission gate's async grant probe.
    implementation(libs.androidx.connect.client)
    // XmlPull impl for JVM unit tests (LatexExporter's MathML parser; same as :office).
    testImplementation(libs.kxml2)

}
