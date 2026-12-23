package app.mpvnova.player

import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.os.Handler
import android.os.Looper
import app.mpvnova.player.library.LibraryDb
import app.mpvnova.player.library.LibraryPosters
import app.mpvnova.player.library.LibrarySync
import java.util.concurrent.Executors
import java.util.concurrent.Future
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.RecyclerView
import app.mpvnova.player.databinding.ShellPaneRecentBinding
import app.mpvnova.player.preferences.SettingsChoiceItem
import app.mpvnova.player.preferences.showSettingsChoiceDialog
import app.mpvnova.player.preferences.showSettingsConfirmationDialog

internal interface ShellFocusablePane {
    fun focusFirstPaneTarget(): Boolean
    fun onCompactModeChanged(compact: Boolean) = Unit
}

internal class ShellPaneRecentFragment :
    Fragment(R.layout.shell_pane_recent),
    ShellFocusablePane {
    private var _binding: ShellPaneRecentBinding? = null
    private val binding: ShellPaneRecentBinding
        get() = checkNotNull(_binding)

    private lateinit var adapter: RecentHistoryAdapter
    private var items: List<RecentHistoryItem> = emptyList()
    private var isLaunching = false
    private var artwork=emptyMap<String,LibraryDb.RecentArt>()
    private var reloadGeneration=0

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        _binding = ShellPaneRecentBinding.bind(view)
        adapter = RecentHistoryAdapter(
            onPlay = ::handlePlayClick,
            onLongClick = ::showItemMenu,
            onRemove = ::removeItem,
            onLeftFromRow = { (activity as? MainActivity)?.returnFocusToRail() },
            onUpFromFirstRow = { binding.shellRecentEmptyStorageBtn.requestFocus() },
            onRowFocused = { (activity as? MainActivity)?.notifyPaneFocused() },
        )
        binding.shellRecentList.setHasFixedSize(true)
        binding.shellRecentList.itemAnimator = null
        binding.shellRecentList.adapter = adapter
        activity?.findViewById<View>(R.id.settingsScrollbarThumb)?.let { thumb ->
            TvScrollbars.bind(binding.shellRecentList, thumb)
        }
        bindPaneButtons()
        applyCompactPadding((activity as? MainActivity)?.isCompactLayout() == true)
    }

    private fun bindPaneButtons() {
        val focusNotifier = View.OnFocusChangeListener { _, hasFocus ->
            if (hasFocus) (activity as? MainActivity)?.notifyPaneFocused()
        }
        binding.shellRecentClearBtn.onFocusChangeListener = focusNotifier
        binding.shellRecentEmptyStorageBtn.onFocusChangeListener = focusNotifier
        binding.shellRecentEmptyUrlBtn.onFocusChangeListener = focusNotifier

        binding.shellRecentClearBtn.setOnClickListener { confirmClearAll() }
        binding.shellRecentClearBtn.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    (activity as? MainActivity)?.returnFocusToRail()
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    binding.shellRecentEmptyStorageBtn.requestFocus()
                    true
                }
                KeyEvent.KEYCODE_DPAD_UP -> (activity as? MainActivity)?.isCompactLayout() != true
                KeyEvent.KEYCODE_DPAD_RIGHT -> true
                else -> false
            }
        }
        binding.shellRecentEmptyStorageBtn.setOnClickListener {
            (activity as? MainActivity)?.navigateToMainSection(MainSection.STORAGE, enterPane = true)
        }
        binding.shellRecentEmptyStorageBtn.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    (activity as? MainActivity)?.returnFocusToRail()
                    true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (binding.shellRecentClearBtn.isVisible) binding.shellRecentClearBtn.requestFocus()
                    else (activity as? MainActivity)?.isCompactLayout() != true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (items.isNotEmpty()) focusFirstRecentRow(binding.shellRecentList)
                    true
                }
                else -> false
            }
        }
        binding.shellRecentEmptyUrlBtn.setOnClickListener {
            (activity as? MainActivity)?.navigateToMainSection(MainSection.OPEN_URL, enterPane = true)
        }
        binding.shellRecentEmptyUrlBtn.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    binding.shellRecentEmptyStorageBtn.requestFocus()
                    true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (binding.shellRecentClearBtn.isVisible) binding.shellRecentClearBtn.requestFocus()
                    else (activity as? MainActivity)?.isCompactLayout() != true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (items.isNotEmpty()) focusFirstRecentRow(binding.shellRecentList)
                    true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> true
                else -> false
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isLaunching = false
        if (!isHidden) { reloadItems();syncRecent() }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && _binding != null) {
            isLaunching = false
            reloadItems();syncRecent()
        }
    }

    override fun onDestroyView() {
        resetSettingsScrollbarThumb()
        _binding = null
        super.onDestroyView()
    }

    override fun focusFirstPaneTarget(): Boolean {
        val b = _binding ?: return false
        return if (items.isEmpty()) {
            b.shellRecentEmptyStorageBtn.requestFocus()
        } else {
            focusFirstRecentRow(b.shellRecentList)
        }
    }

    override fun onCompactModeChanged(compact: Boolean) {
        applyCompactPadding(compact)
    }

    private fun applyCompactPadding(compact: Boolean) {
        val b = _binding ?: return
        val hPad = (if (compact) COMPACT_H_PAD_DP else FULL_H_PAD_DP).dpToPx(requireContext())
        val topPad = (if (compact) COMPACT_V_PAD_DP else FULL_TOP_PAD_DP).dpToPx(requireContext())
        val botPad = (if (compact) COMPACT_V_PAD_DP else FULL_BOT_PAD_DP).dpToPx(requireContext())
        b.shellRecentRoot.setPadding(hPad, topPad, hPad, botPad)
    }

    private fun syncRecent(){
        val ctx=context?:return
        LibrarySync.request(ctx,true){if(it==LibrarySync.Status.OK&&isAdded&&_binding!=null&&!isHidden)reloadItems()}
    }
    private fun reloadItems() {
        val ctx=context?.applicationContext?:return
        val generation=++reloadGeneration
        RecentHistoryStore.loadAllAsync(ctx){loaded->
            if(!isAdded||_binding==null||generation!=reloadGeneration)return@loadAllAsync
            if(!LibraryDb.enabled(ctx)){items=loaded;artwork=emptyMap();renderItems();return@loadAllAsync}
            recentWorker.execute{
                val result=runCatching{
                    val db=LibraryDb.get(ctx)
                    val combined=(loaded+db.networkRecent()).distinctBy{it.launchTarget}.take(50)
                    val art=db.recentArt(combined.map{it.launchTarget})
                    combined.map{item->val a=art[item.launchTarget];if(a?.position!=null)item.copy(positionMs=a.position,durationMs=a.duration?:item.durationMs)else item} to art
                }.getOrElse{loaded to emptyMap()}
                Handler(Looper.getMainLooper()).post{
                    if(isAdded&&_binding!=null&&generation==reloadGeneration){items=result.first;artwork=result.second;renderItems()}
                }
            }
        }
    }
    private fun renderItems() {
        val b = _binding ?: return
        val count = items.size
        b.shellRecentCount.text = if (count == 1) {
            getString(R.string.shell_recent_count_one, count)
        } else {
            getString(R.string.shell_recent_count_other, count)
        }
        val paneFocused = (activity as? MainActivity)?.isSettingsPaneFocused == true
        if (count == 0) {
            b.shellRecentEmpty.isVisible = true
            if (paneFocused) {
                b.shellRecentEmptyStorageBtn.requestFocus()
            }
            b.shellRecentClearBtn.isVisible = false
            b.shellRecentList.isVisible = false
        } else {
            b.shellRecentClearBtn.isVisible = true
            b.shellRecentList.isVisible = true
            b.shellRecentEmpty.isVisible = false
        }
        adapter.submit(items,artwork)
        if (paneFocused && b.root.findFocus() == null) {
            b.root.post {
                if (isAdded && _binding != null &&
                    (activity as? MainActivity)?.isSettingsPaneFocused == true &&
                    _binding?.root?.findFocus() == null
                ) {
                    focusFirstPaneTarget()
                }
            }
        }
    }

    private fun handlePlayClick(item: RecentHistoryItem, playFromStart: Boolean) {
        if (isLaunching) return
        val host = activity as? MainActivity ?: return
        isLaunching = true
        verifyRecentTargetPlayableAsync(host, item) { playable ->
            if (!isAdded || host.isFinishing || host.isDestroyed) {
                isLaunching = false
                return@verifyRecentTargetPlayableAsync
            }
            if (playable) {
                ShellPlaybackLauncher.launchRecentItem(host, item, playFromStart) { intent ->
                    if(!playFromStart&&artwork[item.launchTarget]?.position!=null&&item.positionMs>0)intent.putExtra("startfrom",item.positionMs)
                    host.launchPlayerIntent(intent)
                }
            } else {
                isLaunching = false
                Toast.makeText(host, R.string.shell_recent_unavailable, Toast.LENGTH_SHORT).show()
                showSettingsConfirmationDialog(
                    title = getString(R.string.shell_recent_remove_unavailable_title),
                    message = getString(R.string.shell_recent_remove_unavailable_message),
                    confirmText = getString(R.string.shell_recent_remove),
                ) {
                    removeItem(item)
                }
            }
        }
    }

    private fun showItemMenu(item: RecentHistoryItem) {
        val options = listOf(
            SettingsChoiceItem(title = getString(R.string.shell_recent_play)) {
                handlePlayClick(item, playFromStart = false)
            },
            SettingsChoiceItem(title = getString(R.string.shell_recent_play_from_start)) {
                handlePlayClick(item, playFromStart = true)
            },
            SettingsChoiceItem(title = getString(R.string.shell_recent_remove_action)) {
                removeItem(item)
            },
        )
        showSettingsChoiceDialog(item.title, options)
    }

    private fun removeItem(item: RecentHistoryItem) {
        val context = context ?: return
        val removedIndex = items.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
        if(LibraryDb.enabled(context))recentWorker.execute{runCatching{LibraryDb.get(context).clearProgress(item.launchTarget)};LibrarySync.request(context,true)}
        RecentHistoryStore.removeAsync(context, item.id) { remaining ->
            if (!isAdded || _binding == null) return@removeAsync
            items = items.filterNot{it.launchTarget==item.launchTarget}
            renderItems()
            if (items.isEmpty()) {
                binding.shellRecentEmptyStorageBtn.requestFocus()
            } else {
                val targetIndex = removedIndex.coerceAtMost(items.lastIndex)
                binding.shellRecentList.post {
                    _binding?.shellRecentList
                        ?.findViewHolderForAdapterPosition(targetIndex)
                        ?.itemView
                        ?.findViewById<View>(R.id.recentRowPrimary)
                        ?.requestFocus()
                }
            }
        }
    }

    private fun confirmClearAll() {
        showSettingsConfirmationDialog(
            title = getString(R.string.shell_recent_clear_title),
            message = getString(R.string.shell_recent_clear_message),
            confirmText = getString(R.string.dialog_clear_all),
        ) {
            val context = context ?: return@showSettingsConfirmationDialog
            if(LibraryDb.enabled(context)){val targets=items.map{it.launchTarget};recentWorker.execute{targets.forEach{LibraryDb.get(context).clearProgress(it)};LibrarySync.request(context,true)}}
            RecentHistoryStore.clearAllAsync(context) {
                if (!isAdded || _binding == null) return@clearAllAsync
                items = emptyList()
                renderItems()
                binding.shellRecentEmptyStorageBtn.requestFocus()
            }
        }
    }

    private fun focusFirstRecentRow(recycler: RecyclerView): Boolean {
        if ((recycler.adapter?.itemCount ?: 0) == 0) return false
        val firstChild = (0 until recycler.childCount)
            .asSequence()
            .map { recycler.getChildAt(it) }
            .firstOrNull { it.isVisible }
        val primary = firstChild?.findViewById<View>(R.id.recentRowPrimary)
        if (primary != null && primary.requestFocus()) return true
        if (recycler.childCount == 0) {
            recycler.post {
                recycler.findViewHolderForAdapterPosition(0)
                    ?.itemView
                    ?.findViewById<View>(R.id.recentRowPrimary)
                    ?.requestFocus()
            }
            return true
        }
        return false
    }

    private class RecentHistoryAdapter(
        private val onPlay: (RecentHistoryItem, Boolean) -> Unit,
        private val onLongClick: (RecentHistoryItem) -> Unit,
        private val onRemove: (RecentHistoryItem) -> Unit,
        private val onLeftFromRow: () -> Unit,
        private val onUpFromFirstRow: () -> Boolean,
        private val onRowFocused: () -> Unit,
    ) : RecyclerView.Adapter<RecentHistoryAdapter.ViewHolder>() {
        private var entries: List<RecentHistoryItem> = emptyList()
        private var art=emptyMap<String,LibraryDb.RecentArt>()

        init {
            setHasStableIds(true)
        }

        fun submit(newEntries: List<RecentHistoryItem>,newArt:Map<String,LibraryDb.RecentArt>) {
            if (entries == newEntries&&art==newArt) return
            entries = newEntries;art=newArt
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = entries.size

        override fun getItemId(position: Int): Long = entries[position].id.hashCode().toLong()

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_recent_history, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(entries[position], position)
        }

        override fun onViewRecycled(holder:ViewHolder){holder.clearPoster();super.onViewRecycled(holder)}

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            private val primary: View = view.findViewById(R.id.recentRowPrimary)
            private val title: TextView = view.findViewById(R.id.recentRowTitle)
            private val subtitle: TextView = view.findViewById(R.id.recentRowSubtitle)
            private val time: TextView = view.findViewById(R.id.recentRowTime)
            private val progress: ProgressBar = view.findViewById(R.id.recentRowProgress)
            private val removeBtn: ImageButton = view.findViewById(R.id.recentRowRemoveBtn)

            private val poster:ImageView=view.findViewById(R.id.recentRowPoster)
            private var future:Future<*>?=null
            fun clearPoster(){future?.cancel(true);poster.tag=null;poster.setImageDrawable(null)}
            fun bind(item: RecentHistoryItem, position: Int) {
                val a=art[item.launchTarget]
                clearPoster()
                future=LibraryPosters.load(itemView.context,a?.poster,poster)
                title.text=a?.title?:item.title
                val episode=if(a?.episode!=null) "S"+(a.season?:1).toString().padStart(2,'0')+"E"+a.episode.toString().padStart(2,'0') else null
                subtitle.text = episode ?: itemView.context.getString(
                    R.string.shell_recent_meta_format,
                    item.sourceLabel,
                    item.containerTag,
                )
                time.text = RecentHistoryStore.formatTimeRange(item.positionMs, item.durationMs)
                val pct = RecentHistoryStore.progressPercent(item.positionMs, item.durationMs)
                progress.isVisible = pct > 0
                if (pct > 0) progress.progress = pct

                primary.setOnClickListener { onPlay(item, false) }
                primary.setOnLongClickListener {
                    onLongClick(item)
                    true
                }
                primary.setOnFocusChangeListener { _, hasFocus ->
                    if (hasFocus) onRowFocused()
                }
                primary.setOnKeyListener { _, keyCode, event ->
                    if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            onLeftFromRow()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            removeBtn.requestFocus()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> if (position == 0) onUpFromFirstRow() else false
                        KeyEvent.KEYCODE_DPAD_DOWN -> position == entries.lastIndex
                        else -> false
                    }
                }
                removeBtn.setOnClickListener { onRemove(item) }
                removeBtn.setOnFocusChangeListener { _, hasFocus ->
                    if (hasFocus) onRowFocused()
                }
                removeBtn.setOnKeyListener { _, keyCode, event ->
                    if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            primary.requestFocus()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> true
                        KeyEvent.KEYCODE_DPAD_UP -> if (position == 0) onUpFromFirstRow() else false
                        KeyEvent.KEYCODE_DPAD_DOWN -> position == entries.lastIndex
                        else -> false
                    }
                }
            }
        }
    }

    private companion object {
        val recentWorker=Executors.newSingleThreadExecutor{r->Thread(r,"rz-recent-art").apply{isDaemon=true}}
        const val FULL_H_PAD_DP = 24
        const val FULL_TOP_PAD_DP = 22
        const val FULL_BOT_PAD_DP = 18
        const val COMPACT_H_PAD_DP = 16
        const val COMPACT_V_PAD_DP = 16
    }
}

