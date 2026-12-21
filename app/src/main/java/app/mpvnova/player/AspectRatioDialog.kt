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

// Wait for PLAYBACK_RESTART (first decoded frame) and stable SurfaceView layout.
// Do not change file-local MPV video geometry on the Realtek direct renderer.
private const val RZ_ASPECT_SETTLE_MS = 250L

internal fun MPVActivity.applyAspectRatioChoice(ratio: String) {
    if (ratio !in RZ_ASPECT_CHOICES) return
    rzAspectChoice = ratio
    eventUiHandler.removeCallbacks(rzAspectRefreshRunnable)
    applyRzAspectForCurrentVideo(force = true)
}

internal fun MPVActivity.applyRzAspectForCurrentVideo(force: Boolean = false) {
    if (!isBindingInitialized || !activityIsForeground || activityIsDestroying ||
        !playbackSession.initialFileLoadApplied || playbackSession.playbackEnded ||
        !rzAspectPlaybackReady) return
    val vo = mpvGetPropertyString("current-vo")?.takeIf { it.isNotBlank() && it != "null" } ?: return
    val surface = player
    if (surface.width <= 0 || surface.height <= 0 || !surface.holder.surface.isValid) return
    if (vo == "mediacodec_embed") {
        val source = mpvGetPropertyDouble("video-params/aspect")
            ?: mpvGetPropertyDouble("video-dec-params/aspect") ?: 0.0
        if (!source.isFinite() || source <= 0.0) return
        val scale = rzDirectAspectScale(rzAspectChoice, source, surface.width, surface.height)
        if (surface.scaleX != scale.first || surface.scaleY != scale.second) {
            surface.pivotX = surface.width / 2f
            surface.pivotY = surface.height / 2f
            surface.scaleX = scale.first
            surface.scaleY = scale.second
            android.util.Log.d("RzAspect", "direct mode=$rzAspectChoice source=$source surface=${surface.width}x${surface.height} scale=$scale")
        }
    } else {
        if (surface.scaleX != 1f) surface.scaleX = 1f
        if (surface.scaleY != 1f) surface.scaleY = 1f
        if (force || rzAspectAppliedVo != vo) applyFileAspectRatio(rzAspectChoice)
    }
    rzAspectAppliedVo = vo
}

internal fun MPVActivity.refreshRzAspectForVideo() {
    if (!activityIsForeground || !playbackSession.initialFileLoadApplied ||
        activityIsDestroying || playbackSession.playbackEnded || !rzAspectPlaybackReady) return
    eventUiHandler.removeCallbacks(rzAspectRefreshRunnable)
    eventUiHandler.postDelayed(rzAspectRefreshRunnable, RZ_ASPECT_SETTLE_MS)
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
