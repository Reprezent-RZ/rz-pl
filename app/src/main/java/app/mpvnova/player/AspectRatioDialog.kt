package app.mpvnova.player

import app.mpvnova.player.databinding.DialogOptionItemBinding
import app.mpvnova.player.databinding.DialogVideoProcessingBinding
import app.mpvnova.player.databinding.DialogSettingToggleItemBinding
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.preference.PreferenceManager.getDefaultSharedPreferences
import kotlin.math.abs

// mpv reports aspect overrides as floats, so a value is "selected" when it lands
// within this tolerance of an array entry (enough to tell 16:9 from 16:10/4:3).
private const val ASPECT_RATIO_MATCH_TOLERANCE = 0.01

internal fun MPVActivity.openAspectMenu(restoreState: StateRestoreCallback): Boolean {
    val ratios = resources.getStringArray(R.array.aspect_ratios) + "fill"
    val names = resources.getStringArray(R.array.aspect_ratio_names) + "Fill / Vyplniť"
    val currentRatio = currentAspectRatioChoice()
    val binding = DialogVideoProcessingBinding.inflate(layoutInflater)
    lateinit var dialog: AlertDialog
    binding.videoProcessingEyebrow.setText(R.string.drawer_section_video)
    binding.videoProcessingTitle.setText(R.string.aspect_ratio)
    binding.videoProcessingSummary.isVisible = false
    binding.videoProcessingDoneBtn.setOnClickListener { dialog.dismiss() }
    var selectedRow: android.view.View? = null
    for (index in names.indices) {
        val itemBinding = DialogOptionItemBinding.inflate(
            layoutInflater,
            binding.videoProcessingRows,
            false
        )
        val isSelected = ratios[index] == currentRatio
        itemBinding.optionText.text = names[index]
        itemBinding.optionCheck.isVisible = isSelected
        itemBinding.root.isActivated = isSelected
        if (isSelected) selectedRow = itemBinding.root
        itemBinding.root.setOnClickListener {
            applyAspectRatioChoice(ratios[index])
            saveRzLastAspectChoice(ratios[index])
            saveSeriesAspectRatio(ratios[index])
            dialog.dismiss()
        }
        binding.videoProcessingRows.addView(itemBinding.root)
    }
    val toggle = DialogSettingToggleItemBinding.inflate(layoutInflater, binding.videoProcessingRows, false)
    val prefs = getDefaultSharedPreferences(applicationContext)
    toggle.optionToggleTitle.setText(R.string.aspect_ratio_remember_series)
    toggle.optionToggleDetail.isVisible = false
    toggle.optionToggle.isChecked = prefs.getBoolean(PREF_SERIES_ASPECT_RATIO, false)
    toggle.root.setOnClickListener {
        val enabled = !toggle.optionToggle.isChecked
        toggle.optionToggle.isChecked = enabled
        prefs.edit().putBoolean(PREF_SERIES_ASPECT_RATIO, enabled).apply()
        if (enabled) {
            saveSeriesAspectRatio(currentRatio)
            applyAspectRatioChoice(currentRatio)
        }
    }
    binding.videoProcessingRows.addView(toggle.root)
    handleInsetsAsPadding(binding.root)
    dialog = with(AlertDialog.Builder(this)) {
        setView(binding.root)
        setOnDismissListener { restoreState(); reopenDrawerIfPending() }
        create()
    }
    showWidePlayerDialog(dialog, aspectRatioDialogLayout())
    val focusRow = selectedRow ?: binding.videoProcessingRows.getChildAt(0)
    focusRow?.post { focusRow.requestFocus() }
    return false
}

private val rzDirectChoices = java.util.WeakHashMap<MPVActivity, String>()

private const val PREF_RZ_LAST_ASPECT_CHOICE = "rz_25_last_aspect_choice"

internal fun MPVActivity.lastRzAspectChoice(): String? =
    getDefaultSharedPreferences(applicationContext)
        .getString(PREF_RZ_LAST_ASPECT_CHOICE, null)
        ?.takeIf { it == "fill" || it in resources.getStringArray(R.array.aspect_ratios) }

private fun MPVActivity.saveRzLastAspectChoice(ratio: String) {
    // Persist only the selected mode, never the previous video's dimensions or scales.
    rzAspectRestoreGeneration++
    getDefaultSharedPreferences(applicationContext).edit()
        .putString(PREF_RZ_LAST_ASPECT_CHOICE, ratio).apply()
}

internal fun MPVActivity.scheduleRzLastAspectRestore() {
    val ratio = lastRzAspectChoice() ?: return
    val generation = rzAspectRestoreGeneration
    // Restore once after the first playback restart, using the original 2.5 manual path.
    eventUiHandler.postDelayed({
        if (generation != rzAspectRestoreGeneration || activityIsDestroying ||
            isFinishing || isDestroyed || playbackSession.playbackEnded ||
            !playbackSession.initialFileLoadApplied
        ) return@postDelayed
        val vo = mpvGetPropertyString("current-vo") ?: return@postDelayed
        if (vo == "null" || vo.isBlank()) return@postDelayed
        if (vo == "mediacodec_embed") {
            val surface = findViewById<android.view.SurfaceView>(R.id.player) ?: return@postDelayed
            val source = mpvGetPropertyDouble("video-dec-params/aspect")
                ?: mpvGetPropertyDouble("video-params/aspect") ?: return@postDelayed
            if (surface.width <= 0 || surface.height <= 0 || !source.isFinite() || source <= 0)
                return@postDelayed
        }
        applyAspectRatioChoice(ratio)
        android.util.Log.i("RzAspect", "Restored last aspect choice: $ratio")
    }, 250L)
}

private fun MPVActivity.currentAspectRatioChoice(): String {
    if (mpvGetPropertyString("current-vo") == "mediacodec_embed")
        return rzDirectChoices[this] ?: "-1"
    if (mpvGetPropertyString("keepaspect") == "no") return "fill"

    val panscan = mpvGetPropertyDouble("panscan") ?: 0.0
    if (panscan > 0.0)
        return "panscan"
    val override = mpvGetPropertyDouble("video-aspect-override") ?: -1.0
    val ratios = resources.getStringArray(R.array.aspect_ratios)
    return ratios.firstOrNull { entry ->
        val value = aspectRatioEntryValue(entry)
        value != null && override > 0.0 && abs(value - override) < ASPECT_RATIO_MATCH_TOLERANCE
    } ?: "-1"
}

private fun aspectRatioEntryValue(entry: String): Double? {
    if (entry.contains(':')) {
        val parts = entry.split(':')
        val width = parts.getOrNull(0)?.toDoubleOrNull()
        val height = parts.getOrNull(1)?.toDoubleOrNull()
        return if (width != null && height != null && height != 0.0) width / height else null
    }
    return entry.toDoubleOrNull()
}

private fun MPVActivity.applyAspectRatioChoice(ratio: String) {
    val surface = findViewById<android.view.SurfaceView>(R.id.player)
    val direct = mpvGetPropertyString("current-vo") == "mediacodec_embed"
    if (surface != null && direct) {
        rzDirectChoices[this] = ratio
        mpvSetPropertyString("video-aspect-override", "no")
        mpvSetPropertyString("panscan", "0")
        val w = surface.width
        val h = surface.height
        val source = mpvGetPropertyDouble("video-dec-params/aspect")
            ?: mpvGetPropertyDouble("video-params/aspect") ?: 0.0
        if (w > 0 && h > 0 && source.isFinite() && source > 0.0) {
            val screen = w.toDouble() / h
            val target = aspectRatioEntryValue(ratio)?.takeIf { it.isFinite() && it > 0.0 } ?: source
            val fit = target / screen
            val zoom = ratio == "panscan"
            surface.scaleX = (if (ratio == "fill") 1.0 else if (zoom) maxOf(1.0, fit) else minOf(1.0, fit)).toFloat()
            surface.scaleY = (if (ratio == "fill") 1.0 else if (zoom) maxOf(1.0, 1.0 / fit) else minOf(1.0, 1.0 / fit)).toFloat()
            android.util.Log.i("RzAspect", "TEST2 ratio=$ratio source=$source screen=$screen scale=" + surface.scaleX + "," + surface.scaleY)
        } else {
            surface.scaleX = 1f
            surface.scaleY = 1f
        }
        return
    }
    rzDirectChoices.remove(this)
    surface?.scaleX = 1f
    surface?.scaleY = 1f
    mpvSetPropertyString("keepaspect", if (ratio == "fill") "no" else "yes")
    if (ratio == "fill") {
        mpvSetPropertyString("video-aspect-override", "no")
        mpvSetPropertyString("panscan", "0")
        return
    }

    if (getDefaultSharedPreferences(applicationContext).getBoolean(PREF_SERIES_ASPECT_RATIO, false)) {
        applyFileAspectRatio(ratio)
        return
    }
    aspectRatioMpvOptions(ratio).forEach { (name, value) -> mpvSetPropertyString(name, value) }
}

private fun aspectRatioDialogLayout(): PlayerDialogLayout {
    return PlayerDialogLayout(
        widthFraction = 0.56f,
        maxWidthDp = 620f,
        heightFraction = 0.82f,
        maxHeightDp = 560f,
    )
}


internal fun MPVActivity.cycleRzAspectRatio(): String {
    val modes = listOf("-1", "panscan", "16:9", "4:3", "fill")
    val current = modes.indexOf(currentAspectRatioChoice())
    val next = modes[(current + 1) % modes.size]

    applyAspectRatioChoice(next)
    saveRzLastAspectChoice(next)
    saveSeriesAspectRatio(next)

    return next
}
