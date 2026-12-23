package app.mpvnova.player

import android.content.SharedPreferences

/** Applied once on upgrade; does not touch any decoder, subtitle, seek or playback preferences. */
internal fun SharedPreferences.migrateRzModernAppearance() {
    val key = "rz_modern_glass_v1"
    if (getBoolean(key, false)) return
    ColorThemeCustomizationStore.write(this, ColorThemeCustomization.DEFAULT.copy(
        accentId = "amber",
        surfaceBase = ColorSurfaceBase.OBSIDIAN,
        surfaceDepth = ColorSurfaceDepth.AIRY,
        windowBackdrop = ColorWindowBackdrop.CLEAN,
        borderStyle = ColorBorderStyle.DEFINED,
        dialogDim = ColorDialogDimStrength.LIGHT,
        focusWash = ColorFocusWashStrength.VIVID,
    ))
    // Keep the user's time mode, order, hidden controls and any other non-style choices.
    PlayerUiCustomizationStore.write(this, PlayerUiCustomizationStore.read(this).copy(
        surface = PlayerPanelSurface.GLASS,
        panelOpacityPercent = 78,
        scrimStrengthPercent = 42,
        gradientEnabled = true,
        panelOutlineEnabled = true,
        cornerRadiusDp = 18,
        widthPercent = 96,
        horizontalPaddingDp = 14,
        topPaddingDp = 8,
        bottomPaddingDp = 8,
        rowSpacingDp = 2,
        verticalOffsetDp = 10,
        seekbarSize = PlayerSeekbarSize.THIN,
        seekbarPosition = PlayerSeekbarPosition.ABOVE,
        seekbarThumbSize = PlayerSeekbarThumbSize.SMALL,
        seekbarThumbShape = PlayerSeekbarThumbShape.SOLID,
        seekbarThumbColor = PlayerSeekbarThumbColor.APP_COLOR,
        seekbarThumbCustomHex = null,
        seekbarThumbGlowEnabled = false,
        seekbarThumbOutlineEnabled = false,
        seekbarPlayedColor = PlayerSeekbarThumbColor.APP_COLOR,
        seekbarPlayedCustomHex = null,
        timePresentation = PlayerTimePresentation.PLAIN,
        timeTextSizeSp = 13,
        controlSize = PlayerControlSize.COMPACT,
        controlSpacingDp = 2,
        buttonTreatment = PlayerButtonTreatment.SOFT,
        buttonFocusOutlineWidthDp = 2,
        controlAlignment = PlayerControlAlignment.START,
    ))
    val title = PlayerTitleStyleStore.read(this)
    PlayerTitleStyleStore.write(this, title.copy(
        title = title.title.copy(sizeSp = 22f, weight = PlayerTitleWeight.SEMIBOLD),
        episodeTitle = title.episodeTitle.copy(sizeSp = 14f),
        titlePanel = title.titlePanel.copy(
            surface = PlayerPanelSurface.TRANSPARENT,
            opacityPercent = 0,
            outlineEnabled = false,
            gradientEnabled = false,
            elevationDp = 0,
            alignment = PlayerTitlePanelAlignment.START,
            contentAlignment = PlayerTitlePanelAlignment.START,
            horizontalPaddingDp = 8,
            verticalPaddingDp = 4,
            contentSpacingDp = 3,
            verticalOffsetDp = 16,
            manualPosition = false,
        ),
        clockPanel = title.clockPanel.copy(
            alignment = PlayerTitlePanelAlignment.END,
            verticalOffsetDp = 76,
            manualPosition = false,
        ),
        combinedPanels = false,
    ))
    edit().putBoolean(key, true).apply()
}
