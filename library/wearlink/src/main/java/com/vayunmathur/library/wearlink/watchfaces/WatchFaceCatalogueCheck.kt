package com.vayunmathur.library.wearlink.watchfaces

/** One watch-face service as declared in the manifest, for picker-safety validation. Pure data. */
data class FaceManifestEntry(
    val serviceClass: String,
    val label: String,
    val permission: String,
    val hasWallpaperAction: Boolean,
    val hasWatchFaceCategory: Boolean,
    val wallpaperResource: String,
    val previewResource: String,
    val previewCircularResource: String,
)

/** Intrinsic size of one preview drawable, in dp / viewport units. */
data class PreviewSize(
    val widthDp: Int,
    val heightDp: Int,
    val viewportWidth: Float,
    val viewportHeight: Float,
)

/**
 * Picker-safety validation for the Watch app's face services.
 *
 * The system face picker enumerates every `WallpaperService` with the
 * watch-face category, reads each service's label and preview
 * meta-data, and inflates the preview drawable while building its
 * carousel. A face that is missing a label, points a preview meta-data
 * entry at a resource that does not exist, or ships a preview vector
 * with no intrinsic/viewport size can make that enumeration throw or
 * spin instead of rendering — the class of failure behind a picker
 * that hangs before it shows any face. This validator is the pure
 * check that none of our entries can do that: every service carries
 * the wallpaper permission/action/category, a non-blank label, a
 * resolvable wallpaper descriptor, and square previews (preview and
 * circular preview identical) with positive sizes.
 *
 * It deliberately does not check other providers: a disabled provider
 * (for example the stock Create Watch Face app) is not enumerated by
 * PackageManager at all, so its faces cannot stall enumeration here.
 */
object WatchFaceCatalogueCheck {
    const val EXPECTED_FACE_COUNT = 34
    const val WALLPAPER_PERMISSION = "android.permission.BIND_WALLPAPER"
    const val PREVIEW_RESOURCE_PREFIX = "@drawable/face_"
    const val PREVIEW_RESOURCE_SUFFIX = "_preview"

    /** All picker-safety problems in [entries]; empty means picker-safe. */
    fun validate(
        entries: List<FaceManifestEntry>,
        previewSizes: Map<String, PreviewSize>,
        wallpaperResources: Set<String>,
    ): List<String> {
        val problems = mutableListOf<String>()
        if (entries.size != EXPECTED_FACE_COUNT) {
            problems += "expected $EXPECTED_FACE_COUNT face services, found ${entries.size}"
        }
        if (entries.map { it.serviceClass }.distinct().size != entries.size) {
            problems += "duplicate face service classes"
        }
        if (entries.map { it.label }.distinct().size != entries.size) {
            problems += "duplicate face labels"
        }
        entries.forEach { entry ->
            val name = entry.serviceClass
            if (entry.permission != WALLPAPER_PERMISSION) problems += "$name: wrong service permission"
            if (!entry.hasWallpaperAction) problems += "$name: missing WallpaperService action"
            if (!entry.hasWatchFaceCategory) problems += "$name: missing watch-face category"
            if (entry.label.isBlank()) problems += "$name: blank label"
            if (entry.wallpaperResource !in wallpaperResources) {
                problems += "$name: wallpaper descriptor ${entry.wallpaperResource} does not resolve"
            }
            if (entry.previewResource != entry.previewCircularResource) {
                problems += "$name: preview and circular preview differ"
            }
            if (!entry.previewResource.startsWith(PREVIEW_RESOURCE_PREFIX) ||
                !entry.previewResource.endsWith(PREVIEW_RESOURCE_SUFFIX)
            ) {
                problems += "$name: preview ${entry.previewResource} is not an own face preview"
            }
            val size = previewSizes[entry.previewResource]
            if (size == null) {
                problems += "$name: preview ${entry.previewResource} does not resolve to a drawable"
            } else {
                if (size.widthDp <= 0 || size.heightDp <= 0) problems += "$name: preview has no intrinsic size"
                if (size.viewportWidth <= 0f || size.viewportHeight <= 0f) problems += "$name: preview has no viewport"
                if (size.widthDp != size.heightDp || size.viewportWidth != size.viewportHeight) {
                    problems += "$name: preview is not square"
                }
            }
        }
        return problems
    }
}
