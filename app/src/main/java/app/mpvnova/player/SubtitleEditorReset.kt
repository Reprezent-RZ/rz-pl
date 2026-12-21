package app.mpvnova.player

internal fun MPVActivity.resetSubtitleEditorStyle() {
    val hadGray = subtitleState.resetEditorStyle()
    subtitleState.resetFilterLevelsToDefaults()
    subtitleState.customSubStyleEnabled = false
    applySubScaleProperty()
    applySubPosProperty()
    applySecondaryPosProperty()
    writeSettings()
    applyCustomSubtitleStyle()
    if (hadGray) rebuildSelectedSubtitleTracks()
    writeSubtitleStyleSettings()
}
