package app.mpvnova.player

import android.content.SharedPreferences

/** Applied once on upgrade; does not touch any decoder, subtitle, seek or playback preferences. */
internal fun SharedPreferences.migrateRzModernAppearance() {
    val key = "rz_modern_minimal_v2"
    if (getBoolean(key, false)) return
    ColorThemeCustomizationStore.write(this, ColorThemeCustomization.DEFAULT.copy(
        accentId = "amber",
        surfaceBase = ColorSurfaceBase.OBSIDIAN,
        surfaceDepth = ColorSurfaceDepth.STANDARD,
        windowBackdrop = ColorWindowBackdrop.CLEAN,
        borderStyle = ColorBorderStyle.MINIMAL,
        dialogDim = ColorDialogDimStrength.LIGHT,
        focusWash = ColorFocusWashStrength.SUBTLE,
    ))
    // Keep the user's time mode, order, hidden controls and any other non-style choices.
    PlayerUiCustomizationStore.write(this, PlayerUiCustomizationStore.read(this).copy(
        surface = PlayerPanelSurface.TRANSPARENT,
        panelOpacityPercent = 0,
        scrimStrengthPercent = 56,
        gradientEnabled = false,
        panelOutlineEnabled = false,
        cornerRadiusDp = 18,
        widthPercent = 100,
        horizontalPaddingDp = 14,
        topPaddingDp = 8,
        bottomPaddingDp = 8,
        rowSpacingDp = 2,
        verticalOffsetDp = 4,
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
        controlSize = PlayerControlSize.STANDARD,
        controlSpacingDp = 2,
        primaryPlayIconSizePercent = 115,
        iconTextOutlineEnabled = true,
        buttonTreatment = PlayerButtonTreatment.MINIMAL,
        buttonFocusOutlineWidthDp = 1,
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
        clock = title.clock.copy(sizeSp = 17f, weight = PlayerTitleWeight.MEDIUM),
        endsAt = title.endsAt.copy(sizeSp = 11f),
        clockPanel = title.clockPanel.copy(
            surface = PlayerPanelSurface.TRANSPARENT,
            opacityPercent = 0,
            gradientEnabled = false,
            outlineEnabled = false,
            elevationDp = 0,
            horizontalPaddingDp = 4,
            verticalPaddingDp = 2,
            contentSpacingDp = 2,
            alignment = PlayerTitlePanelAlignment.END,
            contentAlignment = PlayerTitlePanelAlignment.END,
            verticalOffsetDp = 16,
            manualPosition = false,
        ),
        combinedPanels = false,
    ))
    edit().putBoolean(key, true).apply()
}
