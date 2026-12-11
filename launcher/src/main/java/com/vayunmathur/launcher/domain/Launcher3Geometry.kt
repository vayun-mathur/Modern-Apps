package com.vayunmathur.launcher.domain

/**
 * GrapheneOS Launcher3 (Launcher3QuickStep 17) phone geometry, measured from
 * the stock APK's binary resources. See analysis/launcher3-ui-gap.md for the
 * evidence table. Pure values and bucket math so the geometry is testable
 * without Compose; UI files convert dp/sp at the call site.
 *
 * Measured values come from device_profiles.xml, the handheld spec files,
 * paddings_5_col.xml and dimens in the pulled APK. Values for grid column
 * counts GrapheneOS does not ship on phones (3 and 6, kept because our
 * settings offer them) follow the APK's iconSize ladder one step beyond the
 * measured 4- and 5-column points and are marked as ladder steps, not
 * measurements.
 */
object Launcher3Geometry {

    // device_profiles.xml handheld profiles + spec_handheld_workspace_cell_*:
    // 4 columns -> iconSize60dp resource (66dp), text 14sp;
    // 5 columns -> iconSize52dp resource (57dp), text 12sp.
    // 3 and 6 columns step one rung along the same iconSize ladder
    // (iconSize66dp=72dp, iconSize48dp=52dp); text follows the measured
    // 16sp (2x2) / 14sp / 12sp progression.
    fun iconSizeDp(columns: Int): Float = when (columns.coerceIn(3, 6)) {
        3 -> 72f
        4 -> 66f
        5 -> 57f
        else -> 52f
    }

    fun labelTextSizeSp(columns: Int): Float = when (columns.coerceIn(3, 6)) {
        3 -> 16f
        4 -> 14f
        else -> 12f
    }

    /** device_profiles: numAllAppsColumns equals the workspace columns on phones. */
    fun allAppsColumns(workspaceColumns: Int): Int = workspaceColumns

    /**
     * Adaptive all-apps column count across window width buckets: keeps the exact
     * user/phone column count on compact screens and scales up on tablets/foldables
     * so drawer cells do not stretch across wide windows.
     */
    fun adaptiveAllAppsColumns(
        workspaceColumns: Int,
        isMedium: Boolean,
        isExpanded: Boolean,
    ): Int = when {
        isExpanded -> maxOf(workspaceColumns, 7)
        isMedium -> maxOf(workspaceColumns, 6)
        else -> allAppsColumns(workspaceColumns)
    }

    /** Wide-screen max widths (no-op on compact phones). */
    const val TabletWorkspaceMaxWidthDp = 840f
    const val TabletHotseatMaxWidthDp = 600f
    const val TabletDropBarMaxWidthDp = 560f
    const val FolderMaxWidthDp = 480f

    /** device_profiles: 4-column workspace -> 3x3 folder, 5-column -> 4x4 folder. */
    fun folderColumns(workspaceColumns: Int): Int =
        (workspaceColumns - 1).coerceIn(3, 4)

    // dimens: dynamic_grid_edge_margin / cell_layout_padding.
    const val WorkspaceEdgeMarginDp = 10.77f

    // device_profiles borderSpace / dynamic_grid_cell_border_spacing.
    const val CellBorderSpacingDp = 16f

    // dimens: dynamic_grid_cell_padding_x; spec cell iconDrawablePadding (5-col).
    const val CellPaddingXD = 8f
    const val IconDrawablePaddingDp = 4f

    // dimens: all_apps_icon_drawable_padding.
    const val AllAppsDrawablePaddingDp = 8f

    // dimens: all_apps_label_text_size.
    const val AllAppsLabelTextSizeSp = 14f

    // dimens: page_indicator_dot_size, page_indicator_gap_width,
    // workspace_page_indicator_height.
    const val PageIndicatorDotDp = 6f
    const val PageIndicatorGapDp = 4f
    const val PageIndicatorHeightDp = 24f

    // dimens: workspace_content_scale (the workspace behind a fully open drawer).
    const val WorkspaceContentScale = 0.97f

    // dimens: all_apps_search_bar_field_height, all_apps_header_pill_height,
    // all_apps_header_pill_corner_radius, all_apps_header_top_padding,
    // all_apps_header_bottom_padding, all_apps_tabs_margin_top.
    const val AllAppsSearchFieldHeightDp = 48f
    const val AllAppsHeaderPillHeightDp = 48f
    const val AllAppsHeaderPillRadiusDp = 12f
    const val AllAppsHeaderTopPaddingDp = 36f
    const val AllAppsHeaderBottomPaddingDp = 14f
    const val AllAppsTabsMarginTopDp = 8f

    // dimens: all_apps_divider_width, all_apps_divider_height.
    const val AllAppsDividerWidthDp = 128f
    const val AllAppsDividerHeightDp = 2f

    // dimens: dynamic_grid_drop_target_size, drop_target_top_margin,
    // drop_target_bottom_margin, drop_target_button_gap,
    // drop_target_button_frame_radius, drop_target_text_size.
    const val DropTargetSizeDp = 56f
    const val DropTargetTopMarginDp = 32f
    const val DropTargetBottomMarginDp = 16f
    const val DropTargetButtonGapDp = 28f
    const val DropTargetFrameRadiusDp = 80f
    const val DropTargetTextSizeSp = 16f

    // dimens: folder_top_padding_default, folder_content_padding_left_right,
    // folder_cell_x_padding, folder_cell_y_padding, folder_footer_height_default.
    const val FolderTopPaddingDp = 24f
    const val FolderContentPaddingDp = 8f
    const val FolderCellXPaddingDp = 9f
    const val FolderCellYPaddingDp = 6f
    const val FolderFooterHeightDp = 56f
    const val FolderGutterDp = 16f

    // dimens: fastscroll_popup_text_size (width/height/margin live in DrawerFastScroll).
    const val FastScrollPopupTextSizeSp = 32f

    // dimens: all_apps_prediction_row_divider_height,
    // all_apps_predicted_icon_vertical_padding.
    const val PredictionDividerHeightDp = 17f
    const val PredictedIconVerticalPaddingDp = 8f

    // dimens: bg_popup_item_height/width, popup_padding_start/end,
    // popup_margin, popup_arrow_corner_radius.
    const val PopupItemHeightDp = 52f
    const val PopupItemWidthDp = 216f
    const val PopupPaddingStartDp = 10f
    const val PopupPaddingEndDp = 14f
    const val PopupMarginDp = 2f
    const val PopupArrowCornerRadiusDp = 2f

    // dimens: deep_shortcut_icon_size, system_shortcut_icon_size,
    // system_shortcut_header_height.
    const val DeepShortcutIconDp = 35f
    const val SystemShortcutIconDp = 20f
    const val SystemShortcutHeaderHeightDp = 52f

    // dimens: folder_label_text_scale (folder labels render larger than
    // workspace labels for the same grid).
    const val FolderLabelTextScale = 1.14f

    // dimens: dragged_bubble_elevation (shadow under a picked-up icon).
    const val DraggedBubbleElevationDp = 3f

    // dimens: profile_badge_size (system work-profile badge extent).
    const val ProfileBadgeDp = 24f

    // Notification dot: distinct from profile_badge_size (24dp, work
    // briefcase). Stock dot is a small filled circle at the icon's
    // top-end; size/offset below are the Launcher3 dot dimens.
    const val NotificationDotSizeDp = 10f
    const val NotificationDotOffsetDp = 1f
    // Popup surface: stock popup uses its own background (not the M3
    // SettingsRow surface); row height already in PopupItemHeightDp.
    // Drawer search pill: all_apps_search_bar_field_height/radius above.
    const val WidgetPreviewMaxWidthDp = 220f
    const val WidgetPreviewMaxHeightDp = 140f

    // dimens: widget_picker_title_font_size, widget_picker_header_app_title_font_size,
    // widget_cell_title_font_size, widget_cell_description_font_size.
    const val WidgetPickerTitleSizeSp = 24f
    const val WidgetGroupTitleSizeSp = 16f
    const val WidgetCellTitleSizeSp = 14f
    const val WidgetCellDescriptionSizeSp = 12f

    /**
     * paddings_5_col.xml: workspace top padding for the measured empty-space
     * bucket. maxEmptySpace is the vertical room left after the grid's
     * minimum cells, in dp.
     */
    fun workspaceTopPaddingDp(maxEmptySpaceDp: Float): Float = when {
        maxEmptySpaceDp <= 23f -> 0f
        maxEmptySpaceDp <= 45f -> 8f
        maxEmptySpaceDp <= 64f -> 16f
        maxEmptySpaceDp <= 115f -> 36f
        maxEmptySpaceDp <= 139f -> 48f
        maxEmptySpaceDp <= 155f -> 60f
        else -> 72f
    }

    /** paddings_5_col.xml: extra bottom padding under the workspace (hotseat excluded). */
    fun workspaceBottomExtraDp(maxEmptySpaceDp: Float): Float = when {
        maxEmptySpaceDp <= 45f -> 0f
        else -> workspaceTopPaddingDp(maxEmptySpaceDp)
    }

    /** Minimum workspace cell height of the matching handheld device profile. */
    fun minCellHeightDp(columns: Int): Float = if (columns <= 4) 104f else 108f
}
