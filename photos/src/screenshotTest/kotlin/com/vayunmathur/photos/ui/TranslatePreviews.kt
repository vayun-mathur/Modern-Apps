package com.vayunmathur.photos.ui

import android.app.WallpaperManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconCrop
import com.vayunmathur.library.ui.IconFlip
import com.vayunmathur.library.ui.IconLinkOff
import com.vayunmathur.library.ui.IconRestartAlt
import com.vayunmathur.library.ui.IconRotateLeft
import com.vayunmathur.library.ui.IconRotateRight
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.IconUndo
import com.vayunmathur.library.ui.IconVolumeOff
import com.vayunmathur.library.ui.IconVolumeUp
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.PermissionWall
import com.vayunmathur.library.ui.Slider
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.TextField
import com.vayunmathur.library.util.LocalNavResultRegistry
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.util.NavResultRegistry
import com.vayunmathur.photos.R
import com.vayunmathur.photos.Route
import com.vayunmathur.photos.data.AdjustmentLayer
import com.vayunmathur.photos.data.BlackAndWhiteAdjustment
import com.vayunmathur.photos.data.ColorBalanceAdjustment
import com.vayunmathur.photos.data.DrawingTool
import com.vayunmathur.photos.data.EditDocument
import com.vayunmathur.photos.data.HslAdjustments
import com.vayunmathur.photos.data.HslColorRange
import com.vayunmathur.photos.data.ImageAdjustments
import com.vayunmathur.photos.data.LayerBlendMode
import com.vayunmathur.photos.data.LevelsAdj
import com.vayunmathur.photos.data.LevelsAdjustment
import com.vayunmathur.photos.data.LiquifyTool
import com.vayunmathur.photos.data.MaskType
import com.vayunmathur.photos.data.PanoData
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.data.PhotoFilterAdj
import com.vayunmathur.photos.data.SelectionCombine
import com.vayunmathur.photos.data.SelectiveColorAdj
import com.vayunmathur.photos.data.SelectiveMask
import com.vayunmathur.photos.data.VideoEditState
import com.vayunmathur.photos.data.VideoFilterPreset
import com.vayunmathur.photos.data.VideoTool
import com.vayunmathur.photos.data.textFontFamilies
import com.vayunmathur.photos.domain.SimplePhotoEditState
import com.vayunmathur.photos.domain.SimplePhotoFilterPreset
import com.vayunmathur.photos.domain.SimplePhotoSlider
import com.vayunmathur.photos.domain.VideoCropAspect
import com.vayunmathur.photos.domain.VideoExportResolution
import com.vayunmathur.photos.platform.Album
import com.vayunmathur.photos.platform.AlbumsUiState
import com.vayunmathur.photos.platform.DefaultAlbum
import com.vayunmathur.photos.platform.DefaultAlbumKind
import com.vayunmathur.photos.platform.GalleryActions
import com.vayunmathur.photos.platform.GalleryUiState
import com.vayunmathur.photos.platform.PeopleUiState
import com.vayunmathur.photos.platform.SearchAiState
import com.vayunmathur.photos.platform.WallpaperLoadState
import com.vayunmathur.photos.ui.dialogs.SaveDialog

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val FIXED_PHOTO_DATE = 1_752_580_800_000L // 2025-07-15T12:00Z
private const val FIXED_DAY_MS = 86_400_000L

/**
 * Translation-only screenshot captures (`group = "translate"`) covering every
 * non-store UI state, editor panel, dialog, empty state, and snackbar so
 * `metadata_data/photos/photos/strings.json` gives translators an exact red-box
 * highlight for every translatable string in `:photos`.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
class TranslatePreviews {

    @PreviewTest
    @Preview(name = "90-gallery-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90GalleryEmpty() {
        translateGalleryPreview(GalleryUiState(photos = emptyList()))
    }

    @PreviewTest
    @Preview(name = "91-gallery-search-progress", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91GallerySearchProgress() {
        translateGalleryPreview(
            state = GalleryUiState(
                photos = sampleTranslatePhotos(),
                searchQuery = "",
                ocrCount = 120,
                ocrTargetCount = 500,
                clipCount = 240,
                clipTargetCount = 500,
            ),
            initialSearchActive = true,
        )
    }

    @PreviewTest
    @Preview(name = "92-gallery-search-unavailable", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92GallerySearchUnavailable() {
        val gifPhoto = sampleTranslatePhoto(1L, "wave.gif", FIXED_PHOTO_DATE).copy(mimeType = "image/gif")
        val results = listOf(gifPhoto) + sampleTranslatePhotos().drop(1).take(3)
        translateGalleryPreview(
            state = GalleryUiState(
                photos = results,
                searchQuery = "beach",
                searchResults = results,
                searchAiState = SearchAiState.UNAVAILABLE,
            ),
            initialSearchActive = true,
        )
    }

    @PreviewTest
    @Preview(name = "93-gallery-unfavorite", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93GalleryUnfavorite() {
        val favs = sampleTranslatePhotos().map { it.copy(isFavorite = true) }
        translateGalleryPreview(
            GalleryUiState(
                photos = favs,
                selectedIds = setOf(1L, 2L),
            )
        )
    }

    @PreviewTest
    @Preview(name = "94-albums-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94AlbumsEmpty() {
        DynamicTheme(darkTheme = true) {
            AlbumsScreen(
                backStack = NavBackStack(arrayOf<Route>(Route.Albums)),
                state = AlbumsUiState(
                    albums = emptyList(),
                    defaultAlbums = listOf(
                        DefaultAlbum(DefaultAlbumKind.FAVORITES, count = 0),
                        DefaultAlbum(DefaultAlbumKind.TRASH, count = 0),
                        DefaultAlbum(DefaultAlbumKind.SECURE_FOLDER, count = null),
                    ),
                ),
                thumbnail = { photo, modifier -> translatePlaceholderTile(photo, modifier) },
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-albums-unknown", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95AlbumsUnknown() {
        val photos = sampleTranslatePhotos()
        DynamicTheme(darkTheme = true) {
            AlbumsScreen(
                backStack = NavBackStack(arrayOf<Route>(Route.Albums)),
                state = AlbumsUiState(
                    albums = listOf(
                        Album(Album.UNKNOWN_NAME, photos[0], photos.take(4)),
                    ),
                    defaultAlbums = listOf(
                        DefaultAlbum(DefaultAlbumKind.FAVORITES, count = 2, cover = photos[1]),
                    ),
                ),
                thumbnail = { photo, modifier -> translatePlaceholderTile(photo, modifier) },
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-favorites-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96FavoritesEmpty() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalColumnCount provides remember { mutableFloatStateOf(3f) }) {
                FavoritesScreen(
                    backStack = NavBackStack(arrayOf<Route>(Route.Favorites)),
                    state = GalleryUiState(photos = emptyList()),
                    actions = GalleryActions.Noop,
                    thumbnail = { photo, modifier -> translatePlaceholderTile(photo, modifier) },
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-trash-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97TrashEmpty() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalColumnCount provides remember { mutableFloatStateOf(3f) }) {
                TrashScreen(
                    backStack = NavBackStack(arrayOf<Route>(Route.Trash)),
                    photos = emptyList(),
                    selectedIds = emptyList(),
                    thumbnail = { photo, modifier -> translatePlaceholderTile(photo, modifier) },
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "98-people-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98PeopleEmpty() {
        DynamicTheme(darkTheme = true) {
            PeopleScreen(
                backStack = NavBackStack(arrayOf<Route>(Route.People)),
                state = PeopleUiState(
                    people = emptyList(),
                    modelsAvailable = true,
                    indexing = false,
                    faceScannedCount = 0,
                    faceTargetCount = 0,
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "99-people-scanning", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99PeopleScanning() {
        DynamicTheme(darkTheme = true) {
            PeopleScreen(
                backStack = NavBackStack(arrayOf<Route>(Route.People)),
                state = PeopleUiState(
                    people = emptyList(),
                    modelsAvailable = true,
                    indexing = true,
                    faceScannedCount = 20,
                    faceTargetCount = 100,
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "100-people-model-missing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview100PeopleModelMissing() {
        DynamicTheme(darkTheme = true) {
            PeopleScreen(
                backStack = NavBackStack(arrayOf<Route>(Route.People)),
                state = PeopleUiState(
                    people = emptyList(),
                    modelsAvailable = false,
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "101-person-menu", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview101PersonMenu() {
        DynamicTheme(darkTheme = true) {
            personMenuCard(
                countText = pluralStringResource(R.plurals.people_photo_count, 9, 9),
                ungroupText = stringResource(R.string.people_ungroup),
            )
        }
    }

    @PreviewTest
    @Preview(name = "102-secure-folder-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview102SecureFolderEmpty() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.label_secure_folder),
                onNavigateBack = {},
            ) { padding ->
                EmptyState(
                    title = stringResource(R.string.secure_folder_is_empty),
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "103-vault-errors", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview103VaultErrors() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.label_secure_folder),
                onNavigateBack = {},
            ) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    ) {
                        EmptyState(
                            title = stringResource(R.string.vault_viewer_not_found),
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    ) {
                        EmptyState(
                            title = stringResource(R.string.vault_viewer_decrypt_failed),
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "104-permissions", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview104Permissions() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = "") { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    PermissionWall(
                        title = stringResource(R.string.grant_image_video_permissions),
                        actionLabel = stringResource(R.string.grant_image_video_permissions),
                        onRequest = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "105-photo-viewer-pano", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview105PhotoViewerPano() {
        val context = LocalContext.current
        val panoPhoto = sampleTranslatePhoto(1L, "IMG_20250715_121804.jpg", FIXED_PHOTO_DATE).copy(
            panoData = PanoData(8000, 4000, 8000, 4000, 0, 0, projectionType = "cylindrical"),
        )
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                PhotoViewerActions(
                    isPanorama = true,
                    isSphere = false,
                    isMotionPhoto = true,
                    isMetadataVisible = true,
                    motionPlaying = false,
                    motionExtracting = false,
                    onOpenImmersive = {},
                    onMotionClick = {},
                )
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
                    PhotoMetadataCard(
                        photo = panoPhoto,
                        context = context,
                        countryName = "Paris, France",
                        fileSize = 2_500_000L,
                        pageOffset = 0f,
                        peopleCount = 3,
                        isSphere = false,
                        isMotionPhoto = true,
                        onSetWallpaper = {},
                        onEditPhoto = {},
                        onDelete = {},
                        isFavorite = false,
                        onToggleFavorite = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "106-photo-viewer-360", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview106PhotoViewer360() {
        val context = LocalContext.current
        val spherePhoto = sampleTranslatePhoto(2L, "PANO_20250715.jpg", FIXED_PHOTO_DATE).copy(
            panoData = PanoData(8000, 4000, 8000, 4000, 0, 0, projectionType = "equirectangular"),
        )
        DynamicTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                FilledTonalButton(
                    onClick = {},
                    modifier = Modifier.align(Alignment.TopStart).padding(16.dp),
                ) {
                    Text(stringResource(R.string.close))
                }
                PhotoViewerActions(
                    isPanorama = true,
                    isSphere = true,
                    isMotionPhoto = true,
                    isMetadataVisible = true,
                    motionPlaying = true,
                    motionExtracting = false,
                    onOpenImmersive = {},
                    onMotionClick = {},
                )
                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.Black.copy(alpha = 0.75f))
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(stringResource(R.string.detecting), color = Color.LightGray)
                    }
                    PhotoMetadataCard(
                        photo = spherePhoto,
                        context = context,
                        countryName = null,
                        fileSize = 4_200_000L,
                        pageOffset = 0f,
                        peopleCount = 1,
                        isSphere = true,
                        isMotionPhoto = false,
                        onSetWallpaper = {},
                        onEditPhoto = {},
                        onDelete = {},
                        isFavorite = true,
                        onToggleFavorite = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "107-wallpaper-setting", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview107WallpaperSetting() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.set_as_wallpaper),
                onNavigateBack = {},
                containerColor = Color.Black,
            ) { padding ->
                Column(Modifier.fillMaxSize().padding(padding).background(Color.Black)) {
                    WallpaperPreview(
                        bitmap = null,
                        loadState = WallpaperLoadState.Failed,
                        targetAspect = 9f / 16f,
                        zoomScale = 1f,
                        zoomOffset = Offset.Zero,
                        currentScale = remember { mutableFloatStateOf(1f) },
                        currentOffset = remember { mutableStateOf(Offset.Zero) },
                        onZoomChange = { _, _ -> },
                        onCoverMin = {},
                        onSnapshot = {},
                        modifier = Modifier.weight(1f),
                    )
                    WallpaperControls(
                        which = WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK,
                        onWhichChange = {},
                        isScrollable = true,
                        onScrollableChange = {},
                        canSet = true,
                        isSetting = true,
                        onSetWallpaper = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "108-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview108Snackbars() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.label_gallery)) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val messages = listOf(
                        stringResource(R.string.manage_media_required),
                        stringResource(R.string.favorite_failed),
                        stringResource(R.string.motion_photo_failed),
                        stringResource(R.string.wallpaper_set_success),
                        stringResource(R.string.wallpaper_set_failed, "IO error"),
                        stringResource(R.string.live_wallpaper_unavailable),
                    )
                    messages.forEach { msg ->
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.inverseSurface,
                            shadowElevation = 4.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = msg,
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "109-video-editor", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview109VideoEditor() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(
                title = stringResource(R.string.title_edit_video),
                onNavigateBack = {},
                actions = { IconButton(onClick = {}) { IconSave() } },
                containerColor = Color.Black,
            ) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).background(Color(0xFF121212)),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = {}) { IconRotateLeft(tint = Color.White) }
                            IconButton(onClick = {}) { IconRotateRight(tint = Color.White) }
                            IconButton(onClick = {}) { IconFlip(tint = Color.White) }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = {}) { Text(stringResource(R.string.reset)) }
                        }
                        Text(
                            stringResource(R.string.video_crop_hint),
                            color = Color.LightGray,
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = {}) {
                                IconVolumeUp()
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.video_audio_on))
                            }
                            FilledTonalButton(onClick = {}) {
                                IconVolumeOff()
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.video_muted))
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val presets = listOf(
                                VideoFilterPreset.None to R.string.video_filter_none,
                                VideoFilterPreset.Mono to R.string.video_filter_mono,
                                VideoFilterPreset.Warm to R.string.video_filter_warm,
                                VideoFilterPreset.Cool to R.string.video_filter_cool,
                                VideoFilterPreset.Vivid to R.string.video_filter_vivid,
                            )
                            presets.forEachIndexed { idx, (_, res) ->
                                if (idx == 0) {
                                    Button(onClick = {}) { Text(stringResource(res)) }
                                } else {
                                    OutlinedButton(onClick = {}) { Text(stringResource(res)) }
                                }
                            }
                        }
                        listOf(R.string.adj_brightness, R.string.adj_contrast, R.string.adj_saturation).forEach { res ->
                            Column(Modifier.fillMaxWidth()) {
                                Text(stringResource(res), color = Color.White, style = MaterialTheme.typography.labelMedium)
                                Slider(value = 0f, onValueChange = {}, valueRange = -1f..1f, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                    ToolTabs(selected = VideoTool.Trim, onSelect = {})
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "110-video-save-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview110VideoSaveDialog() {
        DynamicTheme(darkTheme = true) {
            SaveDialog(onDismiss = {}, onSaveCopy = {}, onOverwrite = {})
        }
    }

    @PreviewTest
    @Preview(name = "111-video-export-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview111VideoExportDialog() {
        DynamicTheme(darkTheme = true) {
            ExportProgressDialog(progress = 0.65f, onCancel = {})
        }
    }

    @PreviewTest
    @Preview(name = "112-edit-photo-categories", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview112EditPhotoCategories() {
        DynamicTheme(darkTheme = true) {
            val redoDesc = stringResource(R.string.action_redo)
            AppScaffold(
                title = { Text(stringResource(R.string.title_edit_photo), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                onNavigateBack = {},
                actions = {
                    IconButton(onClick = {}) { IconUndo() }
                    IconButton(
                        onClick = {},
                        modifier = Modifier.semantics { contentDescription = redoDesc },
                    ) { Text("↻", fontSize = 20.sp) }
                    IconButton(onClick = {}) { IconSave() }
                },
            ) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.action_save), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(R.string.action_save_as_copy), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(R.string.export_as_png), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(R.string.export_as_webp), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    CategoryBar(sidePanel = true, onSelect = {})
                    DrawingToolbar(
                        activeTool = DrawingTool.Pen,
                        onSelectPointer = {},
                        onSelectPen = {},
                        onSelectHighlighter = {},
                        onSelectEraser = {},
                        onSelectText = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "113-edit-photo-tools", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview113EditPhotoTools() {
        DynamicTheme(darkTheme = true) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    categoryTools.values.flatten().forEachIndexed { idx, entry ->
                        SelectableChip(
                            label = stringResource(entry.labelRes),
                            selected = idx == 0,
                            onClick = {},
                            horizontalPadding = 8.dp,
                        )
                    }
                }
                HorizontalDivider()
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    AdjustmentType.entries.forEachIndexed { idx, adj ->
                        SelectableChip(
                            label = stringResource(adj.label),
                            selected = idx == 0,
                            onClick = {},
                            horizontalPadding = 8.dp,
                        )
                    }
                }
                AdjustmentPanel(
                    adjustments = ImageAdjustments(brightness = 20f),
                    selectedAdjustment = AdjustmentType.Brightness,
                    onSelectAdjustment = {},
                    onUpdateAdjustment = {},
                    onReset = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "114-edit-photo-color-panels", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview114EditPhotoColorPanels() {
        DynamicTheme(darkTheme = true) {
            Column(
                modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LevelsPanel(LevelsAdjustment(), {})
                ColorBalancePanel(ColorBalanceAdjustment(), {})
                BlackWhitePanel(BlackAndWhiteAdjustment(), {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "115-edit-photo-tone-panels", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview115EditPhotoTonePanels() {
        DynamicTheme(darkTheme = true) {
            Column(
                modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    HslColorRange.entries.forEachIndexed { idx, range ->
                        FilterChip(
                            selected = idx == 0,
                            onClick = {},
                            label = { Text(stringResource(range.labelRes), fontSize = 12.sp) },
                        )
                    }
                }
                PanelColumn {
                    LabeledSlider(stringResource(R.string.cyan), 10f, -100f..100f) {}
                    LabeledSlider(stringResource(R.string.magenta), -5f, -100f..100f) {}
                    LabeledSlider(stringResource(R.string.yellow), 15f, -100f..100f) {}
                }
                VibrancePanel(0.35f, {})
                PanelColumn {
                    LabeledSlider(stringResource(R.string.density), 25f, 0f..100f) {}
                }
                PosterizePanel(6, {})
                ThresholdPanel(128, {})
                InvertPanel()
            }
        }
    }

    @PreviewTest
    @Preview(name = "116-edit-photo-filters-retouch", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview116EditPhotoFiltersRetouch() {
        DynamicTheme(darkTheme = true) {
            Column(
                modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PanelColumn {
                    LabeledSlider(stringResource(R.string.amount), 50f, 0f..100f) {}
                    LabeledSlider(stringResource(R.string.radius), 2f, 0.5f..10f) {}
                    LabeledSlider(stringResource(R.string.length), 30f, 1f..100f) {}
                    LabeledSlider(stringResource(R.string.angle), 45f, 0f..360f) {}
                    ApplyButton {}
                }
                LiquifyPanel(
                    tool = LiquifyTool.Push,
                    onTool = {},
                    strength = 0.5f,
                    onStrength = {},
                    radius = 0.2f,
                    onRadius = {},
                )
                HealingPanel(
                    brushSize = 0.08f,
                    isSettingSource = true,
                    onBrushSizeChanged = {},
                    onSetSourceToggled = {},
                )
                MaskPaintPanel(
                    reveal = true,
                    onReveal = {},
                    brushSize = 0.1f,
                    onBrushSize = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "117-edit-photo-selective-crop", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview117EditPhotoSelectiveCrop() {
        DynamicTheme(darkTheme = true) {
            Column(
                modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SelectiveEditPanel(
                    mask = SelectiveMask(type = MaskType.Brush),
                    showMask = true,
                    onMaskChanged = {},
                    onShowMaskChanged = {},
                    onAddMask = {},
                )
                CropRotatePanel(
                    onRotate90 = {},
                    selectedAspect = null,
                    onAspect = {},
                    onReset = {},
                    onApply = {},
                    onCancel = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "118-edit-photo-transform-paint", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview118EditPhotoTransformPaint() {
        DynamicTheme(darkTheme = true) {
            Column(
                modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FreeTransformPanel(
                    onApply = {},
                    onReset = {},
                    onFlipH = {},
                    onFlipV = {},
                    onDone = {},
                )
                PaintPanel(
                    mode = EditorMode.Eyedropper,
                    color = Color.Red,
                    onColor = {},
                    recentColors = listOf(Color.Blue, Color.Green),
                    fillTolerance = 0.25f,
                    onFillTolerance = {},
                    strokeWidth = 0.02f,
                    onStrokeWidth = {},
                )
                PaintPanel(
                    mode = EditorMode.Fill,
                    color = Color.Red,
                    onColor = {},
                    recentColors = emptyList(),
                    fillTolerance = 0.25f,
                    onFillTolerance = {},
                    strokeWidth = 0.02f,
                    onStrokeWidth = {},
                )
                PaintPanel(
                    mode = EditorMode.ShapeLine,
                    color = Color.Red,
                    onColor = {},
                    recentColors = emptyList(),
                    fillTolerance = 0.25f,
                    onFillTolerance = {},
                    strokeWidth = 0.02f,
                    onStrokeWidth = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "119-edit-photo-selection", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview119EditPhotoSelection() {
        DynamicTheme(darkTheme = true) {
            Column(
                modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SelectionTool.entries.forEachIndexed { idx, tool ->
                        SelectableChip(stringResource(tool.labelRes), idx == 0, {})
                    }
                }
                SelectionPanel(
                    tool = SelectionTool.Polygon,
                    onTool = {},
                    combine = SelectionCombine.New,
                    onCombine = {},
                    feather = 4f,
                    onFeather = {},
                    onFeatherCommit = {},
                    wandTolerance = 0.2f,
                    onWandTolerance = {},
                    polygonPointCount = 4,
                    onClosePolygon = {},
                    hasSelection = true,
                    onInvert = {},
                    onClear = {},
                    onDelete = {},
                    onContentAwareFill = {},
                    onSelectSubject = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "120-edit-photo-layers", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview120EditPhotoLayers() {
        val doc = EditDocument(
            layers = listOf(
                AdjustmentLayer(
                    adjustment = LevelsAdj(),
                    id = "layer-1",
                    name = "Levels 1",
                    visible = true,
                    opacity = 0.85f,
                    blendMode = LayerBlendMode.Normal,
                ),
            ),
            activeLayerIndex = 0,
        )
        DynamicTheme(darkTheme = true) {
            Column(
                modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LayersPanel(
                    document = doc,
                    hasSelection = true,
                    onSelectLayer = {},
                    onToggleVisibility = { _, _ -> },
                    onOpacityChange = { _, _ -> },
                    onBlendModeChange = { _, _ -> },
                    onAddAdjustment = {},
                    onAddPixelLayer = {},
                    onDuplicate = {},
                    onMergeDown = {},
                    onDelete = {},
                    onFlatten = {},
                    onAddMaskFromSelection = {},
                    onDeleteMask = {},
                    onInvertMask = {},
                    onToggleClip = { _, _ -> },
                    onSetStyle = { _, _ -> },
                    onGroupActive = {},
                    onUngroup = {},
                    onUpdateGroup = {},
                    onMoveLayer = { _, _ -> },
                    onEditText = {},
                    onResumeDrawing = {},
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LayerBlendMode.entries.forEach { mode ->
                        ActionChip(stringResource(mode.labelRes), onClick = {})
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "121-drawing-settings-text", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview121DrawingSettingsText() {
        DynamicTheme(darkTheme = true) {
            CompositionLocalProvider(LocalNavResultRegistry provides remember { NavResultRegistry() }) {
                Column(
                    modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    DrawingSettingsPage(
                        backStack = NavBackStack(arrayOf<EditRoute>(EditRoute.EditPhoto(1L))),
                        initialTool = DrawingTool.Highlighter,
                        initialColor = 0xFFFF0000.toInt(),
                        initialThickness = 24f,
                        initialOpacity = 0.65f,
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextField(
                                value = "Summer",
                                onValueChange = {},
                                label = { Text(stringResource(R.string.edit_text)) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                stringResource(R.string.font),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                textFontFamilies.take(3).forEachIndexed { idx, fam ->
                                    SelectableChip(fam, idx == 0, {})
                                }
                                IconButton(onClick = {}) { IconCheck() }
                            }
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "122-editor-hints-categories", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview122EditorHintsCategories() {
        DynamicTheme(darkTheme = true) {
            val hints = ToolCategory.entries.map { it.descriptionRes } + listOf(
                R.string.draw_freehand_highlight_erase_or_tap_to,
                R.string.locks_the_crop_to_a_fixed_width_height_s,
                R.string.drag_the_round_handle_above_the_crop_box,
                R.string.drag_the_four_corner_handles_to_scale_ro,
                R.string.new_replaces_the_selection_add_subtract,
                R.string.how_close_in_color_a_pixel_must_be_to_th,
                R.string.blurs_the_selection_s_edge_so_edits_fade,
                R.string.fills_the_selected_area_from_surrounding,
            )
            tooltipListPreview(hints)
        }
    }

    @PreviewTest
    @Preview(name = "123-editor-hints-tools-a", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview123EditorHintsToolsA() {
        DynamicTheme(darkTheme = true) {
            val modes = EditorMode.entries.take(18).map { it.descriptionRes() }
            tooltipListPreview(modes)
        }
    }

    @PreviewTest
    @Preview(name = "124-editor-hints-tools-b", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview124EditorHintsToolsB() {
        DynamicTheme(darkTheme = true) {
            val modes = EditorMode.entries.drop(18).map { it.descriptionRes() }
            tooltipListPreview(modes)
        }
    }

    @PreviewTest
    @Preview(name = "125-simple-photo-editor", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview125SimplePhotoEditor() {
        DynamicTheme(darkTheme = true) {
            val rotateDesc = stringResource(R.string.rotate_90)
            val flipDesc = stringResource(R.string.action_flip_horizontal)
            val cropDesc = stringResource(R.string.action_toggle_crop)
            val resetDesc = stringResource(R.string.action_reset_edits)
            AppScaffold(
                title = {
                    Text(
                        stringResource(R.string.title_simple_edit),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                onNavigateBack = {},
                actions = {
                    IconButton(onClick = {}, modifier = Modifier.semantics { contentDescription = rotateDesc }) { IconRotateRight() }
                    IconButton(onClick = {}, modifier = Modifier.semantics { contentDescription = flipDesc }) { IconFlip() }
                    IconButton(onClick = {}, modifier = Modifier.semantics { contentDescription = cropDesc }) { IconCrop() }
                    IconButton(onClick = {}, modifier = Modifier.semantics { contentDescription = resetDesc }) { IconRestartAlt() }
                    IconButton(onClick = {}) { IconSave() }
                },
            ) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(stringResource(R.string.action_edit_simple), style = MaterialTheme.typography.bodyLarge)
                                Text(stringResource(R.string.action_edit_advanced), style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SimplePhotoFilterPreset.entries.forEachIndexed { idx, preset ->
                                SelectableChip(
                                    label = stringResource(preset.labelRes()),
                                    selected = idx == 1,
                                    onClick = {},
                                )
                            }
                        }
                    }
                    SimpleEditPhotoControls(
                        state = SimplePhotoEditState().withPreset(SimplePhotoFilterPreset.Vivid),
                        selectedSlider = SimplePhotoSlider.Brightness,
                        baseBitmap = null,
                        onSelectFilter = {},
                        onSelectSlider = {},
                        onSliderChange = {},
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "126-simple-advanced-video-editor", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview126SimpleAndAdvancedVideoEditor() {
        DynamicTheme(darkTheme = true) {
            val muteDesc = stringResource(R.string.action_toggle_mute)
            AppScaffold(
                title = {
                    Text(
                        stringResource(R.string.title_simple_edit),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                onNavigateBack = {},
                actions = {
                    IconButton(onClick = {}, modifier = Modifier.semantics { contentDescription = muteDesc }) { IconVolumeOff() }
                    IconButton(onClick = {}) { IconSave() }
                },
                containerColor = Color.Black,
            ) { padding ->
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).background(Color(0xFF121212)),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SpeedAndExportPanelContent(
                            playbackSpeed = 1.5f,
                            exportResolution = VideoExportResolution.P1080,
                            onSpeedChange = {},
                            onResolutionChange = {},
                        )
                        TrimNudgeControls(
                            startMs = 1_200L,
                            endMs = 12_500L,
                            enabled = true,
                            onNudgeStart = {},
                            onNudgeEnd = {},
                        )
                    }
                    SimpleEditVideoControls(
                        state = VideoEditState(durationMs = 15_000L, trimStartMs = 2_000L, trimEndMs = 12_000L),
                        isPlaying = true,
                        positionMs = 5_000L,
                        selectedAspect = VideoCropAspect.Square,
                        thumbnails = emptyList(),
                        onTogglePlay = {},
                        onTrimCommit = { _, _ -> },
                        onSelectAspect = {},
                    )
                }
            }
        }
    }
}

@Composable
private fun tooltipListPreview(resIds: List<Int>) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        resIds.forEach { res ->
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.inverseSurface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(res),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun personMenuCard(
    countText: String,
    ungroupText: String,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(112.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(Color(0xFF81D4FA), Color(0xFFB39DDB)))),
        )
        Text("Ana Ruiz", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Text(countText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    IconLinkOff()
                    Text(ungroupText, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

@Composable
private fun translateGalleryPreview(
    state: GalleryUiState,
    initialSearchActive: Boolean = false,
) {
    DynamicTheme(darkTheme = true) {
        CompositionLocalProvider(LocalColumnCount provides remember { mutableFloatStateOf(3f) }) {
            GalleryScreen(
                backStack = NavBackStack(arrayOf<Route>(Route.Gallery)),
                state = state,
                actions = GalleryActions.Noop,
                initialSearchActive = initialSearchActive,
                thumbnail = { photo, modifier -> translatePlaceholderTile(photo, modifier) },
            )
        }
    }
}

@Composable
private fun translatePlaceholderTile(photo: Photo, modifier: Modifier) {
    val palette = listOf(
        Color(0xFFFF8A65) to Color(0xFFFFD180),
        Color(0xFF81D4FA) to Color(0xFFB39DDB),
        Color(0xFFA5D6A7) to Color(0xFFFFF59D),
        Color(0xFFF48FB1) to Color(0xFFCE93D8),
    )
    val (start, end) = palette[(photo.id % palette.size).toInt()]
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Brush.linearGradient(listOf(start, end))),
        contentAlignment = Alignment.Center,
    ) {
        if (photo.isGif) {
            Box(
                modifier = Modifier
                    .background(Color.Black.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = stringResource(R.string.gif_badge),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

private fun sampleTranslatePhotos(): List<Photo> = listOf(
    "IMG_20250715_121804.jpg",
    "IMG_20250714_093217.jpg",
    "IMG_20250713_174501.jpg",
    "IMG_20250712_201133.jpg",
    "IMG_20250711_150244.jpg",
    "IMG_20250710_080356.jpg",
).mapIndexed { i, name ->
    sampleTranslatePhoto(i + 1L, name, FIXED_PHOTO_DATE - i * FIXED_DAY_MS)
}

private fun sampleTranslatePhoto(id: Long, name: String, date: Long): Photo = Photo(
    id = id,
    name = name,
    uri = "content://media/external/images/media/$id",
    date = date,
    width = 4032,
    height = 3024,
    dateModified = date / 1000,
    exifSet = true,
    lat = 37.7749,
    long = -122.4194,
    videoData = null,
    panoData = null,
)
