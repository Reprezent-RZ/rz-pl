package app.mpvnova.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AttributeSet
import android.util.Log
import android.view.View
import androidx.preference.PreferenceManager
import kotlin.math.roundToInt

/** Text-only fallback for direct video, using the active mpv subtitle track and clock.
 * No native changes, additional decoder, file download or SurfaceView operations. */
internal class RzDirectSubtitles(private val activity: MPVActivity) {
    private var running = false
    private var lastText = ""
    private var styleDirty = true
    private var loggedText = false
    private val handler get() = activity.eventUiHandler
    private val view get() = activity.binding.rzDirectSubtitleView

    private val tick = object : Runnable {
        override fun run() {
            if (!running || !canRun()) {
                stop()
                return
            }
            // sub-text is plain text from the active libmpv track, including its delay.
            val text = if (mpvGetPropertyBoolean("seeking") == true ||
                mpvGetPropertyBoolean("sub-visibility") == false
            ) "" else mpvGetPropertyString("sub-text").orEmpty().take(4000)
                .filter { it >= ' ' || it == '\n' || it == '\t' }.trim()
            if (text != lastText || styleDirty) {
                lastText = text
                if (text.isEmpty()) {
                    view.clear()
                } else {
                    view.render(text, readStyle())
                    if (!loggedText) {
                        loggedText = true
                        Log.i(TAG, "direct text subtitles displayed")
                    }
                }
                styleDirty = false
            }
            if (running) handler.postDelayed(this, 160L)
        }
    }

    private fun canRun(): Boolean =
        !activity.activityIsDestroying && activity.activityIsForeground &&
            !activity.isFinishing && !activity.playbackSession.playbackEnded &&
            activity.playbackSession.initialFileLoadApplied &&
            activity.skipSegments.playbackReady &&
            MpvRuntimeOwnership.isOwnedBy(activity.player) &&
            PreferenceManager.getDefaultSharedPreferences(activity).getBoolean("rz_direct_text_subtitles", true) &&
            mpvGetPropertyString("current-vo") == "mediacodec_embed" &&
            activity.player.sid != -1

    fun refresh() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { refresh() }
            return
        }
        if (!canRun()) {
            stop()
            return
        }
        if (running) {
            styleDirty = true
            return
        }
        running = true
        styleDirty = true
        loggedText = false
        handler.post(tick)
        Log.i(TAG, "direct text subtitle fallback active")
    }

    fun invalidateStyle() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { invalidateStyle() }
            return
        }
        styleDirty = true
    }

    fun stop() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { stop() }
            return
        }
        running = false
        handler.removeCallbacks(tick)
        lastText = ""
        styleDirty = true
        view.clear()
    }

    private fun readStyle(): RzDirectSubtitleStyle {
        val state = activity.subtitleState
        val custom = state.isCustomStyleActive
        val color = if (custom) subtitleArgb(
            SUBTITLE_COLOR_OPTIONS[state.subStyleTextColorIndex].rgb,
            SUBTITLE_OPACITY_PERCENT_STEPS[state.subStyleTextOpacityIndex]
        ) else parseColor(mpvGetPropertyString("sub-color"), Color.WHITE)
        val border = if (custom) subtitleArgb(
            SUBTITLE_COLOR_OPTIONS[state.subStyleBorderColorIndex].rgb, state.subStyleExtras.outlineOpacity
        ) else parseColor(mpvGetPropertyString("sub-border-color"), Color.BLACK)
        val background = if (custom) subtitleArgb(
            SUBTITLE_COLOR_OPTIONS[state.subStyleBgColorIndex].rgb,
            SUBTITLE_OPACITY_PERCENT_STEPS[state.subStyleBgOpacityIndex]
        ) else Color.TRANSPARENT
        return RzDirectSubtitleStyle(
            color = color,
            border = border,
            background = background,
            size = ((mpvGetPropertyDouble("sub-font-size") ?: 38.0) *
                (mpvGetPropertyDouble("sub-scale") ?: SUB_SCALE_STEPS[state.subScaleLevel])).coerceIn(12.0, 130.0).toFloat(),
            position = (mpvGetPropertyInt("sub-pos") ?: SUB_POSITION_STEPS[state.subPosLevel]).coerceIn(0, 100),
            margin = (mpvGetPropertyDouble("sub-margin-y") ?: 34.0).coerceIn(0.0, 120.0).toFloat(),
            outline = if (custom && state.subStyleEdge == SubtitleEdgeStyle.NONE) 0f
                else (mpvGetPropertyDouble("sub-border-size") ?: 2.0).coerceIn(0.0, 8.0).toFloat(),
            family = if (custom) state.subStyleFontFamily else "sans-serif",
            bold = if (custom) state.subStyleBold else mpvGetPropertyBoolean("sub-bold") == true,
            italic = if (custom) state.subStyleItalic else mpvGetPropertyBoolean("sub-italic") == true,
        )
    }

    private fun parseColor(value: String?, fallback: Int): Int =
        runCatching { Color.parseColor(value.orEmpty()) }.getOrDefault(fallback)

    private companion object { const val TAG = "RzDirectSub" }
}

internal data class RzDirectSubtitleStyle(
    val color: Int, val border: Int, val background: Int, val size: Float, val position: Int,
    val margin: Float, val outline: Float, val family: String, val bold: Boolean, val italic: Boolean,
)

/** Static transparent view in the existing player UI. Only invalidates its canvas. */
class RzDirectSubtitleView(context: Context, attrs: AttributeSet) : View(context, attrs) {
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var text = ""
    private var style: RzDirectSubtitleStyle? = null
    private var layout: StaticLayout? = null

    init { setWillNotDraw(false) }

    internal fun render(newText: String, newStyle: RzDirectSubtitleStyle) {
        if (text == newText && style == newStyle) return
        text = newText
        style = newStyle
        // Do not compose a full-screen overlay until text is actually available.
        if (visibility != VISIBLE) visibility = VISIBLE
        rebuild()
        invalidate()
    }

    internal fun clear() {
        if (text.isEmpty() && visibility == GONE) return
        text = ""
        layout = null
        if (visibility != GONE) visibility = GONE
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuild()
    }

    private fun rebuild() {
        val s = style ?: return
        if (text.isEmpty() || width <= 0 || height <= 0) { layout = null; return }
        paint.textSize = (s.size * height / 720f).coerceAtLeast(12f)
        paint.typeface = Typeface.create(s.family, (if (s.bold) Typeface.BOLD else 0) or
            (if (s.italic) Typeface.ITALIC else 0))
        paint.style = Paint.Style.FILL
        paint.color = s.color
        layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, (width * .88f).roundToInt().coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false).build()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = style ?: return
        val l = layout ?: return
        val margin = s.margin * height / 720f
        val bottom = (height - margin - l.height).coerceAtLeast(0f)
        val top = bottom * s.position / 100f
        canvas.save()
        canvas.translate((width - l.width) / 2f, top)
        if (Color.alpha(s.background) != 0) {
            backgroundPaint.color = s.background
            for (i in 0 until l.lineCount) {
                val pad = paint.textSize * .12f
                canvas.drawRect(l.getLineLeft(i) - pad, l.getLineTop(i).toFloat(),
                    l.getLineRight(i) + pad, l.getLineBottom(i).toFloat(), backgroundPaint)
            }
        }
        if (s.outline > 0) {
            paint.strokeJoin = Paint.Join.ROUND
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = s.outline * height / 720f * 2f
            paint.color = s.border
            l.draw(canvas)
        }
        paint.style = Paint.Style.FILL
        paint.color = s.color
        l.draw(canvas)
        canvas.restore()
    }
}
