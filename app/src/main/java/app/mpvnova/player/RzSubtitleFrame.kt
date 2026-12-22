package app.mpvnova.player

import kotlin.math.roundToInt

/** Bounded test viewport, with letterbox/pillarbox margins matching the direct video surface. */
internal data class RzSubtitleViewport(val w: Int, val h: Int, val mx: Int, val my: Int) {
    fun property(lastId: Long) = "rz-subtitle-frame/${w}x${h},$mx,$my,$lastId"
}

internal fun rzSubtitleViewport(w: Int, h: Int, scaleX: Float, scaleY: Float): RzSubtitleViewport? {
    if (w < 16 || h < 16 || !scaleX.isFinite() || !scaleY.isFinite() || scaleX <= 0f || scaleY <= 0f)
        return null
    val factor = minOf(1.0, 1280.0 / maxOf(w, h), 720.0 / minOf(w, h))
    val rw = (w * factor).toInt().coerceAtLeast(16)
    val rh = (h * factor).toInt().coerceAtLeast(16)
    if (rw * rh > 1280 * 720) return null
    val mx = ((1f - scaleX) * rw / 2f).roundToInt().coerceIn(-2 * rw, rw / 2 - 1)
    val my = ((1f - scaleY) * rh / 2f).roundToInt().coerceIn(-2 * rh, rh / 2 - 1)
    return RzSubtitleViewport(rw, rh, mx, my)
}

internal data class RzSubtitleFrame(
    val id: Long, val x: Int, val y: Int, val w: Int, val h: Int, val pixels: String,
) {
    val isClear get() = w == 0 && h == 0
}

internal fun parseRzSubtitleFrame(value: String, viewport: RzSubtitleViewport): RzSubtitleFrame? {
    val parts = value.split(':', limit = 6)
    if (parts.size != 6) return null
    val id = parts[0].toLongOrNull() ?: return null
    val x = parts[1].toIntOrNull() ?: return null
    val y = parts[2].toIntOrNull() ?: return null
    val w = parts[3].toIntOrNull() ?: return null
    val h = parts[4].toIntOrNull() ?: return null
    if (id < 0 || x !in 0..viewport.w || y !in 0..viewport.h ||
        w !in 0..(viewport.w - x) || h !in 0..(viewport.h - y)) return null
    val payload = parts[5]
    if (w == 0 || h == 0) {
        if (w != 0 || h != 0 || payload.isNotEmpty()) return null
    } else if (payload.length != ((w * h * 4 + 2) / 3) * 4) {
        return null
    }
    return RzSubtitleFrame(id, x, y, w, h, payload)
}
