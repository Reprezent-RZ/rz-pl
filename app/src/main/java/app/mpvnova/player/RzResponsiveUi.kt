package app.mpvnova.player

import android.content.Context
import android.content.res.Configuration
import android.view.View
import android.widget.LinearLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView

internal fun Context.rzIsTv(): Boolean =
    (resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION

internal fun Context.rzDialogWidth(tvWidth: Int, maxWidth: Int): Int {
    if (rzIsTv()) return minOf(tvWidth, maxWidth)
    val metrics = resources.displayMetrics
    val available = (resources.configuration.screenWidthDp * metrics.density).toInt()
        .takeIf { it > 0 } ?: metrics.widthPixels
    return minOf((available - 24 * metrics.density).toInt().coerceAtLeast(1), maxWidth.coerceAtLeast((360 * metrics.density).toInt()))
}

internal fun Context.rzScrollableDialog(root: View): View {
    if (rzIsTv()) return root
    return ScrollView(this).apply {
        isFillViewport = false
        background = root.background
        root.background = null
        addView(root, android.widget.FrameLayout.LayoutParams(-1, -2))
    }
}

internal fun MPVActivity.rzAdaptTouchControls() {
    if (isTvUiMode) return
    val group = binding.controlsButtonGroup
    val row = group.parent as? LinearLayout ?: return
    val index = row.indexOfChild(group)
    val params = group.layoutParams
    row.removeView(group)
    val scroll = HorizontalScrollView(this).apply {
        isFillViewport = true
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        addView(group, android.widget.FrameLayout.LayoutParams(-2, -2))
    }
    row.addView(scroll, index, params)
}
