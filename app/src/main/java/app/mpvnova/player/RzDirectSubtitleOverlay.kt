package app.mpvnova.player

import android.graphics.Color
import android.graphics.Typeface
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * MediaCodec embedded output bypasses MPV's subtitle compositor. Read the
 * currently active text cue from MPV (so timing, delay and seeking remain in MPV)
 * and draw it on the Android UI, not on the video SurfaceView.
 * Bitmap subtitles and ASS drawings/positioning are intentionally not emulated.
 */
internal class RzDirectSubtitleOverlay(private val activity: MPVActivity) {
    private var layer: FrameLayout? = null
    private var primary: CueView? = null
    private var secondary: CueView? = null
    private var running = false
    private var reportedCue = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running || !canRender()) {
                stop()
                return
            }
            val host = layer
            if (host != null && host.width > 0 && host.height > 0) {
                val sub = if (activity.player.sid > 0 &&
                    mpvGetPropertyString("sub-visibility") != "no")
                    mpvGetPropertyString("sub-text").orEmpty() else ""
                val second = if (activity.player.secondarySid > 0)
                    mpvGetPropertyString("secondary-sub-text").orEmpty() else ""
                if (!reportedCue && (sub.isNotBlank() || second.isNotBlank())) {
                    reportedCue = true
                    Log.i("RzSubtitle", "Direct subtitle text available")
                }
                render(primary, sub, host, secondaryTrack = false)
                render(secondary, second, host, secondaryTrack = true)
            }
            activity.eventUiHandler.postDelayed(this, 125L)
        }
    }

    private fun canRender(): Boolean =
        activity.isBindingInitialized &&
            activity.activityIsForeground && !activity.activityIsDestroying &&
            activity.playbackSession.initialFileLoadApplied && activity.rzAspectPlaybackReady &&
            !activity.playbackSession.playbackEnded

    // Called on the main thread on first frame, on VO changes and on resume.
    fun refresh() {
        if (!canRender() || mpvGetPropertyString("current-vo") != "mediacodec_embed") {
            stop()
            return
        }
        if (running) return
        if (!ensureView()) return
        running = true
        reportedCue = false
        Log.i("RzSubtitle", "Direct Android subtitle overlay started")
        activity.eventUiHandler.removeCallbacks(tick)
        activity.eventUiHandler.post(tick)
    }

    fun stop() {
        activity.eventUiHandler.removeCallbacks(tick)
        running = false
        primary?.clearCue()
        secondary?.clearCue()
    }

    private fun ensureView(): Boolean {
        if (layer != null) return true
        val root = activity.binding.root as? FrameLayout ?: return false
        val videoIndex = root.indexOfChild(activity.player)
        if (videoIndex < 0) return false
        val host = FrameLayout(activity).apply {
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val params = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        )
        // Below loading/privacy covers and transport controls, above video.
        root.addView(host, videoIndex + 1, params)
        primary = CueView(activity).also { addCue(host, it) }
        secondary = CueView(activity).also { addCue(host, it) }
        layer = host
        return true
    }

    private fun addCue(host: FrameLayout, cue: CueView) {
        host.addView(cue.view, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ))
    }

    private data class Appearance(
        val textSize: Float, val color: Int, val shadowRadius: Float,
        val shadowColor: Int, val background: Int, val family: String,
        val typefaceStyle: Int, val gravity: Int, val sidePadding: Int
    )

    private class CueView(activity: MPVActivity) {
        val view = TextView(activity).apply {
            visibility = View.GONE
            isClickable = false
            isFocusable = false
            includeFontPadding = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setLineSpacing(0f, 1f)
        }
        var previous: Appearance? = null
        fun clearCue() {
            if (view.visibility != View.GONE) view.visibility = View.GONE
            if (view.text.isNotEmpty()) view.text = ""
        }
    }

    private fun color(rgb: Int, percent: Int): Int =
        (((percent.coerceIn(0, 100) * 255f / 100f).roundToInt()) shl 24) or (rgb and 0xffffff)

    private fun render(cue: CueView?, text: String, host: FrameLayout, secondaryTrack: Boolean) {
        if (cue == null) return
        if (text.isBlank()) {
            cue.clearCue()
            return
        }
        val state = activity.subtitleState
        val custom = state.isCustomStyleActive
        val base = if (custom) state.subStyleExtras.fontSize?.toFloat() ?: 55f else 55f
        val scale = SUB_SCALE_STEPS.getOrNull(state.subScaleLevel)?.toFloat() ?: 1f
        val ratio = host.height / 720f
        val fontPixels = (base * scale * ratio).coerceIn(12f, host.height.coerceAtLeast(72) / 6f)
        val chosenText = SUBTITLE_COLOR_OPTIONS[state.subStyleTextColorIndex].rgb
        val textOpacity = SUBTITLE_OPACITY_PERCENT_STEPS[state.subStyleTextOpacityIndex]
        val bg = if (custom) color(SUBTITLE_COLOR_OPTIONS[state.subStyleBgColorIndex].rgb,
            SUBTITLE_OPACITY_PERCENT_STEPS[state.subStyleBgOpacityIndex]) else Color.TRANSPARENT
        val edgeColor = if (custom) color(SUBTITLE_COLOR_OPTIONS[state.subStyleBorderColorIndex].rgb,
            state.subStyleExtras.outlineOpacity) else Color.BLACK
        val edge = if (custom && state.subStyleEdge == SubtitleEdgeStyle.NONE) 0f else
            (if (custom) SUBTITLE_BORDER_SIZE_STEPS[state.subStyleBorderSizeIndex].toFloat() else 3f) * ratio
        val align = if (custom) when (state.subStyleExtras.alignment.mpvValue) {
            "left" -> Gravity.LEFT
            "right" -> Gravity.RIGHT
            else -> Gravity.CENTER_HORIZONTAL
        } else Gravity.CENTER_HORIZONTAL
        val family = if (custom) state.subStyleFontFamily.ifBlank { "sans-serif" } else "sans-serif"
        val style = (if (custom && state.subStyleBold) Typeface.BOLD else Typeface.NORMAL) or
            (if (custom && state.subStyleItalic) Typeface.ITALIC else Typeface.NORMAL)
        val margin = if (custom) (state.subStyleExtras.sideMargin ?: 28) * ratio else 28f * ratio
        val widthPercent = SUB_WIDTH_STEPS.getOrNull(state.subWidthLevel)?.coerceIn(10, 100) ?: 100
        val widthPadding = host.width * (100 - widthPercent) / 200
        val appearance = Appearance(fontPixels,
            if (custom) color(chosenText, textOpacity) else Color.WHITE,
            edge.coerceAtLeast(0f), edgeColor, bg, family, style, align or Gravity.CENTER_VERTICAL,
            maxOf(widthPadding, margin.roundToInt()).coerceIn(0, host.width * 45 / 100))
        val view = cue.view
        var needsMeasure = false
        if (appearance != cue.previous) {
            cue.previous = appearance
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX, appearance.textSize)
            view.setTextColor(appearance.color)
            view.typeface = Typeface.create(appearance.family, appearance.typefaceStyle)
            view.gravity = appearance.gravity
            view.setShadowLayer(appearance.shadowRadius, 0f, 0f, appearance.shadowColor)
            view.setBackgroundColor(appearance.background)
            view.setPadding(appearance.sidePadding, 0, appearance.sidePadding, 0)
            needsMeasure = true
        }
        if (view.text.toString() != text) {
            view.text = text
            needsMeasure = true
        }
        if (view.visibility != View.VISIBLE) {
            view.visibility = View.VISIBLE
            needsMeasure = true
        }
        if (needsMeasure || view.measuredWidth != host.width || view.isLayoutRequested) {
            view.measure(
                View.MeasureSpec.makeMeasureSpec(host.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(host.height, View.MeasureSpec.AT_MOST)
            )
        }
        val position = if (secondaryTrack) SUB_POSITION_STEPS[state.secondaryPosLevel]
            else SUB_POSITION_STEPS[state.subPosLevel] - state.subtitleControlsOffsetPercent
        val verticalMargin = (host.height * 0.035f).coerceAtMost(host.height / 4f)
        val travel = (host.height - view.measuredHeight - verticalMargin * 2f).coerceAtLeast(0f)
        val y = verticalMargin + travel * position.coerceIn(0, 100) / 100f
        if (view.translationY != y) view.translationY = y
    }
}
