package app.mpvnova.player

import android.content.Context
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager

internal enum class RzSettingsLevel(val labelRes: Int) {
    BASIC(R.string.rz_settings_level_basic),
    MEDIUM(R.string.rz_settings_level_medium),
    ADVANCED(R.string.rz_settings_level_advanced),
}

private const val PREF_SETTINGS_LEVEL = "rz_settings_level_v1"

internal fun rzSettingsLevel(context: Context): RzSettingsLevel {
    val value = PreferenceManager.getDefaultSharedPreferences(context).getString(PREF_SETTINGS_LEVEL, null)
    return RzSettingsLevel.entries.firstOrNull { it.name == value } ?: RzSettingsLevel.BASIC
}

internal fun setRzSettingsLevel(context: Context, level: RzSettingsLevel) {
    PreferenceManager.getDefaultSharedPreferences(context).edit().putString(PREF_SETTINGS_LEVEL, level.name).apply()
}

internal fun rzSettingsCategoryVisible(category: SettingsCategory, level: RzSettingsLevel): Boolean = when (level) {
    RzSettingsLevel.ADVANCED -> true
    RzSettingsLevel.MEDIUM -> category !in setOf(SettingsCategory.DEVELOPER, SettingsCategory.SUPPORT_DIAGNOSTICS)
    RzSettingsLevel.BASIC -> category in setOf(
        SettingsCategory.GENERAL, SettingsCategory.AUDIO, SettingsCategory.SUBTITLES,
        SettingsCategory.VIDEO, SettingsCategory.PLAYER_UI,
        SettingsCategory.APP_UPDATES, SettingsCategory.ABOUT_MPVNOVA,
    )
}

// Visibility alone changes: all settings remain stored and are still used by playback.
internal fun applyRzSettingsLevel(screen: PreferenceGroup, context: Context, resource: Int) {
    val level = rzSettingsLevel(context)
    if (level == RzSettingsLevel.ADVANCED) return
    val advancedOnly = setOf(
        "video_scale", "video_downscale", "video_tscale", "video", "managed_shaders",
        "seek_keys_use_inputconf", "gpu_next", "hi10p_fallback", "shield_decoder_fallback",
        "mpeg2_software_fallback", "autopause_hi10p", "ass_rendering_mode",
        "rz_diagnostics", "rz_developer", "tmdb_read_token",
        "top_actions_in_playerbar", "dpad_up_jumps_to_top_controls", "reset_player_ui_settings",
    )
    val basicKeys = when(resource) {
        R.xml.pref_general -> setOf("rz_ui_language", "save_position", "local_auto_next",
            "seek_step_seconds", "pref_sub_segment_skipping", "background_play")
        R.xml.pref_video -> setOf("video_filter_preset", "video_fastdecode")
        R.xml.pref_rz_subtitles -> setOf("default_subtitle_language_primary_choice", "default_subtitle_language_secondary_choice", "persist_sub_filters",
            "pref_sub_opensubtitles", "rz_direct_text_subtitles")
        R.xml.pref_ui -> setOf("ui_scale_percent", "player_controls_timeout",
            "keep_controls_visible_paused", "display_clock_overlay", "exit_with_double_back")
        else -> null
    }
    fun filter(group: PreferenceGroup) {
        for (i in 0 until group.preferenceCount) {
            val item = group.getPreference(i)
            if (item is PreferenceGroup) {
                filter(item)
                if ((0 until item.preferenceCount).none { item.getPreference(it).isVisible })
                    item.isVisible = false
            } else if (item.key.orEmpty() in advancedOnly ||
                (level == RzSettingsLevel.BASIC && basicKeys != null && item.key.orEmpty() !in basicKeys)) {
                item.isVisible = false
            }
        }
    }
    filter(screen)
}
