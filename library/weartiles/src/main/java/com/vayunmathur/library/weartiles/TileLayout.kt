package com.vayunmathur.library.weartiles

import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DimensionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders

/** Icon resource id referenced by the layout; served by `MaTileService` resources. */
const val TILE_ICON_RESOURCE_ID: String = "tile_icon"

/**
 * Pure ProtoLayout builder for a [TileSnapshot]: centered, Material-style
 * column (optional icon, app name, primary value, secondary line) whose
 * whole surface is one clickable that launches [launchClassName] in
 * [packageName]. Kept Android-free so unit tests can assert the proto.
 */
object TileLayout {
    internal const val HORIZONTAL_PADDING_DP: Float = 20f
    internal const val VERTICAL_PADDING_DP: Float = 16f
    private const val ICON_SIZE_DP: Float = 32f
    private const val SPACER_WIDTH_DP: Float = 4f
    private const val SPACER_HEIGHT_DP: Float = 6f
    private const val APP_NAME_SP: Float = 12f
    private const val PRIMARY_SP: Float = 28f
    private const val SECONDARY_SP: Float = 14f

    fun build(
        snapshot: TileSnapshot,
        packageName: String,
        launchClassName: String,
    ): LayoutElementBuilders.LayoutElement {
        val column =
            LayoutElementBuilders.Column
                .Builder()
                .setWidth(DimensionBuilders.expand())
                .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
        if (snapshot.iconResId != 0) {
            column.addContent(
                LayoutElementBuilders.Image
                    .Builder()
                    .setResourceId(TILE_ICON_RESOURCE_ID)
                    .setWidth(DimensionBuilders.dp(ICON_SIZE_DP))
                    .setHeight(DimensionBuilders.dp(ICON_SIZE_DP))
                    .build(),
            )
            column.addContent(spacer())
        }
        column.addContent(text(snapshot.appName, spSize = APP_NAME_SP, bold = false, maxLines = 1))
        column.addContent(text(snapshot.primary, spSize = PRIMARY_SP, bold = true, maxLines = 2))
        if (snapshot.secondary.isNotEmpty()) {
            column.addContent(text(snapshot.secondary, spSize = SECONDARY_SP, bold = false, maxLines = 2))
        }
        return LayoutElementBuilders.Box
            .Builder()
            .setWidth(DimensionBuilders.expand())
            .setHeight(DimensionBuilders.expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(rootModifiers(snapshot, packageName, launchClassName))
            .addContent(column.build())
            .build()
    }

    private fun rootModifiers(
        snapshot: TileSnapshot,
        packageName: String,
        launchClassName: String,
    ): ModifiersBuilders.Modifiers {
        val resolvedClassName =
            if (launchClassName.startsWith(".")) "$packageName$launchClassName" else launchClassName
        val launch =
            ActionBuilders.LaunchAction
                .Builder()
                .setAndroidActivity(
                    ActionBuilders.AndroidActivity
                        .Builder()
                        .setPackageName(packageName)
                        .setClassName(resolvedClassName)
                        .build(),
                ).build()
        val clickable =
            ModifiersBuilders.Clickable
                .Builder()
                .setId("open_app")
                .setOnClick(launch)
                .build()
        val padding =
            ModifiersBuilders.Padding
                .Builder()
                .setStart(DimensionBuilders.dp(HORIZONTAL_PADDING_DP))
                .setEnd(DimensionBuilders.dp(HORIZONTAL_PADDING_DP))
                .setTop(DimensionBuilders.dp(VERTICAL_PADDING_DP))
                .setBottom(DimensionBuilders.dp(VERTICAL_PADDING_DP))
                .build()
        val description =
            buildString {
                append(snapshot.appName)
                if (snapshot.primary.isNotEmpty()) append(", ").append(snapshot.primary)
                if (snapshot.secondary.isNotEmpty()) append(", ").append(snapshot.secondary)
            }
        val semantics =
            ModifiersBuilders.Semantics
                .Builder()
                .setContentDescription(description)
                .build()
        return ModifiersBuilders.Modifiers
            .Builder()
            .setPadding(padding)
            .setClickable(clickable)
            .setSemantics(semantics)
            .build()
    }

    private fun spacer(): LayoutElementBuilders.LayoutElement =
        LayoutElementBuilders.Spacer
            .Builder()
            .setWidth(DimensionBuilders.dp(SPACER_WIDTH_DP))
            .setHeight(DimensionBuilders.dp(SPACER_HEIGHT_DP))
            .build()

    private fun text(
        value: String,
        spSize: Float,
        bold: Boolean,
        maxLines: Int,
    ): LayoutElementBuilders.LayoutElement {
        val font = LayoutElementBuilders.FontStyle.Builder().setSize(DimensionBuilders.sp(spSize))
        if (bold) font.setWeight(LayoutElementBuilders.FONT_WEIGHT_BOLD)
        return LayoutElementBuilders.Text
            .Builder()
            .setText(value)
            .setFontStyle(font.build())
            .setMaxLines(maxLines)
            .setOverflow(LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE_END)
            .setMultilineAlignment(LayoutElementBuilders.TEXT_ALIGN_CENTER)
            .build()
    }
}
