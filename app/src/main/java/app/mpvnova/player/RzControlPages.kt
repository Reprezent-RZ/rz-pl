package app.mpvnova.player

import android.view.View
import android.widget.LinearLayout

// Fixed seven-button bar. Do not hide video controls based on a transient audio-only event.
internal fun MPVActivity.applyRzControlPage() {
    val group = binding.controlsButtonGroup
    val order = listOf<View>(binding.rzRewindBtn, binding.playBtn, binding.rzForwardBtn,
        binding.cycleAudioBtn, binding.cycleSubsBtn, binding.rzAspectBtn, binding.rzMoreBtn)
    for (i in 0 until group.childCount) {
        val child = group.getChildAt(i)
        child.setVisibilityIfChanged(if (child in order) View.VISIBLE else View.GONE)
    }
    order.forEachIndexed { index, view ->
        if (view.parent === group && group.indexOfChild(view) != index) {
            val params = view.layoutParams
            group.removeView(view)
            group.addView(view, index, params)
        }
        val params = view.layoutParams as LinearLayout.LayoutParams
        if (params.width != 0 || params.weight != 1f) {
            params.width = 0
            params.weight = 1f
            params.marginStart = 0
            params.marginEnd = 0
            view.layoutParams = params
        }
    }
    binding.rzMoreBtn.setImageResource(R.drawable.ic_rz_more)
    binding.topControls.visibility = View.GONE
}

internal fun MPVActivity.toggleRzControlPage() = openRzMoreMenu()
