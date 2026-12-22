package app.mpvnova.player

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import org.json.JSONArray
import java.util.Locale

private data class RzPickerTrack(
    val id: Int,
    val language: String,
    val title: String,
    val format: String = "",
    val forced: Boolean = false,
    val sdh: Boolean = false,
    val channels: String = "",
)

private fun canonicalRzLanguage(raw: String): String {
    val code = raw.trim().lowercase(Locale.ROOT).replace('_', '-')
    if (code.isBlank() || code == "und" || code == "unknown") return ""
    val base = code.substringBefore('-')
    val normalized = when (base) {
        "ces", "cze" -> "cs"
        "slk", "slo" -> "sk"
        "eng" -> "en"
        "deu", "ger" -> "de"
        "fra", "fre" -> "fr"
        "spa" -> "es"
        "ita" -> "it"
        "pol" -> "pl"
        "hun" -> "hu"
        "rus" -> "ru"
        "ukr" -> "uk"
        "jpn" -> "ja"
        "kor" -> "ko"
        "zho", "chi" -> "zh"
        "por" -> "pt"
        "nld", "dut" -> "nl"
        else -> base
    }
    // Preserve region variants where present (e.g. Portuguese Brazil).
    return normalized + code.removePrefix(base)
}

private fun rzCodecLabel(codec: String): String = when (codec.lowercase(Locale.ROOT)) {
    "subrip", "srt" -> "SRT"
    "ass" -> "ASS"
    "ssa" -> "SSA"
    "hdmv_pgs_subtitle", "pgs" -> "PGS"
    "dvd_subtitle", "dvdsub" -> "VobSub"
    "webvtt" -> "WebVTT"
    "eac3" -> "E-AC-3"
    "ac3" -> "AC-3"
    "truehd" -> "TrueHD"
    "dts" -> "DTS"
    "aac" -> "AAC"
    else -> codec.uppercase(Locale.ROOT)
}

private val rzForcedPattern = Regex("\\bforced\\b", RegexOption.IGNORE_CASE)
private val rzSdhPattern = Regex("\\b(SDH|CC|hearing[ -]impaired)\\b", RegexOption.IGNORE_CASE)

private fun MPVActivity.rzTrackSnapshot(type: String): List<RzPickerTrack> {
    val raw = mpvGetPropertyString("track-list")
    val json = raw?.let { runCatching { JSONArray(it) }.getOrNull() }
    // Use the same mpv track IDs as the existing picker. Never infer a language from title.
    val tracks = if (json != null) buildList {
        for (i in 0 until json.length()) {
            val item = json.optJSONObject(i) ?: continue
            if (item.optString("type") != type) continue
            val id = item.optInt("id", -1)
            if (id < 0) continue
            val title = (item.opt("title") as? String).orEmpty().trim()
            val lang = canonicalRzLanguage((item.opt("lang") as? String).orEmpty())
            val codec = rzCodecLabel((item.opt("codec") as? String).orEmpty())
            val channels = (item.opt("demux-channels") as? String)?.takeIf { it.isNotBlank() }
                ?: item.optInt("demux-channel-count", 0).takeIf { it > 0 }?.let { "$it ch" }.orEmpty()
            add(RzPickerTrack(id, lang, title, codec,
                item.optBoolean("forced") || rzForcedPattern.containsMatchIn(title),
                item.optBoolean("hearing-impaired") || rzSdhPattern.containsMatchIn(title),
                if (type == "audio") channels else ""))
        }
    } else listTrackMeta(type).map { track ->
        RzPickerTrack(track.mpvId, canonicalRzLanguage(track.lang), track.title,
            forced = track.forced || rzForcedPattern.containsMatchIn(track.title),
            sdh = rzSdhPattern.containsMatchIn(track.title))
    }
    val actual = if (json != null || tracks.isNotEmpty()) tracks else
        player.tracks[type].orEmpty().filter { it.mpvId >= 0 }.map { RzPickerTrack(it.mpvId, "", it.name) }
    return listOf(RzPickerTrack(-1, "-", getString(R.string.track_off))) + actual.distinctBy { it.id }
}

private fun MPVActivity.rzLanguageLabel(code: String): String {
    if (code == "-") return getString(R.string.track_off)
    if (code.isBlank()) return getString(R.string.rz_track_unknown_language)
    val appLocale = resources.configuration.locales[0]
    val display = Locale.forLanguageTag(code).getDisplayName(appLocale).ifBlank { code.uppercase(Locale.ROOT) }
    return display.replaceFirstChar { if (it.isLowerCase()) it.titlecase(appLocale) else it.toString() }
}

private fun MPVActivity.rzTrackLabel(track: RzPickerTrack, duplicate: Boolean): String {
    if (track.id == -1) return track.title
    val language = rzLanguageLabel(track.language)
    val title = track.title.takeUnless { it.equals(language, true) ||
        it.equals(track.language, true) }?.takeIf { it.isNotBlank() }
    val format = listOfNotNull(
        track.format.takeIf { it.isNotBlank() },
        track.channels.takeIf { it.isNotBlank() },
        "Forced".takeIf { track.forced && !rzForcedPattern.containsMatchIn(title.orEmpty()) },
        "SDH".takeIf { track.sdh && !rzSdhPattern.containsMatchIn(title.orEmpty()) },
    ).distinct().joinToString(" · ")
    val primary = title ?: language
    val suffix = if (duplicate) "  #${track.id}" else ""
    return primary + suffix + if (format.isNotBlank()) "\n$format" else ""
}

private fun MPVActivity.rzDp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

private fun MPVActivity.rzPanelBackground(): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0xE6222D39.toInt(), 0xD90C121A.toInt())).apply {
        cornerRadius = rzDp(20).toFloat()
        setStroke(rzDp(1), 0x35FFFFFF)
    }

private fun MPVActivity.rzPanel(title: String): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = rzPanelBackground()
    setPadding(rzDp(18), rzDp(14), rzDp(18), rzDp(12))
    addView(TextView(context).apply {
        text = title
        textSize = if (isTvUiMode) 23f else 20f
        setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
        setPadding(rzDp(4), 0, rzDp(4), rzDp(12))
    }, LinearLayout.LayoutParams(-1, -2))
}

private fun MPVActivity.rzRowBackground(): StateListDrawable {
    fun shape(color: Int, line: Int = Color.TRANSPARENT) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = rzDp(10).toFloat()
        if (line != Color.TRANSPARENT) setStroke(rzDp(1), line)
    }
    return StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), shape(0xE642596A.toInt(), 0xFFB7DFEE.toInt()))
        addState(intArrayOf(android.R.attr.state_pressed), shape(0xD54C6171.toInt()))
        addState(intArrayOf(android.R.attr.state_selected), shape(0x80405C6D.toInt()))
        addState(intArrayOf(), shape(Color.TRANSPARENT))
    }
}

private fun MPVActivity.rzRow(label: String, selected: Boolean = false): TextView =
    TextView(this).apply {
        id = View.generateViewId()
        text = label
        textSize = if (isTvUiMode) 17f else 15f
        gravity = Gravity.CENTER_VERTICAL
        minHeight = rzDp(if (isTvUiMode) 48 else 46)
        setTextColor(Color.WHITE)
        setPadding(rzDp(12), rzDp(8), rzDp(12), rzDp(8))
        isFocusable = true
        isClickable = true
        isSelected = selected
        background = rzRowBackground()
    }

private fun MPVActivity.rzColumn(): Pair<ScrollView, LinearLayout> {
    val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    return ScrollView(this).apply {
        isFillViewport = true
        isFocusable = false
        addView(rows, android.widget.FrameLayout.LayoutParams(-1, -2))
    } to rows
}

private fun MPVActivity.rzAddRow(parent: LinearLayout, view: TextView) {
    parent.addView(view, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = rzDp(4) })
}

// A two-pane picker: Left = language, Right = actual track. Focus alone never switches a track.
// Touch presses and D-pad OK use the same path.
internal fun MPVActivity.openRzTrackPicker(type: String) {
    val isSubtitle = type == "sub"
    val selectedId = if (isSubtitle) player.sid else player.aid
    val generation = playbackSession.fileReplacementGeneration
    val groups = rzTrackSnapshot(type).groupBy { it.language }.entries.toList()
    val restore = keepPlaybackForDialog()
    val root = rzPanel(getString(if (isSubtitle) R.string.dialog_title_subs else R.string.dialog_title_audio))
    val columns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val (leftScroll, left) = rzColumn()
    val (rightScroll, right) = rzColumn()
    columns.addView(leftScroll, LinearLayout.LayoutParams(0, -1, 0.45f))
    columns.addView(View(this).apply { setBackgroundColor(0x32FFFFFF) },
        LinearLayout.LayoutParams(rzDp(1), -1).apply { marginStart = rzDp(5); marginEnd = rzDp(5) })
    columns.addView(rightScroll, LinearLayout.LayoutParams(0, -1, 0.55f))
    root.addView(columns, LinearLayout.LayoutParams(-1, 0, 1f))

    lateinit var dialog: AlertDialog
    var childAction: (() -> Unit)? = null
    var picked = false
    val languageRows = mutableListOf<TextView>()
    val trackRows = mutableListOf<TextView>()
    var active = -1
    val footer = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, rzDp(8), 0, 0)
    }
    root.addView(footer, LinearLayout.LayoutParams(-1, -2))
    val footerRows = mutableListOf<TextView>()

    fun select(id: Int) {
        if (playbackSession.fileReplacementGeneration != generation ||
            playbackSession.playbackEnded ||
            !MpvRuntimeOwnership.isOwnedBy(player)) {
            dialog.dismiss()
            return
        }
        // Reject stale IDs if an external track changed while the dialog was open.
        if (id != -1 && rzTrackSnapshot(type).none { it.id == id }) {
            dialog.dismiss()
            return
        }
        selectTrackForFile(type, id)
        saveUserTrackPick(type, id)
        picked = true
        overlayChrome.drawerReopenPending = false
        overlayChrome.trackPanelChildTransition = false
        overlayChrome.playerChromeSnapshot = null
        dialog.dismiss()
        hideControls()
        trackSwitchNotification { TrackData(id, type) }
    }

    fun focusTrack() {
        val group = groups.getOrNull(active)?.value.orEmpty()
        val index = group.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
        trackRows.getOrNull(index)?.requestFocus()
    }

    fun renderTracks(index: Int) {
        if (index == active) return
        active = index
        right.removeAllViews()
        trackRows.clear()
        languageRows.forEachIndexed { pos, row -> row.isSelected = pos == index }
        val tracks = groups[index].value
        val labels = tracks.map { rzTrackLabel(it, false) }
        tracks.forEachIndexed { pos, track ->
            val duplicate = labels.count { it == labels[pos] } > 1
            val checked = track.id == selectedId
            val row = rzRow((if (checked) "✓  " else "") + rzTrackLabel(track, duplicate), checked)
            row.setOnClickListener { select(track.id) }
            row.setOnKeyListener { _, key, event ->
                if (event.action != KeyEvent.ACTION_DOWN) false else when (key) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> { languageRows[index].requestFocus(); true }
                    KeyEvent.KEYCODE_DPAD_UP -> { trackRows.getOrNull(pos - 1)?.requestFocus(); true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        (trackRows.getOrNull(pos + 1) ?: footerRows.firstOrNull())?.requestFocus(); true
                    }
                    else -> false
                }
            }
            trackRows += row
            rzAddRow(right, row)
        }
        rightScroll.scrollTo(0, 0)
    }

    groups.forEachIndexed { index, group ->
        val checked = group.value.any { it.id == selectedId }
        val label = rzLanguageLabel(group.key) + if (group.value.size > 1) "  (${group.value.size})" else ""
        val row = rzRow((if (checked) "✓  " else "") + label)
        row.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) renderTracks(index) }
        row.setOnClickListener {
            renderTracks(index)
            if (group.value.size == 1) select(group.value[0].id) else focusTrack()
        }
        row.setOnKeyListener { _, key, event ->
            if (event.action != KeyEvent.ACTION_DOWN) false else when (key) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> { renderTracks(index); focusTrack(); true }
                KeyEvent.KEYCODE_DPAD_UP -> { languageRows.getOrNull(index - 1)?.requestFocus(); true }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    (languageRows.getOrNull(index + 1) ?: footerRows.firstOrNull())?.requestFocus(); true
                }
                else -> false
            }
        }
        languageRows += row
        rzAddRow(left, row)
    }

    fun addFooter(label: String, action: () -> Unit) {
        val row = rzRow(label)
        row.gravity = Gravity.CENTER
        row.setOnClickListener {
            childAction = action
            dialog.dismiss()
        }
        row.setOnKeyListener { _, key, event ->
            if (event.action == KeyEvent.ACTION_DOWN && key == KeyEvent.KEYCODE_DPAD_UP) {
                languageRows.getOrNull(active)?.requestFocus()
                true
            } else false
        }
        footerRows += row
        footer.addView(row, LinearLayout.LayoutParams(0, -2, 1f))
    }
    if (isSubtitle) addFooter(getString(R.string.rz_track_style)) {
        openSubtitleStyleDialog { openRzTrackPicker("sub") }
    }
    addFooter(getString(R.string.advanced_menu_title)) {
        if (isSubtitle) pickSub() else pickAudio()
    }

    val initial = groups.indexOfFirst { group -> group.value.any { it.id == selectedId } }.coerceAtLeast(0)
    dialog = AlertDialog.Builder(this).setView(root).setOnDismissListener {
        restore()
        val next = childAction
        if (next != null) eventUiHandler.post {
            if (!isFinishing && !isDestroyed && !playbackSession.playbackEnded) next()
        } else if (!picked) reopenDrawerIfPending()
    }.create()
    showWidePlayerDialog(dialog, PlayerDialogLayout(widthFraction = 0.86f,
        maxWidthDp = 880f, heightFraction = 0.80f, maxHeightDp = 560f))
    dialog.window?.setDimAmount(0.10f)
    renderTracks(initial)
    root.post { languageRows.getOrNull(initial)?.requestFocus() }
}

internal fun MPVActivity.openRzMoreMenu() {
    val restore = keepPlaybackForDialog()
    val root = rzPanel(getString(R.string.rz_more_controls))
    val (scroll, rows) = rzColumn()
    root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
    lateinit var dialog: AlertDialog
    var action: (() -> Unit)? = null
    fun item(label: String, next: () -> Unit) {
        rzAddRow(rows, rzRow(label).apply {
            setOnClickListener { action = next; dialog.dismiss() }
        })
    }
    if (!useAudioUI) {
        item(getString(R.string.btn_decoder) + "   ·   " + binding.rzBarStatus.text) { pickDecoder() }
        item(getString(R.string.aspect_ratio)) { openAspectMenu {} }
    }
    item(getString(R.string.title_speed_dialog)) { pickSpeed() }
    item(getString(R.string.dialog_title_stats)) { showStatsPickerDialog() }
    item(getString(R.string.action_settings)) { openPlayerDrawer() }
    item(getString(R.string.action_playlist)) { openPlaylistMenu(pauseForDialog()) }
    item(getString(R.string.dialog_title_chapter)) { showChapterPickerDialog() }
    if (isPictureInPictureActionAvailable()) item(getString(R.string.action_pip)) { goIntoPiP() }
    dialog = AlertDialog.Builder(this).setView(root).setOnDismissListener {
        restore()
        action?.let { next ->
            eventUiHandler.post { if (!isFinishing && !isDestroyed && !playbackSession.playbackEnded) next() }
        }
    }.create()
    showWidePlayerDialog(dialog, PlayerDialogLayout(widthFraction = 0.44f,
        maxWidthDp = 460f, heightFraction = 0.76f, maxHeightDp = 490f))
    dialog.window?.setDimAmount(0.08f)
    root.post { rows.getChildAt(0)?.requestFocus() }
}
