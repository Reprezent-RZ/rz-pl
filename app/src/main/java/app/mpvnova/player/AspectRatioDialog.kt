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
    val ratios = resources.getStringArray(R.array.aspect_ratios)
    val names = resources.getStringArray(R.array.aspect_ratio_names)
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

private fun MPVActivity.currentAspectRatioChoice(): String {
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
    if (surface != null) {
        val parent = surface.parent as? android.view.View
        val w = parent?.width ?: 0
        val h = parent?.height ?: 0
        val source = mpvGetPropertyDouble("video-params/aspect") ?: 0.0
        if (direct && w > 0 && h > 0 && source > 0.0) {
            val screen = w.toDouble() / h
            val target = aspectRatioEntryValue(ratio) ?: source
            val fit = target / screen
            val zoom = ratio == "panscan"
            surface.scaleX = (if (zoom) maxOf(1.0, fit) else minOf(1.0, fit)).toFloat()
            surface.scaleY = (if (zoom) maxOf(1.0, 1.0 / fit) else minOf(1.0, 1.0 / fit)).toFloat()
            android.util.Log.i("RzAspect", "direct ratio=$ratio source=$source scale=" + surface.scaleX + "," + surface.scaleY)
        } else {
            surface.scaleX = 1f
            surface.scaleY = 1f
        }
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
    val modes = listOf("-1", "panscan", "16:9", "4:3")
    val current = modes.indexOf(currentAspectRatioChoice())
    val next = modes[(current + 1) % modes.size]

    applyAspectRatioChoice(next)
    saveSeriesAspectRatio(next)

    return next
}
