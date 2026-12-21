package app.mpvnova.player

import android.content.Context
import android.view.LayoutInflater
import androidx.appcompat.app.AlertDialog
import androidx.preference.PreferenceManager
import app.mpvnova.player.preferences.styleAsTvPanel

// Use the very same editor and preference keys without creating a playback session.
internal fun showSubtitleAppearanceSettings(context: Context) {
    val prefs = PreferenceManager.getDefaultSharedPreferences(context)
    val state = PlayerSubtitleState {}
    state.readSubtitleAppearance(prefs.all)
    state.readSubtitleLayout(prefs)
    state.clampFilterLevels()
    val editor = SubtitleStyleDialog(standaloneSettings = true)
    fun save() {
        val changes = prefs.edit()
        state.writeSubtitleAppearance(changes)
        state.writeSubtitleLayout(changes)
        changes.apply()
    }

    editor.stateProvider = { context.subtitleStyleEditorState(state) }
    editor.onAdjust = { control, delta ->
        state.adjustSubtitleEditorControl(control, delta) { context.subtitleFontChoices() }
        save()
        context.subtitleStyleEditorState(state)
    }
    lateinit var dialog: AlertDialog
    editor.onDone = { dialog.dismiss() }
    editor.onReset = {
        AlertDialog.Builder(context)
            .setTitle(R.string.sub_editor_reset)
            .setMessage(R.string.rz_sub_reset_confirm)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.sub_editor_reset) { _, _ ->
                state.resetEditorStyle()
                state.resetFilterLevelsToDefaults()
                state.customSubStyleEnabled = false
                save()
                editor.refresh()
            }.show()
    }

    val metrics = context.resources.displayMetrics
    val availableHeight = context.resources.configuration.screenHeightDp * metrics.density
    val availableWidth = context.resources.configuration.screenWidthDp * metrics.density
    val width = minOf(availableWidth * 0.96f, 860 * metrics.density).toInt()
    val height = minOf(availableHeight * 0.92f, 680 * metrics.density).toInt()
    editor.onPreviewHeightChanged = { it.coerceAtMost((height * 0.28f).toInt()) }
    val view = editor.buildView(LayoutInflater.from(context))
    UiFont.applyToViewTree(view)
    dialog = AlertDialog.Builder(context).setView(view).create()
    dialog.show()
    dialog.styleAsTvPanel()
    dialog.window?.setLayout(width, height)
}
