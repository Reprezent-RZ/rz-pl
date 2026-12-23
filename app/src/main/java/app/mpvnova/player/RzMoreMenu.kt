package app.mpvnova.player

import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import app.mpvnova.player.databinding.DialogSettingsChoiceBinding

/** A labeled menu of existing playback actions; no change to the playback engine. */
internal fun MPVActivity.openRzMoreMenu() {
    val playerBinding = binding
    val level = rzSettingsLevel(this)
    val video = !useAudioUI && player.vid != -1
    val audio = player.aid != -1
    val subs = video && player.sid != -1
    val density = resources.displayMetrics.density
    val menu = DialogSettingsChoiceBinding.inflate(LayoutInflater.from(this))
    menu.choiceTitle.setText(R.string.rz_glass_more)
    menu.choiceEyebrow.visibility = View.GONE
    menu.choiceMessage.visibility = View.GONE
    menu.choiceCancelBtn.setText(R.string.rz_more_close)
    menu.choiceScroll.maxHeightPx = (resources.displayMetrics.heightPixels * 0.60f).toInt()
    val restore = keepPlaybackForDialog()
    val dialog = AlertDialog.Builder(this).setView(menu.root).setOnDismissListener { restore() }.create()
    fun row(title: Int, icon: Int, detail: CharSequence? = null, action: () -> Unit) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_setting_option_item, menu.choiceRows, false)
        val label = view.findViewById<TextView>(R.id.optionTitleText)
        label.setText(title)
        label.maxLines = 2
        label.ellipsize = null
        val drawable = androidx.appcompat.content.res.AppCompatResources.getDrawable(this, icon)?.mutate()
        drawable?.setBounds(0, 0, (22 * density).toInt(), (22 * density).toInt())
        drawable?.setTint(label.currentTextColor)
        label.setCompoundDrawablesRelative(drawable, null, null, null)
        label.compoundDrawablePadding = (12 * density).toInt()
        view.findViewById<TextView>(R.id.optionDetailText).apply {
            text = detail
            visibility = if (detail.isNullOrBlank()) View.GONE else View.VISIBLE
        }
        view.findViewById<ImageView>(R.id.optionCheck).visibility = View.GONE
        view.isFocusable = true
        view.isClickable = true
        view.setOnClickListener {
            dialog.dismiss()
            eventUiHandler.post { if (!isFinishing && !isDestroyed) action() }
        }
        menu.choiceRows.addView(view)
    }
    row(R.string.btn_play_speed, R.drawable.ic_rz_minimal_speed, formatRzSpeed(psc.speed.toDouble())) { pickSpeed() }
    if (audio && video) row(R.string.audio_delay, R.drawable.ic_rz_minimal_audio) { showAudioDelayPicker(pauseForDialog()) }
    if (subs) row(R.string.sub_delay, R.drawable.ic_rz_minimal_subs) { showSubDelayPicker(keepPlaybackForDialog()) }
    if (playbackSession.cachedChapters.isNotEmpty())
        row(R.string.chapter_button, R.drawable.ic_next_chapter_24dp) { showChapterPickerDialog() }
    if (psc.playlistCount > 1)
        row(R.string.action_playlist, R.drawable.ic_rz_minimal_files) { openPlaylistMenu(pauseForDialog()) }
    if (isPictureInPictureActionAvailable())
        row(R.string.action_pip, R.drawable.ic_picture_in_picture_24dp) { goIntoPiP() }
    if (level != RzSettingsLevel.BASIC) {
        if (video) {
            row(R.string.video_filter_presets_title, R.drawable.ic_filter_alt_24dp) { pickVideoFilterPreset() }
            row(R.string.vertical_scale, R.drawable.ic_height_24dp) { showVerticalScaleDialog() }
        }
        if (subs) row(R.string.subtitle_adjust, R.drawable.ic_sub_adjust_24dp) { showSubtitleAdjustDialog() }
        if (audio && !useAudioUI) {
            row(R.string.btn_voice_boost, R.drawable.ic_voice_boost_24dp, currentVoiceBoostState().label) { playerBinding.voiceBoostBtn.performClick() }
            row(R.string.btn_volume_boost, R.drawable.ic_volume_boost_24dp, currentVolumeBoostState().label) { playerBinding.volumeBoostBtn.performClick() }
            row(R.string.btn_night_mode, R.drawable.ic_night_mode_24dp, currentNightModeState().label) { playerBinding.nightModeBtn.performClick() }
        }
    }
    if (level == RzSettingsLevel.ADVANCED) {
        if (video) row(R.string.shader_manager_title, R.drawable.ic_shaders_24dp) { openShaderManagerPanel() }
        row(R.string.toggle_stats, R.drawable.round_code_24) { showStatsPickerDialog() }
    }
    row(R.string.rz_more_settings, R.drawable.ic_rz_minimal_gear) { openPlayerDrawer() }
    menu.choiceCancelBtn.setOnClickListener { dialog.dismiss() }
    showWidePlayerDialog(dialog, PlayerDialogLayout(
        widthFraction = 0.60f, maxWidthDp = 560f,
        gravity = Gravity.END or Gravity.CENTER_VERTICAL,
    ))
    menu.choiceRows.getChildAt(0)?.requestFocus()
}
