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

    fun build(snapshot: TileSnapshot, packageName: String, launchClassName: String): LayoutElementBuilders.LayoutElement {
        val launch = ActionBuilders.LaunchAction.Builder()
            .setAndroidActivity(
                ActionBuilders.AndroidActivity.Builder()
                    .setPackageName(packageName)
                    .setClassName(launchClassName)
                    .build(),
            )
            .build()
        val clickable = ModifiersBuilders.Clickable.Builder()
            .setId("open_app")
            .setOnClick(launch)
            .build()
        val column = LayoutElementBuilders.Column.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setModifiers(ModifiersBuilders.Modifiers.Builder().setClickable(clickable).build())
        if (snapshot.iconResId != 0) {
            column.addContent(
                LayoutElementBuilders.Image.Builder()
                    .setResourceId(TILE_ICON_RESOURCE_ID)
                    .setWidth(DimensionBuilders.dp(32f))
                    .setHeight(DimensionBuilders.dp(32f))
                    .build(),
            )
            column.addContent(spacer())
        }
        column.addContent(text(snapshot.appName, spSize = 12f, bold = false))
        column.addContent(text(snapshot.primary, spSize = 28f, bold = true))
        if (snapshot.secondary.isNotEmpty()) {
            column.addContent(text(snapshot.secondary, spSize = 14f, bold = false))
        }
        return LayoutElementBuilders.Box.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .addContent(column.build())
            .build()
    }

    private fun spacer(): LayoutElementBuilders.LayoutElement =
        LayoutElementBuilders.Spacer.Builder()
            .setWidth(DimensionBuilders.dp(4f))
            .setHeight(DimensionBuilders.dp(6f))
            .build()

    private fun text(value: String, spSize: Float, bold: Boolean): LayoutElementBuilders.LayoutElement {
        val font = LayoutElementBuilders.FontStyle.Builder().setSize(DimensionBuilders.sp(spSize))
        if (bold) font.setWeight(LayoutElementBuilders.FONT_WEIGHT_BOLD)
        return LayoutElementBuilders.Text.Builder().setText(value).setFontStyle(font.build()).build()
    }
}
