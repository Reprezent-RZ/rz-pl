package app.mpvnova.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.View
import android.widget.FrameLayout
import java.nio.ByteBuffer

/**
 * Experimental direct-video subtitle layer. Native mpv renders both libass
 * and bitmap tracks from the active demuxer. No second stream is opened.
 * Sample only on the activity thread (same lifetime as the existing JNI calls)
 * and transfer a cropped bitmap only when mpv reports a change.
 */
internal class RzSubtitleOverlay(private val activity: MPVActivity) {
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var layer: SubtitleLayer? = null
    private var viewport: RzSubtitleViewport? = null
    private var lastId = -1L
    private var loggedFrame = false
    private var loggedUnavailable = false
    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            if (activity.activityIsDestroying || activity.isFinishing ||
                !activity.activityIsForeground || activity.playbackSession.playbackEnded ||
                !activity.playbackSession.initialFileLoadApplied ||
                mpvGetPropertyString("current-vo") != "mediacodec_embed") {
                stop()
                return
            }
            if (mpvGetPropertyBoolean("seeking") == true || !activity.skipSegments.playbackReady) {
                clear()
            } else {
                sample()
            }
            if (running) handler.postDelayed(this, 125L)
        }
    }

    fun refresh(vo: String) {
        if (vo != "mediacodec_embed" || !activity.activityIsForeground || activity.activityIsDestroying) {
            stop()
            return
        }
        if (layer == null) {
            val parent = activity.player.parent as? FrameLayout ?: return
            val view = SubtitleLayer()
            parent.addView(view, parent.indexOfChild(activity.player) + 1,
                FrameLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT))
            layer = view
        }
        if (!running) {
            running = true
            loggedFrame = false
            loggedUnavailable = false
            Log.i(TAG, "direct subtitle overlay started")
            handler.post(tick)
        }
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
        clear()
    }

    private fun clear() {
        viewport = null
        lastId = -1L
        layer?.setFrame(null, null, null)
    }

    private fun sample() {
        val player = activity.player
        val current = rzSubtitleViewport(player.width, player.height, player.scaleX, player.scaleY)
            ?: return
        if (viewport != current) {
            clear()
            viewport = current
        }
        val value = mpvGetPropertyString(current.property(lastId))
        if (value == null) {
            clear()
            if (!loggedUnavailable) {
                loggedUnavailable = true
                Log.w(TAG, "native subtitle overlay not available yet")
            }
            return
        }
        if (value == "same") return
        val frame = parseRzSubtitleFrame(value, current) ?: run {
            clear()
            return
        }
        if (frame.isClear) {
            lastId = frame.id
            layer?.setFrame(null, null, null)
            return
        }
        try {
            val pixels = Base64.decode(frame.pixels, Base64.NO_WRAP)
            if (pixels.size != frame.w * frame.h * 4) {
                clear()
                return
            }
            val bitmap = Bitmap.createBitmap(frame.w, frame.h, Bitmap.Config.ARGB_8888)
            bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(pixels))
            lastId = frame.id
            layer?.setFrame(bitmap, frame, current)
            if (!loggedFrame) {
                loggedFrame = true
                Log.i(TAG, "native subtitle bitmap displayed: ${frame.w}x${frame.h}")
            }
        } catch (error: RuntimeException) {
            clear()
            Log.w(TAG, "subtitle bitmap could not be displayed", error)
        }
    }

    private inner class SubtitleLayer : View(activity) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private var bitmap: Bitmap? = null
        private var frame: RzSubtitleFrame? = null
        private var viewport: RzSubtitleViewport? = null
        init {
            isClickable = false
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            setWillNotDraw(false)
        }
        fun setFrame(bitmap: Bitmap?, frame: RzSubtitleFrame?, viewport: RzSubtitleViewport?) {
            if (this.bitmap == null && bitmap == null) return
            this.bitmap = bitmap
            // Do not keep the payload in the view after copying the pixels.
            this.frame = frame?.copy(pixels = "")
            this.viewport = viewport
            invalidate()
        }
        override fun onDraw(canvas: Canvas) {
            val b = bitmap ?: return
            val f = frame ?: return
            val v = viewport ?: return
            val sx = width.toFloat() / v.w
            val sy = height.toFloat() / v.h
            canvas.drawBitmap(b, null,
                RectF(f.x * sx, f.y * sy, (f.x + f.w) * sx, (f.y + f.h) * sy), paint)
        }
    }

    private companion object { const val TAG = "RzSubtitle" }
}
