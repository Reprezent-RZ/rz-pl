package app.mpvnova.player

import app.mpvnova.player.databinding.DialogOptionItemBinding
import app.mpvnova.player.databinding.DialogVideoProcessingBinding
import app.mpvnova.player.databinding.DialogSettingToggleItemBinding
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.preference.PreferenceManager.getDefaultSharedPreferences

internal fun MPVActivity.openAspectMenu(restoreState: StateRestoreCallback): Boolean {
    val ratios = resources.getStringArray(R.array.aspect_ratios) + "fill"
    val names = resources.getStringArray(R.array.aspect_ratio_names) + getString(R.string.rz_aspect_fill)
    val currentRatio = rzAspectChoice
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

internal fun MPVActivity.applyAspectRatioChoice(ratio: String) {
    if (ratio !in RZ_ASPECT_CHOICES) return
    rzAspectChoice = ratio
    val vo = mpvGetPropertyString("current-vo")
    rzAspectAppliedVo = vo
    // Keep the 2.5 direct SurfaceView path; don't use mpv zoom on embedded MediaCodec.
    if (vo == "mediacodec_embed") {
        applyFileAspectRatio(RZ_ASPECT_ORIGINAL)
    } else {
        applyFileAspectRatio(ratio)
    }
    updateRzAspectSurface()
}

internal fun MPVActivity.updateRzAspectSurface() {
    val surface = findViewById<android.view.SurfaceView>(R.id.player) ?: return
    val scale = if (mpvGetPropertyString("current-vo") == "mediacodec_embed") {
        val source = mpvGetPropertyDouble("video-dec-params/aspect")
            ?: mpvGetPropertyDouble("video-params/aspect") ?: 0.0
        rzDirectAspectScale(rzAspectChoice, source, surface.width, surface.height)
    } else 1f to 1f
    if (surface.scaleX != scale.first) surface.scaleX = scale.first
    if (surface.scaleY != scale.second) surface.scaleY = scale.second
}

internal fun MPVActivity.refreshRzAspectForVideo() {
    if (!playbackSession.initialFileLoadApplied || activityIsDestroying || playbackSession.playbackEnded) return
    val vo = mpvGetPropertyString("current-vo")
    if (vo != rzAspectAppliedVo) applyAspectRatioChoice(rzAspectChoice)
    else updateRzAspectSurface()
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
    val next = nextRzAspect(rzAspectChoice)

    applyAspectRatioChoice(next)
    saveSeriesAspectRatio(next)

    return next
}
