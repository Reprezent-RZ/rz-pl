package app.mpvnova.player

import android.view.View

// The regular playback bar always has a single, predictable page.
// The remaining actions are reachable from the More panel and its Settings drawer.
internal fun MPVActivity.applyRzControlPage() {
    val group = binding.controlsButtonGroup
    val order = buildList<View> {
        add(binding.rzRewindBtn)
        add(binding.playBtn)
        add(binding.rzForwardBtn)
        add(binding.cycleAudioBtn)
        if (!useAudioUI) {
            add(binding.cycleSubsBtn)
            add(binding.rzAspectBtn)
        }
        add(binding.rzMoreBtn)
    }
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
    }
    binding.rzMoreBtn.setImageResource(R.drawable.ic_rz_more)
    binding.topControls.visibility = View.GONE
}

internal fun MPVActivity.toggleRzControlPage() = openRzMoreMenu()
