package io.github.ibralyam.sbhider

import android.graphics.Color
import android.text.Editable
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

    private enum class Filter { ALL, SELECTED, USER, SYSTEM }

    private class RowHolder(
        val card: LinearLayout,
        val icon: ImageView,
        val title: TextView,
        val sub: TextView,
        val mark: FrameLayout,
        val tick: ImageView,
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
        s.addSelectionListener { adapter.notifyDataSetChanged() }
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
            setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
            background = ui.box(pal.surface, pal.stroke, 16)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(t: CharSequence?, st: Int, c: Int, a: Int) = Unit
                override fun onTextChanged(t: CharSequence?, st: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(e: Editable?) {
                    query = e?.toString()?.trim().orEmpty()
                    applyFilter()
                }
            })
        }
        section.addView(search, ui.params(match, wrap, bottom = 8))
        section.addView(buildChips())

        val actions = LinearLayout(activity)
        actions.addView(ui.outlineButton(activity.getString(R.string.select_all)) { onSelectAll() }, ui.params(0, wrap, 1f, right = 6))
        actions.addView(ui.outlineButton(activity.getString(R.string.deselect_all)) { onDeselectAll() }, ui.params(0, wrap, 1f, left = 6))
        section.addView(actions, ui.params(match, wrap, top = 4, bottom = 8))

        countView = ui.label("", 12f, pal.textDim)
        section.addView(countView)
        section.addView(ui.label(activity.getString(R.string.hint_longpress), 11f, pal.textDim), ui.params(wrap, wrap, top = 2, bottom = 10))
        return section
    }

    private fun buildChips(): View {
        val row = LinearLayout(activity).apply { setPadding(0, ui.dp(4), 0, ui.dp(4)) }
        val items = listOf(
            Filter.ALL to R.string.filter_all,
            Filter.SELECTED to R.string.filter_selected,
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

    private fun updateCount() {
        countView.text = activity.getString(R.string.count_format, shown.size, s.selected.size)
    }

    private fun applyFilter() {
        val needle = query.lowercase()
        val result = s.allApps
            .filter { app ->
                val visible = showAll || app.launchable || app.pkg in s.selected
                val byChip = when (filter) {
                    Filter.ALL -> true
                    Filter.SELECTED -> app.pkg in s.selected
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
        s.notifySelection()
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
        applyFilter()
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

            holder.icon.setImageDrawable(item.icon)
            holder.title.text = item.label
            val tags = ArrayList<String>()
            tags.add(item.pkg)
            if (item.system) tags.add(activity.getString(R.string.tag_system))
            if (hasOverride(item.pkg)) tags.add(activity.getString(R.string.tag_custom))
            holder.sub.text = tags.joinToString(" · ")
            holder.card.background = if (on) ui.box(pal.accentSoft, pal.accent, 16) else ui.box(pal.surface, pal.stroke, 16)
            holder.mark.background = if (on) ui.circle(pal.accent, null) else ui.circle(Color.TRANSPARENT, pal.strokeStrong)
            holder.tick.visibility = if (on) View.VISIBLE else View.INVISIBLE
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
            card.addView(texts, ui.params(0, wrap, 1f, left = 12, right = 12))
            val mark = FrameLayout(activity)
            val tick = ui.glyph(Glyph.Kind.CHECK, 14, pal.onAccent)
            mark.addView(tick, FrameLayout.LayoutParams(ui.dp(14), ui.dp(14), Gravity.CENTER))
            card.addView(mark, ui.params(ui.dp(22), ui.dp(22)))

            // ListView ignores row margins, so the gap comes from this wrapper.
            val root = FrameLayout(activity).apply { setPadding(0, 0, 0, ui.dp(8)) }
            root.addView(card, FrameLayout.LayoutParams(match, wrap))
            root.tag = RowHolder(card, icon, title, sub, mark, tick)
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
        body.addView(ui.label(activity.getString(R.string.ov_cutout_label), 13f, pal.textDim))
        val cutout = overrideSpinner(cutoutKey)
        body.addView(cutout)
        body.addView(ui.label(activity.getString(R.string.ov_padding_label), 13f, pal.textDim), ui.params(wrap, wrap, top = 12))
        val padding = overrideSpinner(paddingKey)
        body.addView(padding)
        body.addView(ui.label(activity.getString(R.string.ov_note), 12f, pal.textDim), ui.params(wrap, wrap, top = 12))

        s.dialog()
            .title(item.label)
            .view(body)
            .positive(R.string.save) {
                val editor = s.prefs.edit()
                write(editor, cutoutKey, cutout.selectedItemPosition)
                write(editor, paddingKey, padding.selectedItemPosition)
                editor.apply()
                adapter.notifyDataSetChanged()
            }
            .neutral(R.string.reset) {
                s.prefs.edit().remove(cutoutKey).remove(paddingKey).apply()
                adapter.notifyDataSetChanged()
            }
            .negative(R.string.cancel)
            .show()
    }

    private fun write(editor: android.content.SharedPreferences.Editor, key: String, mode: Int) {
        if (mode == Prefs.OV_FOLLOW) editor.remove(key) else editor.putInt(key, mode)
    }
}
