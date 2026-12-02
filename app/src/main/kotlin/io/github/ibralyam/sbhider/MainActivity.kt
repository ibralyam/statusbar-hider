package io.github.ibralyam.sbhider

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** Manager screen: choose the apps whose status bar is hidden, tune options, back up settings. */
class MainActivity : Activity() {

    private enum class Filter { ALL, SELECTED, USER, SYSTEM }

    private class AppItem(
        val pkg: String,
        val label: String,
        val icon: Drawable,
        val launchable: Boolean,
        val system: Boolean,
    )

    private companion object {
        const val REQ_EXPORT = 1001
        const val REQ_IMPORT = 1002
        const val MAX_BACKUP_BYTES = 1024 * 1024
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var appAdapter: AppAdapter
    private lateinit var countView: TextView

    private val allApps = ArrayList<AppItem>()
    private val shown = ArrayList<AppItem>()
    private val selected = LinkedHashSet<String>()
    private val chipViews = LinkedHashMap<Filter, TextView>()

    private var query = ""
    private var filter = Filter.ALL
    private var showAll = false
    private var prefsReadable = true

    @Suppress("DEPRECATION", "WorldReadableFiles")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // MODE_WORLD_READABLE only works while the module is active in Vector.
        prefs = try {
            getSharedPreferences(Prefs.FILE, MODE_WORLD_READABLE)
        } catch (_: SecurityException) {
            prefsReadable = false
            getSharedPreferences(Prefs.FILE, MODE_PRIVATE)
        }
        selected.addAll(prefs.getStringSet(Prefs.KEY_TARGETS, emptySet()) ?: emptySet())

        appAdapter = AppAdapter()
        setContentView(buildUi())
        loadApps()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // ---------------------------------------------------------------- UI

    private fun buildUi(): View {
        val sideGap = dp(16)
        val topGap = dp(8)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(sideGap, topGap, sideGap, topGap)
        }
        root.setOnApplyWindowInsetsListener { view, insets ->
            val edges = systemInsets(insets)
            view.setPadding(
                sideGap + edges[0],
                topGap + edges[1],
                sideGap + edges[2],
                topGap + edges[3],
            )
            insets
        }

        // Title row with the overflow menu.
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(
            TextView(this).apply {
                text = getString(R.string.app_name)
                textSize = 22f
                setTypeface(typeface, Typeface.BOLD)
            },
            LinearLayout.LayoutParams(0, WRAP, 1f),
        )
        titleRow.addView(
            TextView(this).apply {
                text = "⋮"
                textSize = 26f
                gravity = Gravity.CENTER
                contentDescription = getString(R.string.menu_more)
                setOnClickListener { showMenu(it) }
            },
            LinearLayout.LayoutParams(dp(48), dp(48)),
        )
        root.addView(titleRow)

        // Module status.
        root.addView(
            TextView(this).apply {
                textSize = 13f
                text = when {
                    !ModuleState.isActive() -> getString(R.string.status_inactive)
                    !prefsReadable -> getString(R.string.status_unreadable)
                    else -> getString(R.string.status_active)
                }
            },
        )

        // Toggle that also lists packages without a launcher icon.
        root.addView(
            Switch(this).apply {
                text = getString(R.string.show_all)
                isChecked = showAll
                setOnCheckedChangeListener { _, on ->
                    showAll = on
                    applyFilter()
                }
            },
        )

        // Search.
        root.addView(
            EditText(this).apply {
                hint = getString(R.string.search_hint)
                setSingleLine()
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(s: Editable?) {
                        query = s?.toString()?.trim().orEmpty()
                        applyFilter()
                    }
                })
            },
        )

        root.addView(buildChips())

        // Bulk actions. They only touch the apps that are currently shown.
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(
            Button(this).apply {
                text = getString(R.string.select_all)
                isAllCaps = false
                setOnClickListener { onSelectAll() }
            },
            LinearLayout.LayoutParams(0, WRAP, 1f),
        )
        actions.addView(
            Button(this).apply {
                text = getString(R.string.deselect_all)
                isAllCaps = false
                setOnClickListener { onDeselectAll() }
            },
            LinearLayout.LayoutParams(0, WRAP, 1f),
        )
        root.addView(actions)

        countView = TextView(this).apply { textSize = 13f }
        root.addView(countView)
        root.addView(
            TextView(this).apply {
                textSize = 12f
                alpha = 0.7f
                text = getString(R.string.hint_longpress)
            },
        )

        root.addView(
            ListView(this).apply {
                adapter = appAdapter
                setOnItemClickListener { _, _, position, _ -> toggle(shown[position].pkg) }
                setOnItemLongClickListener { _, _, position, _ ->
                    showOverrideDialog(shown[position])
                    true
                }
            },
            LinearLayout.LayoutParams(MATCH, 0, 1f),
        )
        return root
    }

    /** Returns left, top, right, bottom insets of the system bars and the display cutout. */
    private fun systemInsets(insets: WindowInsets): IntArray {
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            return intArrayOf(bars.left, bars.top, bars.right, bars.bottom)
        }
        return legacyInsets(insets)
    }

    @Suppress("DEPRECATION")
    private fun legacyInsets(insets: WindowInsets): IntArray = intArrayOf(
        insets.systemWindowInsetLeft,
        insets.systemWindowInsetTop,
        insets.systemWindowInsetRight,
        insets.systemWindowInsetBottom,
    )

    private fun buildChips(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
        }
        val items = listOf(
            Filter.ALL to R.string.filter_all,
            Filter.SELECTED to R.string.filter_selected,
            Filter.USER to R.string.filter_user,
            Filter.SYSTEM to R.string.filter_system,
        )
        for ((value, label) in items) {
            val chip = TextView(this).apply {
                text = getString(label)
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(8), dp(14), dp(8))
                setOnClickListener {
                    filter = value
                    refreshChips()
                    applyFilter()
                }
            }
            val params = LinearLayout.LayoutParams(WRAP, WRAP)
            params.rightMargin = dp(8)
            row.addView(chip, params)
            chipViews[value] = chip
        }
        refreshChips()
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    private fun refreshChips() {
        val accent = themeColor(android.R.attr.colorAccent, Color.BLUE)
        val text = themeColor(android.R.attr.textColorPrimary, Color.GRAY)
        for ((value, chip) in chipViews) {
            val active = value == filter
            val background = GradientDrawable()
            background.cornerRadius = dp(18).toFloat()
            if (active) {
                background.setColor(accent)
            } else {
                background.setColor(Color.TRANSPARENT)
                background.setStroke(dp(1), text)
            }
            chip.background = background
            chip.setTextColor(if (active) Color.WHITE else text)
        }
    }

    private fun themeColor(attr: Int, fallback: Int): Int {
        val array = obtainStyledAttributes(intArrayOf(attr))
        try {
            return array.getColorStateList(0)?.defaultColor ?: fallback
        } finally {
            array.recycle()
        }
    }

    private fun showMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, R.string.menu_settings)
        popup.menu.add(0, 2, 1, R.string.menu_export)
        popup.menu.add(0, 3, 2, R.string.menu_import)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> showSettings()
                2 -> startExport()
                3 -> confirmImport()
            }
            true
        }
        popup.show()
    }

    // ---------------------------------------------------------------- app list

    @Suppress("DEPRECATION")
    private fun installedApps(pm: PackageManager): List<ApplicationInfo> =
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
        } else {
            pm.getInstalledApplications(0)
        }

    private fun loadApps() {
        Thread {
            val pm = packageManager
            val items = installedApps(pm)
                .filter { it.packageName != packageName }
                .map {
                    AppItem(
                        pkg = it.packageName,
                        label = it.loadLabel(pm).toString(),
                        icon = it.loadIcon(pm),
                        launchable = pm.getLaunchIntentForPackage(it.packageName) != null,
                        system = (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                    )
                }
            runOnUiThread {
                allApps.clear()
                allApps.addAll(items)
                applyFilter()
            }
        }.start()
    }

    private fun applyFilter() {
        val needle = query.lowercase()
        val result = allApps
            .filter { app ->
                val visible = showAll || app.launchable || app.pkg in selected
                val byChip = when (filter) {
                    Filter.ALL -> true
                    Filter.SELECTED -> app.pkg in selected
                    Filter.USER -> !app.system
                    Filter.SYSTEM -> app.system
                }
                val bySearch = needle.isEmpty() ||
                    app.label.lowercase().contains(needle) ||
                    app.pkg.lowercase().contains(needle)
                visible && byChip && bySearch
            }
            .sortedWith(
                compareByDescending<AppItem> { it.pkg in selected }.thenBy { it.label.lowercase() },
            )
        shown.clear()
        shown.addAll(result)
        appAdapter.notifyDataSetChanged()
        updateCount()
    }

    private fun updateCount() {
        countView.text = getString(R.string.count_format, shown.size, selected.size)
    }

    private fun saveSelection() {
        prefs.edit().putStringSet(Prefs.KEY_TARGETS, HashSet(selected)).apply()
    }

    private fun toggle(pkg: String) {
        if (!selected.add(pkg)) selected.remove(pkg)
        saveSelection()
        appAdapter.notifyDataSetChanged()
        updateCount()
    }

    private fun onSelectAll() {
        if (shown.isEmpty()) return
        if (shown.size <= 20) {
            setShownSelected(true)
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.confirm_select_all_title)
            .setMessage(getString(R.string.confirm_select_all_message, shown.size))
            .setPositiveButton(R.string.select) { _, _ -> setShownSelected(true) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun onDeselectAll() {
        if (shown.isEmpty()) return
        setShownSelected(false)
    }

    /** Applies only to the rows that are shown now (current filter, chip and search). */
    private fun setShownSelected(on: Boolean) {
        val names = shown.map { it.pkg }
        if (on) selected.addAll(names) else selected.removeAll(names.toSet())
        saveSelection()
        applyFilter()
    }

    private inner class AppAdapter : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = (convertView as? LinearLayout) ?: buildRow()
            val item = shown[position]
            (row.getChildAt(0) as ImageView).setImageDrawable(item.icon)
            val texts = row.getChildAt(1) as LinearLayout
            (texts.getChildAt(0) as TextView).text = item.label

            val tags = ArrayList<String>()
            tags.add(item.pkg)
            if (item.system) tags.add(getString(R.string.tag_system))
            if (hasOverride(item.pkg)) tags.add(getString(R.string.tag_custom))
            (texts.getChildAt(1) as TextView).text = tags.joinToString(" · ")

            (row.getChildAt(2) as CheckBox).isChecked = item.pkg in selected
            return row
        }

        private fun buildRow(): LinearLayout {
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            row.addView(ImageView(this@MainActivity), LinearLayout.LayoutParams(dp(40), dp(40)))
            val texts = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(12), 0)
            }
            texts.addView(TextView(this@MainActivity).apply { textSize = 16f })
            texts.addView(
                TextView(this@MainActivity).apply {
                    textSize = 12f
                    alpha = 0.7f
                },
            )
            row.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f))
            row.addView(
                CheckBox(this@MainActivity).apply {
                    isClickable = false
                    isFocusable = false
                },
            )
            return row
        }
    }

    // ---------------------------------------------------------------- per-app notch options

    private fun hasOverride(pkg: String): Boolean =
        prefs.getInt(Prefs.OV_CUTOUT_PREFIX + pkg, Prefs.OV_FOLLOW) != Prefs.OV_FOLLOW ||
            prefs.getInt(Prefs.OV_PADDING_PREFIX + pkg, Prefs.OV_FOLLOW) != Prefs.OV_FOLLOW

    private fun overrideSpinner(key: String): Spinner {
        val labels = arrayOf(
            getString(R.string.ov_follow),
            getString(R.string.ov_on),
            getString(R.string.ov_off),
        )
        val spinner = Spinner(this)
        spinner.adapter = ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, labels)
        spinner.setSelection(prefs.getInt(key, Prefs.OV_FOLLOW).coerceIn(0, 2))
        return spinner
    }

    private fun showOverrideDialog(item: AppItem) {
        val cutoutKey = Prefs.OV_CUTOUT_PREFIX + item.pkg
        val paddingKey = Prefs.OV_PADDING_PREFIX + item.pkg

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
        }
        content.addView(TextView(this).apply { text = getString(R.string.ov_cutout_label) })
        val cutoutSpinner = overrideSpinner(cutoutKey)
        content.addView(cutoutSpinner)
        content.addView(
            TextView(this).apply {
                text = getString(R.string.ov_padding_label)
                setPadding(0, dp(12), 0, 0)
            },
        )
        val paddingSpinner = overrideSpinner(paddingKey)
        content.addView(paddingSpinner)
        content.addView(
            TextView(this).apply {
                textSize = 12f
                alpha = 0.7f
                text = getString(R.string.ov_note)
                setPadding(0, dp(12), 0, 0)
            },
        )

        AlertDialog.Builder(this)
            .setTitle(item.label)
            .setView(content)
            .setPositiveButton(R.string.save) { _, _ ->
                val editor = prefs.edit()
                writeOverride(editor, cutoutKey, cutoutSpinner.selectedItemPosition)
                writeOverride(editor, paddingKey, paddingSpinner.selectedItemPosition)
                editor.apply()
                appAdapter.notifyDataSetChanged()
            }
            .setNeutralButton(R.string.reset) { _, _ ->
                prefs.edit().remove(cutoutKey).remove(paddingKey).apply()
                appAdapter.notifyDataSetChanged()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun writeOverride(editor: SharedPreferences.Editor, key: String, mode: Int) {
        if (mode == Prefs.OV_FOLLOW) editor.remove(key) else editor.putInt(key, mode)
    }

    // ---------------------------------------------------------------- settings

    private fun settingSwitch(label: Int, key: String, default: Boolean): Switch {
        val toggle = Switch(this)
        toggle.text = getString(label)
        toggle.isChecked = prefs.getBoolean(key, default)
        toggle.setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(key, on).apply() }
        return toggle
    }

    private fun showSettings() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
        }
        content.addView(settingSwitch(R.string.setting_force_cutout, Prefs.KEY_FORCE_CUTOUT, true))
        content.addView(settingSwitch(R.string.setting_keep_padding, Prefs.KEY_KEEP_CUTOUT_PADDING, true))
        content.addView(settingSwitch(R.string.setting_watchdog, Prefs.KEY_SYSTEM_WATCHDOG, true))

        val current = prefs.getLong(Prefs.KEY_AUTOHIDE_MS, Prefs.DEFAULT_AUTOHIDE_MS)
            .coerceIn(Prefs.MIN_AUTOHIDE_MS, Prefs.MAX_AUTOHIDE_MS)
        val label = TextView(this)
        label.setPadding(0, dp(16), 0, 0)
        val seek = SeekBar(this)
        seek.max = ((Prefs.MAX_AUTOHIDE_MS - Prefs.MIN_AUTOHIDE_MS) / Prefs.AUTOHIDE_STEP_MS).toInt()
        seek.progress = ((current - Prefs.MIN_AUTOHIDE_MS) / Prefs.AUTOHIDE_STEP_MS).toInt()

        fun delayFor(progress: Int): Long = Prefs.MIN_AUTOHIDE_MS + progress * Prefs.AUTOHIDE_STEP_MS
        label.text = getString(R.string.setting_delay_label, delayFor(seek.progress) / 1000.0)

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                label.text = getString(R.string.setting_delay_label, delayFor(progress) / 1000.0)
                if (fromUser) prefs.edit().putLong(Prefs.KEY_AUTOHIDE_MS, delayFor(progress)).apply()
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit

            override fun onStopTrackingTouch(bar: SeekBar) {
                prefs.edit().putLong(Prefs.KEY_AUTOHIDE_MS, delayFor(bar.progress)).apply()
            }
        })
        content.addView(label)
        content.addView(seek)
        content.addView(
            TextView(this).apply {
                textSize = 12f
                alpha = 0.7f
                text = getString(R.string.setting_delay_note)
                setPadding(0, dp(8), 0, 0)
            },
        )

        AlertDialog.Builder(this)
            .setTitle(R.string.settings_title)
            .setView(content)
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    // ---------------------------------------------------------------- backup (Storage Access Framework)

    private fun startExport() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json")
            .putExtra(Intent.EXTRA_TITLE, "sbhider-backup.json")
        launchPicker(intent, REQ_EXPORT)
    }

    private fun confirmImport() {
        AlertDialog.Builder(this)
            .setTitle(R.string.import_confirm_title)
            .setMessage(R.string.import_confirm_message)
            .setPositiveButton(R.string.continue_action) { _, _ ->
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*")
                launchPicker(intent, REQ_IMPORT)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun launchPicker(intent: Intent, requestCode: Int) {
        try {
            startActivityForResult(intent, requestCode)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.err_no_file_picker, Toast.LENGTH_LONG).show()
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_EXPORT -> doExport(uri)
            REQ_IMPORT -> doImport(uri)
        }
    }

    private fun doExport(uri: Uri) {
        try {
            val json = BackupManager.export(prefs)
            val stream = contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no output stream")
            stream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            Toast.makeText(this, R.string.backup_exported, Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
            Toast.makeText(this, R.string.backup_export_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun doImport(uri: Uri) {
        try {
            val stream = contentResolver.openInputStream(uri) ?: throw IOException("no input stream")
            val text = stream.use { String(readLimited(it), Charsets.UTF_8) }
            val count = BackupManager.importFrom(prefs, text)
            selected.clear()
            selected.addAll(prefs.getStringSet(Prefs.KEY_TARGETS, emptySet()) ?: emptySet())
            applyFilter()
            Toast.makeText(this, getString(R.string.backup_imported, count), Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
            Toast.makeText(this, R.string.backup_import_failed, Toast.LENGTH_LONG).show()
        }
    }

    /** Reads at most MAX_BACKUP_BYTES so a wrong file cannot exhaust memory. */
    private fun readLimited(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > MAX_BACKUP_BYTES) throw IOException("file too large")
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }
}
