package com.vayunmathur.photos

import com.vayunmathur.library.util.NavKey
import com.vayunmathur.photos.domain.PhotoSource
import kotlinx.serialization.Serializable

// SCREENSHOT COVERAGE EXCEPTION: Map: MapLibre GL surface backed by live basemap tiles; Layoutlib has no GL surface or tile source to render
// SCREENSHOT COVERAGE EXCEPTION: SecureFolder: biometric/Keystore-gated vault grid whose thumbnails are decrypted with the vault password; no stateless Layoutlib slice
/** Contract for route. */
@Serializable
sealed interface Route: NavKey {
    /** Startup loading destination shown until the initial library emission lands. */
    @Serializable
    data object Loading : Route

    /** Singleton holding gallery state and operations. */
    @Serializable
    data object Gallery: Route

    /** Viewer for [id]; [sourceKey] re-derives the swiping list, [pendingUri] is an unindexed ACTION_VIEW uri. */
    @Serializable
    data class PhotoPage(val id: Long, val sourceKey: PhotoSource?, val pendingUri: String? = null): Route

    /** Singleton holding map state and operations. */
    @Serializable
    data object Map: Route

    /** Singleton holding people state and operations. */
    @Serializable
    data object People: Route

    /** Singleton holding albums state and operations. */
    @Serializable
    data object Albums: Route

    /** Immutable value describing album detail; carries albumName. */
    @Serializable
    data class AlbumDetail(val albumName: String): Route

    /** The Favorites album: every MediaStore favorite, opened from its Albums tile. */
    @Serializable
    data object Favorites: Route

    /** Singleton holding trash state and operations. */
    @Serializable
    data object Trash: Route

    /** Singleton holding secure folder state and operations. */
    @Serializable
    data object SecureFolder: Route

    /** Immutable value describing vault viewer; carries vaultId. */
    @Serializable
    data class VaultViewer(val vaultId: Long): Route

    /** Immutable value describing wallpaper; carries id, uri. */
    @Serializable
    data class Wallpaper(val id: Long, val uri: String? = null) : Route

    /** Rename dialog destination for the album named [albumName]. */
    @Serializable
    data class RenameAlbumDialog(val albumName: String) : Route

    /** Delete confirmation dialog destination for the album named [albumName]. */
    @Serializable
    data class DeleteAlbumDialog(val albumName: String) : Route

    /** Album picker dialog destination for the current selection. */
    @Serializable
    data object AlbumPickerDialog : Route

    /** Delete confirmation dialog destination for the person cluster [personId]. */
    @Serializable
    data class DeletePersonDialog(val personId: Long, val personName: String?) : Route

    /** Secure-folder relock settings dialog destination. */
    @Serializable
    data object SecureFolderRelockDialog : Route
}
