package io.github.ibralyam.sbhider

import android.graphics.Color
import android.text.Editable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView

/** Searchable list of installed apps with per-app notch overrides. */
internal class AppsPage(private val s: Session) : Page {

    private enum class Filter { ALL, SELECTED, FULLSCREEN, USER, SYSTEM }

    private class RowHolder(
        val root: FrameLayout,
        val card: LinearLayout,
        val icon: ImageView,
        val title: TextView,
        val sub: TextView,
        val mark: FrameLayout,
        val tick: ImageView,
        val fs: FrameLayout,
        val fsIcon: ImageView,
    )

    private val ui = s.ui
    private val pal = s.pal
    private val activity = s.activity
    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    private val list = ListView(activity)
    private val adapter = AppAdapter()
    private val shown = ArrayList<AppItem>()
    private val chipViews = LinkedHashMap<Filter, TextView>()
    private lateinit var countView: TextView
    private lateinit var scopeView: TextView
    private lateinit var scopeSync: ImageView
    private val handler = Handler(Looper.getMainLooper())
    private val refilter = Runnable { applyFilter() }

    private var query = ""
    private var filter = Filter.ALL
    private var showAll = false

    override val view: View get() = list

    init {
        list.divider = null
        list.dividerHeight = 0
        list.selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        list.isVerticalScrollBarEnabled = false
        list.overScrollMode = View.OVER_SCROLL_NEVER
        list.clipToPadding = false
        list.addHeaderView(buildHeader(), null, false)
        list.adapter = adapter
        list.setOnItemClickListener { _, v, position, _ ->
            val item = shown.getOrNull(position - list.headerViewsCount) ?: return@setOnItemClickListener
            ui.haptic(v)
            toggle(item.pkg)
        }
        list.setOnItemLongClickListener { _, v, position, _ ->
            val item = shown.getOrNull(position - list.headerViewsCount) ?: return@setOnItemLongClickListener true
            ui.haptic(v, strong = true)
            showOverrideDialog(item)
            true
        }
        s.addSyncListener { updateCount() }
        applyInsets(0, 0, 0, 0)
    }

    override fun applyInsets(left: Int, top: Int, right: Int, bottom: Int) {
        list.setPadding(ui.dp(16) + left, top, ui.dp(16) + right, bottom)
    }

    override fun onAppsLoaded() = applyFilter()

    override fun onSelectionChanged() {
        adapter.notifyDataSetChanged()
        updateCount()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
    }

    // ------------------------------------------------------------ header

    private fun buildHeader(): View {
        val section = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        section.addView(ui.label(activity.getString(R.string.apps_title), 20f, pal.text, true), ui.params(wrap, wrap, top = 4, bottom = 8))

        val toggle = Switch(activity).apply {
            text = activity.getString(R.string.show_all)
            setTextColor(pal.textDim)
            textSize = 13f
            isChecked = showAll
            ui.tint(this)
            setOnCheckedChangeListener { v, on ->
                ui.haptic(v)
                showAll = on
                applyFilter()
            }
        }
        section.addView(toggle, ui.params(match, wrap, bottom = 10))

        val search = EditText(activity).apply {
            hint = activity.getString(R.string.search_hint)
            setHintTextColor(pal.textDim)
            setTextColor(pal.text)
            textSize = 14f
            setSingleLine()
            setPadding(ui.dp(16), ui.dp(12), ui.dp(44), ui.dp(12))
            background = ui.box(pal.surface, pal.stroke, 16)
        }
        // The clear button shows only while there is text. Filtering waits 120 ms after the last key.
        val clear = ui.glyph(Glyph.Kind.CLOSE, 18, pal.textDim).apply {
            contentDescription = activity.getString(R.string.search_clear)
            setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
            visibility = View.GONE
            setOnClickListener {
                ui.haptic(it)
                search.setText("")
            }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, st: Int, c: Int, a: Int) = Unit
            override fun onTextChanged(t: CharSequence?, st: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(e: Editable?) {
                query = e?.toString()?.trim().orEmpty()
                clear.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
                handler.removeCallbacks(refilter)
                if (query.isEmpty()) applyFilter() else handler.postDelayed(refilter, 120L)
            }
        })
        val searchBox = FrameLayout(activity)
        searchBox.addView(search, FrameLayout.LayoutParams(match, wrap))
        searchBox.addView(clear, FrameLayout.LayoutParams(ui.dp(30), ui.dp(30), Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = ui.dp(10) })
        section.addView(searchBox, ui.params(match, wrap, bottom = 8))
        section.addView(buildChips())

        val actions = LinearLayout(activity)
        actions.addView(ui.outlineButton(activity.getString(R.string.select_all)) { onSelectAll() }, ui.params(0, wrap, 1f, right = 6))
        actions.addView(ui.outlineButton(activity.getString(R.string.deselect_all)) { onDeselectAll() }, ui.params(0, wrap, 1f, left = 6))
        section.addView(actions, ui.params(match, wrap, top = 4, bottom = 8))

        countView = ui.label("", 12f, pal.text)
        section.addView(countView)
        val scopeRow = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        scopeView = ui.label("", 11.5f, pal.textDim)
        scopeRow.addView(scopeView, ui.params(0, wrap, 1f))
        scopeSync = ui.glyph(Glyph.Kind.SYNC, 16, pal.accent).apply {
            contentDescription = activity.getString(R.string.runtime_sync)
            setPadding(ui.dp(2), ui.dp(2), ui.dp(2), ui.dp(2))
        }
        scopeRow.addView(scopeSync, ui.params(ui.dp(22), ui.dp(22), left = 6))
        scopeRow.isClickable = true
        scopeRow.setOnClickListener {
            ui.haptic(it)
            s.syncRuntime { updateCount() }
        }
        section.addView(scopeRow, ui.params(match, wrap, top = 4))
        section.addView(ui.label(activity.getString(R.string.hint_longpress), 11f, pal.textDim), ui.params(wrap, wrap, top = 2, bottom = 10))
        return section
    }

    private fun buildChips(): View {
        val row = LinearLayout(activity).apply { setPadding(0, ui.dp(4), 0, ui.dp(4)) }
        val items = listOf(
            Filter.ALL to R.string.filter_all,
            Filter.SELECTED to R.string.filter_selected,
            Filter.FULLSCREEN to R.string.filter_fullscreen,
            Filter.USER to R.string.filter_user,
            Filter.SYSTEM to R.string.filter_system,
        )
        for ((value, labelRes) in items) {
            val chip = ui.chip(activity.getString(labelRes), value == filter) {
                filter = value
                refreshChips()
                applyFilter()
            }
            row.addView(chip, ui.params(wrap, wrap, right = 8))
            chipViews[value] = chip
        }
        return HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    private fun refreshChips() {
        for ((value, chip) in chipViews) {
            val active = value == filter
            chip.background = if (active) ui.box(pal.accent, null, 18) else ui.box(Color.TRANSPARENT, pal.strokeStrong, 18)
            chip.setTextColor(if (active) pal.onAccent else pal.text)
        }
    }

    // ------------------------------------------------------------ data

    /** Shown, total, selected and fullscreen counts, and where Vector's scope stands. */
    private fun updateCount() {
        val n = Environment.counts(s)
        countView.text = activity.getString(R.string.count_apps, shown.size, n.total, n.selected, n.fullscreen)
        val inScope = n.inScope
        val missing = n.missing
        val snap = s.snapshot
        when {
            s.syncing -> {
                scopeView.text = activity.getString(R.string.apps_scope_syncing)
                scopeView.setTextColor(pal.textDim)
            }
            inScope == null -> {
                scopeView.text = activity.getString(R.string.apps_scope_unsynced)
                scopeView.setTextColor(pal.textDim)
            }
            else -> {
                val ago = android.text.format.DateUtils.getRelativeTimeSpanString(
                    snap?.timeMs ?: 0L, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS,
                )
                scopeView.text = if ((missing ?: 0) > 0) {
                    activity.getString(R.string.apps_scope_partial, inScope, n.selected, missing, ago)
                } else {
                    activity.getString(R.string.apps_scope_ok, inScope, n.selected, ago)
                }
                // Partial scope is a note, not an error: amber, never red.
                scopeView.setTextColor(if ((missing ?: 0) > 0) 0xFFE3A53B.toInt() else pal.textDim)
            }
        }
        ui.tech(scopeView)
        scopeSync.alpha = if (s.syncing) 0.4f else 1f
    }

    private val fullscreenSet: Set<String>
        get() = s.prefs.getStringSet(Prefs.KEY_FULLSCREEN, emptySet()) ?: emptySet()

    /** Rebuilds the list. Only a change of selection needs to tell the other pages. */
    private fun applyFilter(notify: Boolean = false) {
        val needle = query.lowercase()
        val result = s.allApps
            .filter { app ->
                val visible = showAll || app.launchable || app.pkg in s.selected
                val byChip = when (filter) {
                    Filter.ALL -> true
                    Filter.SELECTED -> app.pkg in s.selected
                    Filter.FULLSCREEN -> app.pkg in s.selected && app.pkg in fullscreenSet
                    Filter.USER -> !app.system
                    Filter.SYSTEM -> app.system
                }
                val bySearch = needle.isEmpty() ||
                    app.label.lowercase().contains(needle) ||
                    app.pkg.lowercase().contains(needle)
                visible && byChip && bySearch
            }
            .sortedWith(compareByDescending<AppItem> { it.pkg in s.selected }.thenBy { it.label.lowercase() })
        shown.clear()
        shown.addAll(result)
        adapter.notifyDataSetChanged()
        updateCount()
        if (notify) s.notifySelection()
    }

    private fun toggle(pkg: String) {
        if (!s.selected.add(pkg)) s.selected.remove(pkg)
        s.saveSelection()
        adapter.notifyDataSetChanged()
        updateCount()
        s.notifySelection()
    }

    private fun onSelectAll() {
        if (shown.isEmpty()) return
        if (shown.size <= 20) {
            setShownSelected(true)
            return
        }
        s.dialog()
            .title(R.string.confirm_select_all_title)
            .message(activity.getString(R.string.confirm_select_all_message, shown.size))
            .positive(R.string.select) { setShownSelected(true) }
            .negative(R.string.cancel)
            .show()
    }

    private fun onDeselectAll() {
        if (shown.isEmpty()) return
        setShownSelected(false)
    }

    /** Applies only to the rows shown now (current filter, chip and search). */
    private fun setShownSelected(on: Boolean) {
        val names = shown.map { it.pkg }
        if (on) s.selected.addAll(names) else s.selected.removeAll(names.toSet())
        s.saveSelection()
        applyFilter(notify = true)
    }

    // ------------------------------------------------------------ rows

    private inner class AppAdapter : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val root = convertView ?: buildRow()
            val holder = root.tag as RowHolder
            val item = shown[position]
            val on = item.pkg in s.selected
            val full = on && s.isFullscreen(item.pkg)
            val compact = ui.prefs.compact

            holder.icon.setImageDrawable(item.icon)
            holder.icon.visibility = if (ui.prefs.showIcons) View.VISIBLE else View.GONE
            val size = ui.dp(if (compact) 32 else 40)
            holder.icon.layoutParams.let { it.width = size; it.height = size }
            if (compact) holder.card.setPadding(ui.dp(8), ui.dp(6), ui.dp(12), ui.dp(6))
            else holder.card.setPadding(ui.dp(12), ui.dp(10), ui.dp(14), ui.dp(10))
            holder.root.setPadding(0, 0, 0, ui.dp(if (compact) 4 else 8))

            holder.title.text = item.label
            val tags = ArrayList<String>()
            tags.add(item.pkg)
            if (ui.prefs.showBadges) {
                if (item.system) tags.add(activity.getString(R.string.tag_system))
                if (hasOverride(item.pkg)) tags.add(activity.getString(R.string.tag_custom))
                if (full) tags.add(activity.getString(R.string.tag_fullscreen))
                if (on && s.isEdge(item.pkg)) tags.add(activity.getString(R.string.tag_edge))
                if (s.isTransparent(item.pkg)) tags.add(activity.getString(R.string.tag_transparent))
            }
            holder.sub.text = tags.joinToString(" · ")
            ui.tech(holder.sub)
            holder.card.background = if (on) ui.box(pal.accentSoft, pal.accent, 16) else ui.box(pal.surface, pal.stroke, 16)
            holder.mark.background = if (on) ui.circle(pal.accent, null) else ui.circle(Color.TRANSPARENT, pal.strokeStrong)
            holder.tick.visibility = if (on) View.VISIBLE else View.INVISIBLE

            holder.fsIcon.setColorFilter(if (full) pal.accent else pal.textDim)
            holder.fs.background = if (full) ui.circle(pal.accentSoft, pal.accent) else null
            holder.fs.contentDescription = activity.getString(R.string.fullscreen_toggle, item.label)
            holder.fs.tag = item.pkg
            return root
        }

        private fun buildRow(): View {
            val card = LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ui.dp(12), ui.dp(10), ui.dp(14), ui.dp(10))
            }
            val icon = ImageView(activity)
            card.addView(icon, ui.params(ui.dp(40), ui.dp(40)))
            val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            val title = ui.label("", 15f, pal.text, true).apply {
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.END
            }
            val sub = ui.label("", 11f, pal.textDim).apply {
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.MIDDLE
            }
            texts.addView(title)
            texts.addView(sub)
            card.addView(texts, ui.params(0, wrap, 1f, left = 12, right = 8))

            // Force-fullscreen toggle. Its own tap target, so the row tap still selects.
            val fsIcon = ui.glyph(Glyph.Kind.FULLSCREEN, 18, pal.textDim)
            val fs = FrameLayout(activity)
            fs.addView(fsIcon, FrameLayout.LayoutParams(ui.dp(18), ui.dp(18), Gravity.CENTER))
            fs.setOnClickListener { v ->
                val pkg = v.tag as? String ?: return@setOnClickListener
                ui.haptic(v)
                s.setFullscreen(pkg, !s.isFullscreen(pkg) || pkg !in s.selected)
                adapter.notifyDataSetChanged()
                updateCount()
                s.notifySelection()
            }
            fs.visibility = if (s.caps.hideNavigationBar) View.VISIBLE else View.GONE
            card.addView(fs, ui.params(ui.dp(34), ui.dp(34), right = 6))

            val mark = FrameLayout(activity)
            val tick = ui.glyph(Glyph.Kind.CHECK, 14, pal.onAccent)
            mark.addView(tick, FrameLayout.LayoutParams(ui.dp(14), ui.dp(14), Gravity.CENTER))
            card.addView(mark, ui.params(ui.dp(22), ui.dp(22)))

            // ListView ignores row margins, so the gap comes from this wrapper.
            val root = FrameLayout(activity).apply { setPadding(0, 0, 0, ui.dp(8)) }
            root.addView(card, FrameLayout.LayoutParams(match, wrap))
            root.tag = RowHolder(root, card, icon, title, sub, mark, tick, fs, fsIcon)
            return root
        }
    }

    // ------------------------------------------------------------ per-app notch options

    private fun hasOverride(pkg: String): Boolean =
        s.prefs.getInt(Prefs.OV_CUTOUT_PREFIX + pkg, Prefs.OV_FOLLOW) != Prefs.OV_FOLLOW ||
            s.prefs.getInt(Prefs.OV_PADDING_PREFIX + pkg, Prefs.OV_FOLLOW) != Prefs.OV_FOLLOW

    private fun overrideSpinner(key: String): Spinner {
        val names = arrayOf(
            activity.getString(R.string.ov_follow),
            activity.getString(R.string.ov_on),
            activity.getString(R.string.ov_off),
        )
        return Spinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, names)
            setSelection(s.prefs.getInt(key, Prefs.OV_FOLLOW).coerceIn(0, 2))
        }
    }

    private fun showOverrideDialog(item: AppItem) {
        val cutoutKey = Prefs.OV_CUTOUT_PREFIX + item.pkg
        val paddingKey = Prefs.OV_PADDING_PREFIX + item.pkg
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val caps = s.caps
        val notchStart = body.childCount
        body.addView(ui.label(activity.getString(R.string.ov_cutout_label), 13f, pal.textDim))
        val cutout = overrideSpinner(cutoutKey)
        body.addView(cutout)
        body.addView(ui.label(activity.getString(R.string.ov_padding_label), 13f, pal.textDim), ui.params(wrap, wrap, top = 12))
        val padding = overrideSpinner(paddingKey)
        body.addView(padding)
        body.addView(ui.label(activity.getString(R.string.ov_note), 12f, pal.textDim), ui.params(wrap, wrap, top = 12))
        if (!caps.notchPadding) body.removeViews(notchStart, body.childCount - notchStart)
        val navStart = body.childCount
        // Staged like the spinners: nothing changes until Save.
        val fullSwitch = android.widget.Switch(activity).apply {
            text = activity.getString(R.string.fullscreen_force)
            setTextColor(pal.text)
            isChecked = s.isFullscreen(item.pkg) && item.pkg in s.selected
        }
        body.addView(fullSwitch, ui.params(match, wrap, top = 16))
        body.addView(ui.label(activity.getString(R.string.fullscreen_note), 12f, pal.textDim), ui.params(wrap, wrap, top = 4))
        if (!caps.hideNavigationBar) body.removeViews(navStart, body.childCount - navStart)
        val edgeStart = body.childCount
        val edgeSwitch = android.widget.Switch(activity).apply {
            text = activity.getString(R.string.edge_force)
            setTextColor(pal.text)
            isChecked = s.isEdge(item.pkg) && item.pkg in s.selected
        }
        body.addView(edgeSwitch, ui.params(match, wrap, top = 16))
        body.addView(ui.label(activity.getString(R.string.edge_note), 12f, pal.textDim), ui.params(wrap, wrap, top = 4))
        val transparentSwitch = android.widget.Switch(activity).apply {
            text = activity.getString(R.string.edge_transparent)
            setTextColor(pal.text)
            isChecked = s.isTransparent(item.pkg)
        }
        body.addView(transparentSwitch, ui.params(match, wrap, top = 16))
        body.addView(ui.label(activity.getString(R.string.edge_transparent_note), 12f, pal.textDim), ui.params(wrap, wrap, top = 4))
        transparentSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                edgeSwitch.isChecked = false
                fullSwitch.isChecked = false
            }
        }
        if (!caps.edgeToEdge) body.removeViews(edgeStart, body.childCount - edgeStart)

        s.dialog()
            .title(item.label)
            .view(body)
            .positive(R.string.save) {
                val editor = s.prefs.edit()
                write(editor, cutoutKey, cutout.selectedItemPosition)
                write(editor, paddingKey, padding.selectedItemPosition)
                editor.apply()
                s.setFullscreen(item.pkg, fullSwitch.isChecked)
                s.setEdge(item.pkg, edgeSwitch.isChecked)
                if (transparentSwitch.isChecked) s.setTransparent(item.pkg, true) else s.setTransparent(item.pkg, false)
                adapter.notifyDataSetChanged()
                updateCount()
                s.notifySelection()
            }
            .neutral(R.string.reset) {
                s.prefs.edit().remove(cutoutKey).remove(paddingKey).apply()
                s.setFullscreen(item.pkg, false)
                s.setEdge(item.pkg, false)
                s.setTransparent(item.pkg, false)
                adapter.notifyDataSetChanged()
                updateCount()
                s.notifySelection()
            }
            .negative(R.string.cancel)
            .show()
    }

    private fun write(editor: android.content.SharedPreferences.Editor, key: String, mode: Int) {
        if (mode == Prefs.OV_FOLLOW) editor.remove(key) else editor.putInt(key, mode)
    }
}
