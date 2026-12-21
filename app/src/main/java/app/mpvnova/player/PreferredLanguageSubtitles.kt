package app.mpvnova.player

import android.content.SharedPreferences
import androidx.preference.PreferenceManager.getDefaultSharedPreferences

internal const val PREF_LIMIT_PREFERRED_LANGUAGE_SUBTITLES = "limit_preferred_language_subtitles"

internal fun SharedPreferences.migratePreferredSubtitleOptIn() = synchronized(this) {
    if (!getBoolean(PREF_SUBTITLE_OPT_IN_RESET, false)) {
        edit().putBoolean(PREF_LIMIT_PREFERRED_LANGUAGE_SUBTITLES, false)
            .putBoolean(PREF_SUBTITLE_OPT_IN_RESET, true).apply()
    }
}

private const val PREF_SUBTITLE_OPT_IN_RESET = "preferred_subtitles_opt_in_reset_v1"

// Run once at file load, after restoring audio. Never fight a later manual subtitle selection.
@Suppress("ReturnCount") // Disabled policy and non-preferred audio keep the existing behavior.
internal fun MPVActivity.applyPreferredLanguageSubtitles(
    preSelect: Boolean = false,
    preSelectAudioId: Int? = null,
): Boolean {
    val prefs = getDefaultSharedPreferences(applicationContext)
    if (!prefs.getBoolean(PREF_LIMIT_PREFERRED_LANGUAGE_SUBTITLES, false)) return false
    val preferredAudio = prefs.getString("default_audio_language", "eng").orEmpty()
    val preferredAudioCodes = rzLanguageOrder(preferredAudio).toSet()
    val audioLanguage = resolveAudioLanguageForPreferredSubtitles(
        preSelect = preSelect,
        preSelectAudioId = preSelectAudioId,
        preferredAudioCodes = preferredAudioCodes,
    ) ?: return false
    if (audioLanguage !in preferredAudioCodes) return false
    val candidates = rankPreferredSubtitles(
        audioLanguage,
        rzLanguageOrder(prefs.getString("default_subtitle_language", "eng").orEmpty()).joinToString(","),
        listTrackMeta("sub"),
        player.sid.takeIf { it > 0 },
    )
    // Constrain mpv's later autoselection too; explicit manual selections still work.
    mpvSetPropertyString("file-local-options/subs-with-matching-audio", "forced")
    selectTrackForFile("sub", candidates.firstOrNull()?.mpvId ?: -1)
    return true
}

private fun MPVActivity.resolveAudioLanguageForPreferredSubtitles(
    preSelect: Boolean,
    preSelectAudioId: Int?,
    preferredAudioCodes: Set<String>,
): String? {
    val explicitAudioId = preSelectAudioId ?: player.aid.takeIf { it > 0 }
    if (explicitAudioId != null) {
        return findTrackMeta("audio", explicitAudioId)?.lang?.let(::normalizedLanguage)
    }
    if (!preSelect) return null
    val audioTracks = listTrackMeta("audio")
    val effectiveAlang = mpvGetPropertyString("alang")
        ?.takeIf { it.isNotBlank() }
        ?.let(::preferredLanguageCodes)
        ?.takeIf { it.isNotEmpty() }
        ?: preferredAudioCodes
    return effectiveAlang.firstNotNullOfOrNull { langCode ->
        langCode.takeIf { code -> audioTracks.any { normalizedLanguage(it.lang) == code } }
    } ?: audioTracks.firstOrNull()?.lang?.let(::normalizedLanguage)
}

private fun rankPreferredSubtitles(
    audioLanguage: String, preferredSubtitles: String, tracks: List<TrackMeta>, currentSubtitle: Int?,
): List<TrackMeta> {
    // Without a configured subtitle language, use the selected (understood) audio language.
    val languages = preferredLanguageCodes(preferredSubtitles).ifEmpty { setOf(audioLanguage) }.toList()
    return tracks.mapNotNull { track ->
        val language = normalizedLanguage(track.lang)
        val rank = languages.indexOf(language)
        val companionLanguage = track.lang.takeIf { language == audioLanguage }.orEmpty()
        val eligible = isCompanionSubtitleTrack(track.title, track.forced, companionLanguage) &&
            (rank >= 0 ||
                isCompanionSubtitleTrack(track.title, track.forced) ||
                (track.lang.isBlank() && track.mpvId == currentSubtitle))
        if (eligible) track to (rank.takeIf { it >= 0 } ?: Int.MAX_VALUE) else null
    }.sortedBy { it.second }.map { it.first }
}

private fun preferredLanguageCodes(languages: String): Set<String> =
    languages.splitToSequence(',').mapNotNull(::normalizedLanguage).toCollection(linkedSetOf())

private fun normalizedLanguage(language: String): String? =
    language.takeIf(String::isNotBlank)?.let(::subtitleLanguageCode)

internal fun subtitleLanguageMatches(first: String, second: String): Boolean =
    first.isNotBlank() && second.isNotBlank() && subtitleLanguageCode(first) == subtitleLanguageCode(second)
