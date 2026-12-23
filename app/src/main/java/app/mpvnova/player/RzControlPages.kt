package app.mpvnova.player

import android.view.View

internal fun MPVActivity.applyRzControlPage() {
    val advanced = binding.rzMoreBtn.tag == true
    val group = binding.controlsButtonGroup

    val basic = setOf(
        R.id.playBtn,
        R.id.rzStopBtn,
        R.id.rzRewindBtn,
        R.id.rzForwardBtn,
        R.id.cycleAudioBtn,
        R.id.cycleSubsBtn,
        R.id.rzAspectBtn,
        R.id.cycleDecoderBtn
    )

    for (i in 0 until group.childCount) {
        val child = group.getChildAt(i)
        if (child === binding.rzMoreBtn || child === binding.rzControlSpacer) continue

        if (child.id in setOf(
            R.id.rzStopBtn,
            R.id.rzRewindBtn,
            R.id.rzForwardBtn
        )) {
            child.visibility =
                if (advanced) View.GONE else View.VISIBLE
        } else if (child === binding.rzAspectBtn) {
            child.visibility =
                if (!advanced && !useAudioUI) View.VISIBLE
                else View.GONE
        } else if ((child.id in basic) == advanced) {
            child.visibility = View.GONE
        }
    }

    binding.rzControlSpacer.visibility = if (advanced) View.GONE else View.VISIBLE
    binding.rzMoreBtn.visibility = View.VISIBLE
    binding.rzMoreBtn.setImageResource(
        if (advanced) R.drawable.ic_rz_minimal_back
        else R.drawable.ic_rz_minimal_more
    )

    val order = if (advanced) {
        listOf(
            binding.rzMoreBtn,
            binding.cycleSpeedBtn,
            binding.videoFiltersBtn,
            binding.statsToggleBtn,
            binding.verticalScaleBtn,
            binding.subAdjustBtn,
            binding.shadersBtn,
            binding.voiceBoostBtn,
            binding.volumeBoostBtn,
            binding.nightModeBtn,
            binding.prevBtn,
            binding.nextBtn,
            binding.nextChapterBtn,
            binding.topMenuBtn,
            binding.topPiPBtn
        )
    } else {
        listOf(
            binding.rzRewindBtn,
            binding.playBtn,
            binding.rzForwardBtn,
            binding.rzStopBtn,
            binding.rzControlSpacer,
            binding.cycleAudioBtn,
            binding.cycleSubsBtn,
            binding.rzAspectBtn,
            binding.cycleDecoderBtn,
            binding.rzMoreBtn
        )
    }

    var index = 0
    for (view in order) {
        if (view.parent !== group || view.visibility != View.VISIBLE) continue
        if (group.indexOfChild(view) != index) {
            group.removeView(view)
            group.addView(view, index)
        }
        index++
    }
}

internal fun MPVActivity.toggleRzControlPage() {
    val advanced = binding.rzMoreBtn.tag != true
    binding.rzMoreBtn.tag = advanced

    applyPlayerControlOrderAndVisibility()

    val controls = dpadButtons()
    btnSelected = controls.indexOf(binding.rzMoreBtn)
    updateSelectedDpadButton(controls)

    val group = binding.controlsButtonGroup
    group.animate().cancel()
    group.alpha = 0.65f
    group.translationX =
        (if (advanced) 20f else -20f) *
        resources.displayMetrics.density
    group.animate()
        .alpha(1f)
        .translationX(0f)
        .setDuration(180L)
        .start()
}
