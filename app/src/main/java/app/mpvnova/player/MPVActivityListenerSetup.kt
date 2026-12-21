package app.mpvnova.player

import android.view.ViewGroup.MarginLayoutParams
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import androidx.activity.addCallback
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

internal fun MPVActivity.bindClickListeners() = with(binding) {
    prevBtn.setOnClickListener { playlistPrev() }
    nextBtn.setOnClickListener { playlistNext() }
    cycleAudioBtn.setOnClickListener { pickAudio() }
    cycleSubsBtn.setOnClickListener { pickSub() }
    playBtn.setOnClickListener { togglePauseFromUser() }
    rzMoreBtn.setOnClickListener { toggleRzControlPage() }
    rzStopBtn.setOnClickListener {
        this@bindClickListeners.finish()
    }
    rzRewindBtn.setOnClickListener {
        seekPlaybackFromDpad(-seekStepMs)
    }
    rzForwardBtn.setOnClickListener {
        seekPlaybackFromDpad(seekStepMs)
    }

    val aspectNotice = android.widget.TextView(this@bindClickListeners).apply {
        textSize = 14f
        setTextColor(android.graphics.Color.WHITE)
        gravity = android.view.Gravity.CENTER
        val density = resources.displayMetrics.density
        setPadding((12 * density).toInt(), (5 * density).toInt(), (12 * density).toInt(), (5 * density).toInt())
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(0xCC222222.toInt())
            cornerRadius = 6 * density
        }
        isFocusable = false
        isClickable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = View.GONE
    }
    val noticeHost = this@bindClickListeners.findViewById<android.widget.FrameLayout>(android.R.id.content)
    noticeHost.addView(aspectNotice, android.widget.FrameLayout.LayoutParams(
        android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
        android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
        android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL
    ).apply { bottomMargin = (80 * resources.displayMetrics.density).toInt() })
    val hideAspectNotice = Runnable { aspectNotice.visibility = View.GONE }
    rzAspectBtn.setOnClickListener {
        val mode = cycleRzAspectRatio()
        val ratios = resources.getStringArray(R.array.aspect_ratios)
        val names = resources.getStringArray(R.array.aspect_ratio_names)
        val label = if (mode == "fill") getString(R.string.rz_aspect_fill)
        else names.getOrNull(ratios.indexOf(mode)) ?: mode
        aspectNotice.removeCallbacks(hideAspectNotice)
        aspectNotice.text = label
        aspectNotice.visibility = View.VISIBLE
        aspectNotice.bringToFront()
        aspectNotice.postDelayed(hideAspectNotice, 1000L)
    }

    this@bindClickListeners.player.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, oldRight, ob ->
        if (r - l != oldRight - ol || b - t != ob - ot) refreshRzAspectForVideo()
    }

    cycleDecoderBtn.setOnClickListener { pickDecoder() }
    videoFiltersBtn.setOnClickListener { pickVideoFilterPreset() }
    verticalScaleBtn.setOnClickListener { showVerticalScaleDialog() }
    TooltipCompat.setTooltipText(verticalScaleBtn, getString(R.string.vertical_scale))
    subAdjustBtn.setOnClickListener { showSubtitleAdjustDialog() }
    TooltipCompat.setTooltipText(subAdjustBtn, getString(R.string.subtitle_adjust))
    shadersBtn.setOnClickListener { openShaderManagerPanel() }
    TooltipCompat.setTooltipText(shadersBtn, getString(R.string.shader_manager_title))
    statsToggleBtn.contentDescription = getString(R.string.rz_info_title)
    TooltipCompat.setTooltipText(statsToggleBtn, getString(R.string.rz_info_title))
    statsToggleBtn.setOnClickListener { showRzPlaybackInfo() }
    cycleSpeedBtn.setOnClickListener { cycleSpeed() }
    voiceBoostBtn.setOnClickListener { adjustVoiceBoost(1, wrap = true) }
    volumeBoostBtn.setOnClickListener { adjustVolumeBoost(1, wrap = true) }
    nightModeBtn.setOnClickListener { adjustNightMode(1, wrap = true) }
    nextChapterBtn.setOnClickListener { seekChapterRelative(1) }
    topPiPBtn.setOnClickListener { goIntoPiP() }
    topMenuBtn.setOnClickListener { openPlayerDrawer() }
    playbackDurationTxt.setOnClickListener { toggleTimeRemainingDisplay() }
    bindSkipButton()
}

internal fun MPVActivity.bindLongClickListeners() = with(binding) {
    cycleAudioBtn.setOnLongClickListener { cycleAudio(); true }
    cycleSpeedBtn.setOnLongClickListener { pickSpeed(); true }
    cycleSubsBtn.setOnLongClickListener { openSubtitleStyleDialog(); true }
    rzAspectBtn.setOnLongClickListener { openAspectMenu(keepPlaybackForDialog()); true }
    prevBtn.setOnLongClickListener { openPlaylistMenu(pauseForDialog()); true }
    nextBtn.setOnLongClickListener { openPlaylistMenu(pauseForDialog()); true }
    cycleDecoderBtn.setOnLongClickListener { cycleDecoderMode(); true }
    statsToggleBtn.setOnLongClickListener { showStatsPickerDialog(); true }
    voiceBoostBtn.setOnLongClickListener { adjustVoiceBoost(-1, wrap = true); true }
    volumeBoostBtn.setOnLongClickListener { adjustVolumeBoost(-1, wrap = true); true }
    nightModeBtn.setOnLongClickListener { adjustNightMode(-1, wrap = true); true }
    nextChapterBtn.setOnLongClickListener { showChapterPickerDialog(); true }
}

internal fun MPVActivity.bindSeekbarListeners() = with(binding.playbackSeekbar) {
    setOnSeekBarChangeListener(seekBarChangeListener)
    keyProgressIncrement = seekbarProgressFromMillis(SEEK_BAR_DPAD_STEP_MS)
}

internal fun MPVActivity.bindTouchAndInsetsListeners() {
    // The upstream player has only D-pad/key handlers for revealing hidden controls.
    // Handle unclaimed taps on the video surface, not on its real child controls.
    if (!isTvUiMode) {
        rzAdaptTouchControls()
        binding.outside.setOnClickListener { toggleControls() }
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(event: MotionEvent): Boolean = true

            override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
                if (!activityIsDestroying && activityIsForeground && !overlayChrome.hasOpenDialog && !inPictureInPicture()) {
                    binding.outside.performClick()
                }
                return true
            }

            override fun onDoubleTap(event: MotionEvent): Boolean {
                if (activityIsDestroying || !activityIsForeground || overlayChrome.hasOpenDialog || inPictureInPicture()) return true
                val fraction = event.x / binding.outside.width.coerceAtLeast(1)
                when {
                    fraction < 0.35f -> {
                        seekPlaybackFromDpad(-seekStepMs)
                        if (binding.controls.visibility != View.VISIBLE) showMinimalSeekOverlay()
                    }
                    fraction > 0.65f -> {
                        seekPlaybackFromDpad(seekStepMs)
                        if (binding.controls.visibility != View.VISIBLE) showMinimalSeekOverlay()
                    }
                    else -> togglePauseFromUser()
                }
                return true
            }
        })
        rzBackgroundGestures = detector
        binding.outside.setOnTouchListener { _, event ->
            // Consume the background gesture from DOWN through UP so no extra click fires.
            detector.onTouchEvent(event)
            true
        }
    }

    ViewCompat.setOnApplyWindowInsetsListener(binding.outside) { view, windowInsets ->
        val insets = windowInsets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        val lp = view.layoutParams as MarginLayoutParams
        // Skip the requestLayout cascade when nothing changed — this fires
        // on every system-bar dispatch.
        val horizMarginsChanged = lp.leftMargin != insets.left || lp.rightMargin != insets.right
        val vertMarginsChanged = lp.topMargin != insets.top || lp.bottomMargin != insets.bottom
        if (horizMarginsChanged || vertMarginsChanged) {
            lp.leftMargin = insets.left
            lp.topMargin = insets.top
            lp.rightMargin = insets.right
            lp.bottomMargin = insets.bottom
            view.layoutParams = lp
            view.post { updatePlayerToastPlacement(animateMove = false) }
        }
        WindowInsetsCompat.CONSUMED
    }
}

internal fun MPVActivity.bindActivityCallbacks() {
    onBackPressedDispatcher.addCallback(this) { onBackPressedImpl() }
    addOnPictureInPictureModeChangedListener { info ->
        onPiPModeChangedImpl(info.isInPictureInPictureMode)
    }
}

internal fun MPVActivity.toggleTimeRemainingDisplay() {
    useTimeRemaining = !useTimeRemaining
    updatePlaybackText(psc.positionSec, force = true)
    updatePlaybackDuration(psc.duration)
}
