package io.github.ibralyam.sbhider

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.provider.Settings
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Outline
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Thin coordinator. It builds the frame (top bar, pages, floating nav, dialog layer), routes
 * lifecycle, insets, back and activity results, and owns the two top-bar actions.
 * Settings logic lives in the pages and the execution logic in [Controller].
 */
class MainActivity : Activity() {

    internal companion object {
        const val REQ_EXPORT = 1001
        const val REQ_IMPORT = 1002
        const val REQ_BANNER = 1003
        const val REQ_LOGO = 1004
        const val REQ_LOG = 1005
        const val MAX_BACKUP_BYTES = 1024 * 1024
        const val TAB_HOME = 0
        const val TAB_APPS = 1
        const val CONFIRM_RESTART_ABOVE = 5
    }

    private lateinit var session: Session
    private lateinit var ui: Ui
    private lateinit var pages: List<Page>
    private lateinit var style: StylePage
    private lateinit var about: AboutPage
    private lateinit var aboutButton: View
    private lateinit var pageHost: FrameLayout
    private lateinit var nav: BottomNav
    private lateinit var subtitle: TextView
    private lateinit var topBar: View
    private lateinit var dialogs: DialogHost

    private var tab = TAB_HOME
    private var pendingLog: String? = null
    private var busy = false
    private var swap: ValueAnimator? = null
    private var backCallback: Any? = null

    private val tabNames = intArrayOf(R.string.nav_home, R.string.nav_apps)

    @Suppress("DEPRECATION", "WorldReadableFiles")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uiPrefs = UiPrefs(this)
        ui = Ui(this, uiPrefs.palette(), uiPrefs)

        // Never leave the device without a launcher icon.
        LauncherIcons.normalize(this)

        var readable = true
        // MODE_WORLD_READABLE only works while the module is active in Vector.
        val prefs: SharedPreferences = try {
            getSharedPreferences(Prefs.FILE, MODE_WORLD_READABLE)
        } catch (_: SecurityException) {
            readable = false
            getSharedPreferences(Prefs.FILE, MODE_PRIVATE)
        }

        session = Session(this, ui, uiPrefs, prefs, Controller(this, uiPrefs), DeviceProfile.from(this), readable)
        session.reloadSelection()
        session.live = RuntimeProbe.live()
        session.snapshot = uiPrefs.loadSnapshot()

        setContentView(buildFrame())
        session.addSelectionListener { for (page in pages) page.onSelectionChanged() }
        registerBack()
        loadApps()
    }

    // ------------------------------------------------------------ frame

    private fun buildFrame(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(ui.pal.bg) }

        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        topBar = buildTopBar()
        column.addView(topBar)

        val home = HomePage(session)
        val apps = AppsPage(session)
        style = StylePage(session)
        about = AboutPage(session)
        pages = listOf(home, apps)

        pageHost = FrameLayout(this)
        for (page in pages) {
            page.view.visibility = View.GONE
            pageHost.addView(page.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        column.addView(pageHost, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        nav = BottomNav(
            ui,
            listOf(
                NavItem(Glyph.Kind.HOME, R.string.nav_home),
                NavItem(Glyph.Kind.APPS, R.string.nav_apps),
            ),
        ) { switchTab(it, animate = true) }
        root.addView(
            nav,
            FrameLayout.LayoutParams(ui.dp(232), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL),
        )

        val layer = FrameLayout(this)
        root.addView(layer, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dialogs = DialogHost(ui, layer)
        session.dialogs = dialogs

        root.setOnApplyWindowInsetsListener { _, insets ->
            applyInsets(insets)
            insets
        }

        tab = session.uiPrefs.tab.coerceIn(0, pages.size - 1)
        pages[tab].view.visibility = View.VISIBLE
        nav.select(tab, animate = false)
        subtitle.text = getString(tabNames[tab])
        applyInsets(null)
        // Appearance changes recreate the activity. Bring the sheet back without a visible jump.
        if (session.uiPrefs.flag(StylePage.FLAG_REOPEN, false)) {
            session.uiPrefs.setFlag(StylePage.FLAG_REOPEN, false)
            root.post { if (!isFinishing && !isDestroyed) style.show(null, 24) }
        }
        return root
    }

    private fun buildTopBar(): View {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            }
        val logo = ImageView(this).apply {
            val custom = ImageStore.load(session.uiPrefs.logoFile)
            if (custom != null) {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(custom)
                background = ui.circle(Color.BLACK, ui.pal.strokeStrong)
            } else {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageDrawable(Glyph(Glyph.Kind.LOGO, ui.pal.text))
                setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8))
                background = ui.circle(ui.pal.surface, ui.pal.strokeStrong)
            }
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    outline.setOval(0, 0, v.width, v.height)
                }
            }
            clipToOutline = true
        }
        row.addView(logo, ui.params(ui.dp(38), ui.dp(38)))

        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(ui.label(getString(R.string.app_name), 18f, ui.pal.text, true).apply {
            setSingleLine()
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        subtitle = ui.label("", 12f, ui.pal.textDim).apply { setSingleLine() }
        titles.addView(subtitle)
        row.addView(titles, ui.params(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f, left = 10, right = 6))

        // Save Log sits next to Restart, both at the top right.
        aboutButton = actionButton(Glyph.Kind.INFO, R.string.action_about) { about.show(aboutButton, 19) }
        row.addView(aboutButton, ui.params(ui.dp(38), ui.dp(38), right = 6))
        val saveButton = actionButton(Glyph.Kind.SAVE, R.string.action_save_log) { startSaveLog() }
        row.addView(saveButton, ui.params(ui.dp(38), ui.dp(38), right = 6))
        row.addView(actionButton(Glyph.Kind.RESTART, R.string.action_restart) { showRestartDialog() }, ui.params(ui.dp(38), ui.dp(38)))
        return row
    }

    private fun actionButton(kind: Glyph.Kind, descRes: Int, onClick: () -> Unit): View =
        FrameLayout(this).apply {
            contentDescription = getString(descRes)
            background = ui.box(ui.pal.surface, ui.pal.strokeStrong, 19)
            isClickable = true
            addView(ui.glyph(kind, 18, ui.pal.text), FrameLayout.LayoutParams(ui.dp(18), ui.dp(18), Gravity.CENTER))
            setOnClickListener {
                ui.haptic(it, strong = true)
                onClick()
            }
        }

    // ------------------------------------------------------------ insets

    private fun applyInsets(insets: WindowInsets?) {
        var l = 0
        var t = 0
        var r = 0
        var b = 0
        var ime = 0
        if (insets != null) {
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                l = bars.left; t = bars.top; r = bars.right; b = bars.bottom
                ime = insets.getInsets(WindowInsets.Type.ime()).bottom
            } else {
                @Suppress("DEPRECATION")
                run {
                    l = insets.systemWindowInsetLeft
                    t = insets.systemWindowInsetTop
                    r = insets.systemWindowInsetRight
                    b = insets.systemWindowInsetBottom
                }
            }
        }
        topBar.setPadding(ui.dp(16) + l, ui.dp(8) + t, ui.dp(16) + r, ui.dp(10))
        val navSpace = ui.dp(88) + b
        for (page in pages) page.applyInsets(l, 0, r, navSpace)
        (nav.layoutParams as FrameLayout.LayoutParams).apply {
            bottomMargin = ui.dp(12) + b
        }
        nav.requestLayout()
        dialogs.setInsets(l, t, r, maxOf(b, ime))
    }

    // ------------------------------------------------------------ tabs

    /** Direct shortcuts used by the hero banner and the pills. */
    internal fun openStyle(source: View?, radiusDp: Int, section: String?) = style.show(source, radiusDp, section)

    /** Opens the "Modify system settings" page, which lets the app change rotation without root. */
    internal fun openWriteSettings() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
        } catch (_: Throwable) {
            ui.toast(R.string.err_no_settings)
        }
    }

    internal fun openApps() {
        nav.select(TAB_APPS, animate = true)
        switchTab(TAB_APPS, animate = true)
    }

    /**
     * Tabs change only by tapping the bottom bar. The outgoing page fades and drifts away while
     * the incoming page fades in from the other side with a small scale-up on a damped spring.
     * Both pages keep the same bounds, so nothing is relaid out during the swap. A second tap in
     * mid-swap continues from the pages' current alpha, scale and offset, so nothing jumps.
     */
    private fun switchTab(index: Int, animate: Boolean) {
        if (index == tab || index !in pages.indices) return
        val from = pages[tab]
        val to = pages[index]
        val direction = if (index > tab) 1f else -1f
        tab = index
        session.uiPrefs.tab = index
        subtitle.text = getString(tabNames[index])
        from.onVisible(false)
        if (!animate) {
            finishSwap()
            from.view.visibility = View.GONE
            to.view.visibility = View.VISIBLE
            to.onVisible(true)
            return
        }
        swap?.let {
            it.removeAllListeners()
            it.cancel()
        }
        val drift = ui.dp(24) * direction
        if (to.view.visibility != View.VISIBLE) {
            to.view.visibility = View.VISIBLE
            to.view.alpha = 0f
            to.view.scaleX = 0.97f
            to.view.scaleY = 0.97f
            to.view.translationX = drift
        }
        val fromA = from.view.alpha
        val fromS = from.view.scaleX
        val fromX = from.view.translationX
        val toA = to.view.alpha
        val toS = to.view.scaleX
        val toX = to.view.translationX
        swap = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420L
            addUpdateListener {
                val t = it.animatedFraction
                val f = Motion.springAt(t)
                // Out first, in later, so the two pages never sit on top of each other at full strength.
                from.view.alpha = fromA * (1f - (t / 0.45f).coerceAtMost(1f))
                from.view.translationX = fromX + (-drift * 0.5f - fromX) * f
                from.view.scaleX = fromS + (0.97f - fromS) * f
                from.view.scaleY = from.view.scaleX
                to.view.alpha = toA + (1f - toA) * ((t - 0.25f) / 0.75f).coerceIn(0f, 1f)
                to.view.translationX = toX * (1f - f)
                to.view.scaleX = toS + (1f - toS) * f
                to.view.scaleY = to.view.scaleX
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    swap = null
                    settlePages()
                }
            })
            start()
        }
        to.onVisible(true)
    }

    /** Current page fully shown at rest, every other page hidden. */
    private fun settlePages() {
        for ((i, page) in pages.withIndex()) {
            page.view.visibility = if (i == tab) View.VISIBLE else View.GONE
            page.view.alpha = 1f
            page.view.scaleX = 1f
            page.view.scaleY = 1f
            page.view.translationX = 0f
        }
    }

    /** Ends a running swap in its final state. Safe to call at any time. */
    private fun finishSwap() {
        val running = swap
        swap = null
        if (running != null) {
            running.removeAllListeners()
            running.cancel()
            settlePages()
        }
    }

    /** Rotation and window resizes are handled here, so a rotation never recreates the screen. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // Open sheets were sized for the old window.
        dialogs.closeAll()
    }

    // ------------------------------------------------------------ lifecycle

    override fun onStart() {
        super.onStart()
        for (page in pages) page.onStart()
        pages[tab].onVisible(true)
    }

    override fun onStop() {
        pages[tab].onVisible(false)
        finishSwap()
        dialogs.settleAll()
        for (page in pages) page.onStop()
        super.onStop()
    }

    override fun onDestroy() {
        finishSwap()
        for (page in pages) page.onDestroy()
        dialogs.release()
        unregisterBack()
        super.onDestroy()
    }

    // ------------------------------------------------------------ back

    /** Dialog first, then the Home tab, then leave. */
    private fun handleBack() {
        when {
            dialogs.dismissTop() -> Unit
            tab != TAB_HOME -> {
                nav.select(TAB_HOME, animate = true)
                switchTab(TAB_HOME, animate = true)
            }
            else -> finish()
        }
    }

    private fun registerBack() {
        if (Build.VERSION.SDK_INT >= 33) {
            val callback = OnBackInvokedCallback { handleBack() }
            backCallback = callback
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        }
    }

    private fun unregisterBack() {
        if (Build.VERSION.SDK_INT >= 33) {
            (backCallback as? OnBackInvokedCallback)?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
        }
        backCallback = null
    }

    @Deprecated("Used below API 33. Newer versions use the registered callback.")
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        handleBack()
    }

    // ------------------------------------------------------------ app list

    @Suppress("DEPRECATION")
    private fun installedApps(pm: PackageManager): List<ApplicationInfo> =
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
        } else {
            pm.getInstalledApplications(0)
        }

    private fun loadApps() {
        session.background({
            val pm = packageManager
            installedApps(pm)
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
        }) { result ->
            val items = result.getOrNull() ?: return@background
            session.allApps.clear()
            session.allApps.addAll(items)
            session.labels.clear()
            for (item in items) session.labels[item.pkg] = item.label
            for (page in pages) page.onAppsLoaded()
            session.notifySelection()
        }
    }

    // ------------------------------------------------------------ restart

    private fun showRestartDialog() {
        if (busy) return
        val selected = session.selected.toList()
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(ui.label(getString(R.string.restart_note, Environment.modeLabel(this, session.controller.mode)), 12f, ui.pal.textDim))
        body.addView(ui.label(getString(R.string.restart_reboot_hint), 12f, ui.pal.textDim), ui.params(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, top = 8))
        session.dialog()
            .title(R.string.restart_title)
            .view(body)
            .items(
                listOf(
                    getString(R.string.restart_opt_systemui),
                    getString(R.string.restart_opt_selected, selected.size),
                    getString(R.string.restart_opt_pick),
                ),
            ) {
                when (it) {
                    0 -> run(R.string.restart_busy) { session.controller.restartSystemUi() }
                    1 -> restartSelected(selected)
                    else -> pickOneApp(selected)
                }
            }
            .negative(R.string.cancel)
            .show()
    }

    private fun restartSelected(selected: List<String>) {
        if (selected.isEmpty()) {
            ui.toast(R.string.restart_none)
            return
        }
        if (selected.size <= CONFIRM_RESTART_ABOVE) {
            run(R.string.restart_busy) { session.controller.restartApps(selected) }
            return
        }
        session.dialog()
            .title(R.string.restart_confirm_title)
            .message(getString(R.string.restart_confirm_message, selected.size))
            .positive(R.string.continue_action) { run(R.string.restart_busy) { session.controller.restartApps(selected) } }
            .negative(R.string.cancel)
            .show()
    }

    private fun pickOneApp(selected: List<String>) {
        if (selected.isEmpty()) {
            ui.toast(R.string.restart_none)
            return
        }
        val sorted = selected.sortedBy { session.labelOf(it).lowercase() }
        session.dialog()
            .title(R.string.restart_pick_title)
            .items(sorted.map { session.labelOf(it) }) { index ->
                run(R.string.restart_busy) { session.controller.restartApps(listOf(sorted[index])) }
            }
            .negative(R.string.cancel)
            .show()
    }

    /** Runs a blocking controller action off the main thread and reports its outcome. */
    private fun run(busyRes: Int, work: () -> Outcome) {
        if (busy) return
        busy = true
        ui.toast(busyRes)
        session.background(work) { result ->
            busy = false
            val outcome = result.getOrNull()
            ui.toast(outcome?.message ?: getString(R.string.restart_systemui_failed))
        }
    }

    // ------------------------------------------------------------ save log

    private fun startSaveLog() {
        if (busy) return
        val header = try {
            logHeader()
        } catch (_: Throwable) {
            "StatusBar Hider"
        }
        busy = true
        ui.toast(R.string.log_collecting)
        session.background({ session.controller.collectLog(header) }) { result ->
            busy = false
            val text = result.getOrNull()
            if (text == null) {
                ui.toast(R.string.log_failed)
                return@background
            }
            pendingLog = text
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE, "sbhider-log-$stamp.txt")
            launchPicker(intent, REQ_LOG)
        }
    }

    @Suppress("DEPRECATION")
    private fun logHeader(): String {
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (_: Throwable) {
            "?"
        }
        val e = Environment.build(session)
        val sb = StringBuilder()
        sb.append("StatusBar Hider ").append(version).append(" (").append(packageName).append(")\n")
        sb.append("Time: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())).append('\n')
        sb.append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        sb.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        sb.append("ROM: ").append(Build.DISPLAY).append('\n')
        sb.append("Backend: ").append(session.controller.mode.id).append('\n')
        sb.append("Settings readable: ").append(session.prefsReadable).append('\n')
        sb.append("Targets: ").append(session.selected.size).append('\n')
        for (line in e.details) sb.append("- [").append(line.tag).append("] ").append(line.text).append('\n')
        return sb.toString().trimEnd()
    }

    private fun writeLog(uri: Uri) {
        val text = pendingLog
        pendingLog = null
        if (text == null) {
            ui.toast(R.string.log_failed)
            return
        }
        session.background({
            val stream = contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no output stream")
            stream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        }) { result ->
            ui.toast(if (result.isSuccess) R.string.log_saved else R.string.log_failed)
        }
    }

    // ------------------------------------------------------------ backup

    internal fun startExport() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json")
            .putExtra(Intent.EXTRA_TITLE, "sbhider-backup.json")
        launchPicker(intent, REQ_EXPORT)
    }

    internal fun confirmImport() {
        session.dialog()
            .title(R.string.import_confirm_title)
            .message(R.string.import_confirm_message)
            .positive(R.string.continue_action) {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*")
                launchPicker(intent, REQ_IMPORT)
            }
            .negative(R.string.cancel)
            .show()
    }

    internal fun launchPicker(intent: Intent, requestCode: Int) {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, requestCode)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.err_no_file_picker, Toast.LENGTH_LONG).show()
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) {
            if (requestCode == REQ_LOG) pendingLog = null
            return
        }
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_EXPORT -> doExport(uri)
            REQ_IMPORT -> doImport(uri)
            REQ_BANNER -> style.handleBanner(uri)
            REQ_LOGO -> style.handleLogo(uri)
            REQ_LOG -> writeLog(uri)
        }
    }

    private fun doExport(uri: Uri) {
        try {
            val json = BackupManager.export(session.prefs)
            val stream = contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no output stream")
            stream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            ui.toast(R.string.backup_exported)
        } catch (_: Throwable) {
            Toast.makeText(this, R.string.backup_export_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun doImport(uri: Uri) {
        try {
            val stream = contentResolver.openInputStream(uri) ?: throw IOException("no input stream")
            val text = stream.use { String(readLimited(it), Charsets.UTF_8) }
            val count = BackupManager.importFrom(session.prefs, text)
            session.reloadSelection()
            for (page in pages) page.onAppsLoaded()
            session.notifySelection()
            ui.toast(getString(R.string.backup_imported, count))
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
