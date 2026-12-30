package com.daylight.camera.ui

/**
 * Single-source-of-truth geometry and palette constants shared by Daylight's
 * live Jetpack Compose screens and JVM visual layout preview verification.
 */
object DaylightLayoutSpec {
    // Palette ARGB values (matching DaylightPalette)
    const val COLOR_PURE_BLACK: Int = 0xFF000000.toInt()
    const val COLOR_DARKROOM_SURFACE: Int = 0xFF101012.toInt()
    const val COLOR_DARKROOM_ELEVATED: Int = 0xFF1B1B1E.toInt()
    const val COLOR_WARM_GOLD: Int = 0xFFE9C46A.toInt()
    const val COLOR_PURE_WHITE: Int = 0xFFFFFFFF.toInt()
    const val COLOR_SOFT_WHITE: Int = 0xD9FFFFFF.toInt()
    const val COLOR_LOOK_UNSELECTED_WHITE: Int = 0xC7FFFFFF.toInt()
    const val COLOR_MUTED_WHITE: Int = 0x8AFFFFFF.toInt()
    const val COLOR_HAIRLINE_WHITE: Int = 0x33FFFFFF.toInt()
    const val COLOR_SCRIM_DARK: Int = 0x99000000.toInt()
    const val COLOR_RICH_GLASS_SCRIM: Int = 0xB8000000.toInt()

    // Viewfinder bottom dock
    const val SHUTTER_TOUCH_DP: Float = 76f
    const val SHUTTER_RING_DP: Float = 72f
    const val SHUTTER_RING_STROKE_DP: Float = 3f
    const val SHUTTER_DISC_DP: Float = 58f
    const val THUMBNAIL_DP: Float = 52f
    const val THUMBNAIL_RADIUS_DP: Float = 14f
    const val FLIP_BUTTON_DP: Float = 48f
    const val DOCK_HORIZONTAL_PADDING_DP: Float = 24f
    const val DOCK_BOTTOM_PADDING_DP: Float = 10f
    const val ZOOM_DOT_DP: Float = 32f
    const val MODE_STRIP_HEIGHT_DP: Float = 26f

    // Slim 3-Look bar
    const val LOOK_BAR_BOTTOM_GAP_DP: Float = 18f
    const val LOOK_BAR_HEIGHT_DP: Float = 40f
    const val LOOK_CHIP_HORIZONTAL_PADDING_DP: Float = 13f

    // Silent Brilliance hairline
    const val BRILLIANCE_TRACK_HEIGHT_DP: Float = 176f
    const val BRILLIANCE_END_PADDING_DP: Float = 10f

    // Review screen
    const val REVIEW_ICON_DP: Float = 44f
    const val REVIEW_TOP_HORIZONTAL_PADDING_DP: Float = 20f
    const val REVIEW_TOP_VERTICAL_PADDING_DP: Float = 16f
    const val REVIEW_WIPE_HANDLE_DP: Float = 36f
    const val REVIEW_PILL_BOTTOM_PADDING_DP: Float = 28f
}
