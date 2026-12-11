package com.vayunmathur.files

import com.vayunmathur.files.platform.FileCategory
import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/**
 * Where the browser is, as navigation rather than as view-model state.
 *
 * Depth is the point. A folder three levels down is three entries, not one entry holding a long
 * path, because that is what makes Back go up exactly one level and lets the predictive-back
 * preview show the folder the gesture will actually land on. The previous single [Home]/`Browser`
 * pair could not express depth at all, so directory traversal lived in `FilesViewModel.handleBack`
 * and the system gesture had nothing to animate.
 */
@Serializable
sealed interface Route : NavKey {
    /** Startup loading screen shown until initial storage, bookmarks, and recent-file data loads. */
    @Serializable
    data object Loading : Route

    /** The home screen: storage meter, shortcuts, recents, and bookmarks. */
    @Serializable
    data object Home : Route

    /** A folder on the real filesystem. One entry per level. */
    @Serializable
    data class Directory(
        val path: String,
    ) : Route

    /**
     * A flat, cross-directory listing - every image on the device, say - so it has no parent folder
     * to go up to and always sits directly on top of [Home].
     */
    @Serializable
    data class Category(
        val category: FileCategory,
    ) : Route

    /**
     * The system trash. Like [Category], a flat listing with no parent folder, so it always
     * sits directly on top of [Home].
     */
    @Serializable
    data object Trash : Route

    /**
     * Inside an archive. [internalPath] is empty at the archive root and gains one entry per folder
     * within it, so Back walks out of the archive the same way it walks up a directory.
     */
    @Serializable
    data class Zip(
        val zipPath: String,
        val internalPath: String = "",
    ) : Route

    /** Archive-name dialog over a directory/category/zip listing: the prefilled name for the current selection. */
    @Serializable
    data class ArchiveDialog(
        val initialName: String,
    ) : Route

    /** Rename dialog for the selected item identified by [itemKey]; [itemName] seeds the field. */
    @Serializable
    data class RenameDialog(
        val itemKey: String,
        val itemName: String,
    ) : Route

    /** New-folder name dialog over the current listing. */
    @Serializable
    data object NewFolderDialog : Route

    /** New-file name dialog over the current listing. */
    @Serializable
    data object NewFileDialog : Route

    /** Properties dialog for the selected item identified by [itemKey]. */
    @Serializable
    data class PropertiesDialog(
        val itemKey: String,
        val itemName: String,
    ) : Route

    /** Empty-trash confirmation dialog over [Trash]. */
    @Serializable
    data object EmptyTrashDialog : Route

    /**
     * Permanent-delete confirmation for [count] items the system trash cannot take. Pushed by the
     * navigation layer when the view model reports a pending permanent delete; confirming or
     * dismissing settles that pending state in the view model.
     */
    @Serializable
    data class PermanentDeleteDialog(
        val count: Int,
    ) : Route

    /**
     * "Optimize space" confirmation for [count] uniformly-typed media files of
     * [kind] (`IMAGES` or `VIDEOS`) totaling [totalBytes]. Confirming replaces
     * the originals with AVIF/AV1 versions; dismissing changes nothing.
     */
    @Serializable
    data class OptimizeSpaceDialog(
        val count: Int,
        val kind: String,
        val totalBytes: Long,
    ) : Route

    /**
     * Notification-permission rationale dialog. Pushed once by the navigation layer when files
     * access is granted and the prompt has not been shown yet; either choice marks it shown.
     */
    @Serializable
    data object EnableNotificationsDialog : Route

    /** True for modal dialog destinations stacked over a content page. */
    val isDialog: Boolean
        get() =
            when (this) {
                Loading,
                Home,
                is Directory,
                is Category,
                Trash,
                is Zip,
                -> false
                is ArchiveDialog,
                is RenameDialog,
                NewFolderDialog,
                NewFileDialog,
                is PropertiesDialog,
                EmptyTrashDialog,
                is PermanentDeleteDialog,
                is OptimizeSpaceDialog,
                EnableNotificationsDialog,
                -> true
            }
}
