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
    rzAspectAppliedVo = null
    refreshRzAspectForVideo()
}

internal fun MPVActivity.resetRzAspectForNewFile() {
    rzAspectAppliedVo = null
    player.scaleX = 1f
    player.scaleY = 1f
    rzSubtitleOverlay.stop()
}

internal fun MPVActivity.refreshRzAspectForVideo() {
    if (!playbackSession.initialFileLoadApplied || !skipSegments.playbackReady ||
        activityIsDestroying || playbackSession.playbackEnded) return
    val vo = mpvGetPropertyString("current-vo")?.takeIf { it.isNotBlank() && it != "null" } ?: return
    val surface = player
    if (surface.width <= 0 || surface.height <= 0) return
    val source = mpvGetPropertyDouble("video-dec-params/aspect")
        ?: mpvGetPropertyDouble("video-params/aspect") ?: return
    if (!source.isFinite() || source <= 0.0) return

    if (vo == "mediacodec_embed") {
        if (rzAspectAppliedVo != vo) {
            mpvSetPropertyString("video-aspect-override", "no")
            mpvSetPropertyString("panscan", "0")
        }
        // Use the same SurfaceView scaling calculation as the proven 2.5
        // manual zoom. Never issue file-local VO/keepaspect changes to a
        // direct renderer. Calculate again whenever geometry changes.
        val scale = rzDirectAspectScale(rzAspectChoice, source, surface.width, surface.height)
        if (surface.scaleX != scale.first) surface.scaleX = scale.first
        if (surface.scaleY != scale.second) surface.scaleY = scale.second
        rzAspectAppliedVo = vo
        android.util.Log.d("RzAspect", "direct mode=$rzAspectChoice source=$source screen=${surface.width}x${surface.height} scale=$scale")
    } else {
        surface.scaleX = 1f
        surface.scaleY = 1f
        if (rzAspectAppliedVo != vo) {
            rzAspectAppliedVo = vo
            val ratio = rzAspectChoice
            val keep = if (ratio == "fill") "no" else "yes"
            if (mpvGetPropertyString("keepaspect") != keep)
                mpvSetPropertyString("keepaspect", keep)
            // Apply after the VO and first decoded frame exist, just like
            // the 2.5 manual path. Avoid redundant property changes.
            aspectRatioMpvOptions(if (ratio == "fill") RZ_ASPECT_ORIGINAL else ratio)
                .forEach { (name, value) ->
                    val existing = mpvGetPropertyString(name)
                    if (existing != value && (name != "panscan" ||
                        existing?.toDoubleOrNull() != value.toDoubleOrNull()))
                        mpvSetPropertyString(name, value)
                }
        }
    }
    rzSubtitleOverlay.stop()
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
