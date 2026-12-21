package app.mpvnova.player

import android.content.Context
import androidx.preference.PreferenceManager.getDefaultSharedPreferences

internal const val PREF_SERIES_ASPECT_RATIO = "remember_series_aspect_ratio"
private const val SERIES_ASPECT_RATIO_STORE = "series_aspect_ratios_v1"

internal fun MPVActivity.saveSeriesAspectRatio(ratio: String) {
    val prefs = getDefaultSharedPreferences(applicationContext)
    if (ratio !in RZ_ASPECT_CHOICES) return
    prefs.edit().putString(PREF_RZ_LAST_ASPECT, ratio).apply()
    if (!prefs.getBoolean(PREF_SERIES_ASPECT_RATIO, false)) return
    val key = currentAspectSeriesKey ?: resolveTrackSeriesKey()?.also { currentAspectSeriesKey = it } ?: return
    getSharedPreferences(SERIES_ASPECT_RATIO_STORE, Context.MODE_PRIVATE)
        .edit().putString(key, ratio).apply()
}

internal fun MPVActivity.applySeriesAspectRatio() {
    val prefs = getDefaultSharedPreferences(applicationContext)
    currentAspectSeriesKey = if (prefs.getBoolean(PREF_SERIES_ASPECT_RATIO, false))
        currentTrackSeriesKey ?: resolveTrackSeriesKey() else null
    val stored = currentAspectSeriesKey?.let {
        getSharedPreferences(SERIES_ASPECT_RATIO_STORE, Context.MODE_PRIVATE).getStringIfTyped(it)
    }
    rzAspectChoice = resolveRzDefaultAspect(
        prefs.getStringIfTyped(PREF_RZ_DEFAULT_ASPECT),
        prefs.getStringIfTyped(PREF_RZ_LAST_ASPECT),
        stored,
    )
    // Set file-local options on the mpv hook thread, before the first frame.
    // SurfaceView transforms are applied separately on the UI thread after FILE_LOADED.
    applyFileAspectRatio(
        if (mpvGetPropertyString("current-vo") == "mediacodec_embed") RZ_ASPECT_ORIGINAL else rzAspectChoice
    )
}

internal fun applyFileAspectRatio(ratio: String) {
    // File-local options avoid leaking an override into another file.
    mpvSetPropertyString("file-local-options/keepaspect", if (ratio == "fill") "no" else "yes")
    aspectRatioMpvOptions(if (ratio == "fill") RZ_ASPECT_ORIGINAL else ratio).forEach { (name, value) ->
        mpvSetPropertyString("file-local-options/$name", value)
    }
}

internal fun aspectRatioMpvOptions(ratio: String): Map<String, String> = buildMap {
    val useContainerAspect = ratio == "-1" || ratio == "panscan"
    // Keep the stored Auto value compatible while avoiding mpv's deprecated -1 override.
    if (useContainerAspect) put("video-aspect-method", "container")
    put("video-aspect-override", if (useContainerAspect) "no" else ratio)
    put("panscan", if (ratio == "panscan") "1" else "0")
}
