package app.mpvnova.player

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.text.TextUtils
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
        intArrayOf(0xD91F1C1B.toInt(), 0xD9121316.toInt())).apply {
        cornerRadius = rzDp(14).toFloat()
        setStroke(rzDp(1), 0x35FFFFFF)
    }

private fun MPVActivity.rzPanel(title: String): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = rzPanelBackground()
    setPadding(rzDp(12), rzDp(9), rzDp(12), rzDp(9))
    addView(TextView(context).apply {
        text = title
        textSize = if (isTvUiMode) 22f else 17f
        setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
        setPadding(rzDp(4), 0, rzDp(4), rzDp(5))
    }, LinearLayout.LayoutParams(-1, -2))
}

internal fun MPVActivity.rzControlBackground(): StateListDrawable {
    fun shape(color: Int, line: Int = Color.TRANSPARENT) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = rzDp(10).toFloat()
        if (line != Color.TRANSPARENT) setStroke(rzDp(1), line)
    }
    return StateListDrawable().apply {
        val focusColor = 0x704D2E12
        val edge = 0xFFFFA74D.toInt()
        addState(intArrayOf(android.R.attr.state_focused), shape(focusColor, edge))
        addState(intArrayOf(android.R.attr.state_pressed), shape(focusColor, edge))
        addState(intArrayOf(android.R.attr.state_activated), shape(focusColor, edge))
        addState(intArrayOf(android.R.attr.state_selected), shape(0x553F2918))
        addState(intArrayOf(), shape(Color.TRANSPARENT))
    }
}

private fun MPVActivity.rzRow(label: String, selected: Boolean = false): TextView =
    TextView(this).apply {
        id = View.generateViewId()
        text = label
        textSize = if (isTvUiMode) 17f else 14f
        gravity = Gravity.CENTER_VERTICAL
        minHeight = rzDp(if (isTvUiMode) 50 else 42)
        setTextColor(if (selected) 0xFFFFB46B.toInt() else Color.WHITE)
        setPadding(rzDp(8), rzDp(5), rzDp(8), rzDp(5))
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        isFocusable = true
        isClickable = true
        isSelected = selected
        background = rzControlBackground()
    }

private fun MPVActivity.rzColumn(): Pair<ScrollView, LinearLayout> {
    val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    return ScrollView(this).apply {
        isFillViewport = false
        isFocusable = false
        addView(rows, android.widget.FrameLayout.LayoutParams(-1, -2))
    } to rows
}

private fun MPVActivity.rzAddRow(parent: LinearLayout, view: TextView) {
    parent.addView(view, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = rzDp(2) })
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
    root.addView(columns, LinearLayout.LayoutParams(-1, rzDp(90)))
    val rowHeight = if (isTvUiMode) 58 else 48
    val maxColumnHeight = minOf(rzDp(300),
        (resources.configuration.screenHeightDp * resources.displayMetrics.density * 0.55f).toInt()
            .coerceAtLeast(rzDp(86)))

    lateinit var dialog: AlertDialog
    var childAction: (() -> Unit)? = null
    var picked = false
    val languageRows = mutableListOf<TextView>()
    val trackRows = mutableListOf<TextView>()
    var active = -1
    val footer = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, rzDp(2), 0, 0)
    }
    if (isSubtitle) root.addView(footer, LinearLayout.LayoutParams(-1, -2))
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
        // Size the dialog by its content, capped to the available screen height.
        val desired = minOf(maxColumnHeight, rzDp(maxOf(groups.size, tracks.size) * rowHeight))
        val params = columns.layoutParams
        if (params.height != desired) {
            params.height = desired
            columns.layoutParams = params
        }
        rightScroll.scrollTo(0, 0)
    }

    groups.forEachIndexed { index, group ->
        val checked = group.value.any { it.id == selectedId }
        val label = rzLanguageLabel(group.key) + if (group.value.size > 1) "  (${group.value.size})" else ""
        val row = rzRow((if (checked) "✓  " else "") + label, checked)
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
    // Detailed filters, sync and external files remain accessible in the settings drawer.

    val initial = groups.indexOfFirst { group -> group.value.any { it.id == selectedId } }.coerceAtLeast(0)
    dialog = AlertDialog.Builder(this).setView(root).setOnDismissListener {
        restore()
        val next = childAction
        if (next != null) eventUiHandler.post {
            if (!isFinishing && !isDestroyed && !playbackSession.playbackEnded) next()
        } else if (!picked) reopenDrawerIfPending()
    }.create()
    renderTracks(initial)
    showWidePlayerDialog(dialog, PlayerDialogLayout(widthFraction = 0.60f, maxWidthDp = 660f))
    resizeCompactRzDialog(dialog, tracks = true)
    root.post { languageRows.getOrNull(initial)?.requestFocus() }
}

internal fun MPVActivity.openRzMoreMenu() {
    val restore = keepPlaybackForDialog()
    val root = rzPanel(getString(R.string.rz_more_controls))
    val (scroll, rows) = rzColumn()
    root.addView(scroll, LinearLayout.LayoutParams(-1, -2))
    lateinit var dialog: AlertDialog
    var action: (() -> Unit)? = null
    fun item(label: String, next: () -> Unit) {
        rzAddRow(rows, rzRow(label).apply {
            setOnClickListener { action = next; dialog.dismiss() }
        })
    }
    item(getString(R.string.btn_decoder) + "   ·   " + binding.rzBarStatus.text) { pickDecoder() }
    item(getString(R.string.aspect_ratio)) { openAspectMenu {} }
    item(getString(R.string.title_speed_dialog)) { pickSpeed() }
    item(getString(R.string.action_settings)) { openPlayerDrawer() }
    item(getString(R.string.rz_more_info)) { showStatsPickerDialog() }
    if (rzSettingsLevel(this) != RzSettingsLevel.BASIC && isPictureInPictureActionAvailable())
        item(getString(R.string.action_pip)) { goIntoPiP() }
    val maxHeight = (resources.configuration.screenHeightDp * resources.displayMetrics.density * 0.64f).toInt()
        .coerceAtLeast(rzDp(100))
    scroll.layoutParams.height = minOf(rzDp(rows.childCount * (if (isTvUiMode) 52 else 44)), maxHeight)

    dialog = AlertDialog.Builder(this).setView(root).setOnDismissListener {
        restore()
        action?.let { next ->
            eventUiHandler.post { if (!isFinishing && !isDestroyed && !playbackSession.playbackEnded) next() }
        }
    }.create()
    showWidePlayerDialog(dialog, PlayerDialogLayout(widthFraction = 0.34f, maxWidthDp = 400f))
    resizeCompactRzDialog(dialog, tracks = false)
    root.post { rows.getChildAt(0)?.requestFocus() }
}

private fun MPVActivity.resizeCompactRzDialog(dialog: AlertDialog, tracks: Boolean) {
    val dm = resources.displayMetrics
    val width = (resources.configuration.screenWidthDp * dm.density).toInt().coerceAtLeast(1)
    val available = (width - rzDp(16)).coerceAtLeast(1)
    val max = rzDp(if (tracks) (if (isTvUiMode) 660 else 490) else (if (isTvUiMode) 390 else 290))
    val target = if (isTvUiMode) (width * (if (tracks) 0.60f else 0.34f)).toInt()
        else maxOf(rzDp(if (tracks) 310 else 220), (width * (if (tracks) 0.60f else 0.38f)).toInt())
    dialog.window?.apply {
        setLayout(minOf(target, max, available), WindowManager.LayoutParams.WRAP_CONTENT)
        setDimAmount(0.07f)
    }
}
