package io.github.ibralyam.sbhider

import android.content.SharedPreferences
import android.graphics.drawable.Drawable
import android.view.View

internal class AppItem(
    val pkg: String,
    val label: String,
    val icon: Drawable,
    val launchable: Boolean,
    val system: Boolean,
)

/** One screen of the bottom navigation. The activity owns the lifecycle and forwards it. */
internal interface Page {
    val view: View

    /** Space to keep clear: system bars on the sides and the floating navigation at the bottom. */
    fun applyInsets(left: Int, top: Int, right: Int, bottom: Int) {}

    fun onStart() {}

    fun onStop() {}

    fun onDestroy() {}

    /** Called when this page becomes the visible tab or stops being it. */
    fun onVisible(visible: Boolean) {}

    fun onSelectionChanged() {}

    fun onAppsLoaded() {}
}

/**
 * State shared by all pages. Pages never reach into the activity for data. They read and change
 * it here, and the activity forwards the change to the other pages.
 */
internal class Session(
    val activity: MainActivity,
    val ui: Ui,
    val uiPrefs: UiPrefs,
    val prefs: SharedPreferences,
    val controller: Controller,
    val profile: DeviceProfile,
    val prefsReadable: Boolean,
) {
    lateinit var dialogs: DialogHost

    val pal: Palette get() = ui.pal
    val allApps = ArrayList<AppItem>()
    val labels = HashMap<String, String>()
    val selected = LinkedHashSet<String>()

    /** What the framework reports to this process. Null means the module is not active here. */
    var live: FrameworkInfo? = null

    /** The last root sync, cached across restarts. */
    var snapshot: RootSnapshot? = null
    var syncing = false

    private val selectionListeners = ArrayList<() -> Unit>()
    private val syncListeners = ArrayList<() -> Unit>()

    /** Called whenever a root sync starts or ends. */
    fun addSyncListener(listener: () -> Unit) {
        syncListeners.add(listener)
    }

    fun config(): Config = Config.from(prefs)

    fun engine(): PolicyEngine = EngineResolver.resolve(activity, uiPrefs, live != null)

    val caps: Capabilities get() = engine().capabilities

    /** Vector reports the module active, or this is a command build whose watcher is on. */
    val running: Boolean get() = live != null || (Variant.isCommand && CommandState(activity).enabled)

    /** Version name of this build, such as "2.5.0". */
    fun version(): String = try {
        @Suppress("DEPRECATION")
        activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "?"
    } catch (_: Throwable) {
        "?"
    }

    fun dialog(): DialogBuilder = DialogBuilder(dialogs, activity)

    fun labelOf(pkg: String): String = when (pkg) {
        "android" -> activity.getString(R.string.sf_label)
        else -> labels[pkg] ?: pkg
    }

    fun addSelectionListener(listener: () -> Unit) {
        selectionListeners.add(listener)
    }

    fun notifySelection() {
        for (listener in selectionListeners) listener()
    }

    fun saveSelection() {
        // Force-fullscreen only makes sense for selected apps, so deselecting also clears it.
        val fullscreen = HashSet(prefs.getStringSet(Prefs.KEY_FULLSCREEN, emptySet()) ?: emptySet())
        val trimmed = fullscreen.filter { it in selected }.toSet()
        val edge = HashSet(prefs.getStringSet(Prefs.KEY_EDGE, emptySet()) ?: emptySet())
        val edgeTrimmed = edge.filter { it in selected }.toSet()
        val transparent = HashSet(prefs.getStringSet(Prefs.KEY_TRANSPARENT, emptySet()) ?: emptySet())
        val transparentTrimmed = transparent.filter { it in selected }.toSet()
        val editor = prefs.edit().putStringSet(Prefs.KEY_TARGETS, HashSet(selected))
        if (transparentTrimmed.size != transparent.size) editor.putStringSet(Prefs.KEY_TRANSPARENT, transparentTrimmed)
        if (trimmed.size != fullscreen.size) editor.putStringSet(Prefs.KEY_FULLSCREEN, trimmed)
        if (edgeTrimmed.size != edge.size) editor.putStringSet(Prefs.KEY_EDGE, edgeTrimmed)
        editor.apply()
    }

    fun isFullscreen(pkg: String): Boolean =
        pkg in (prefs.getStringSet(Prefs.KEY_FULLSCREEN, emptySet()) ?: emptySet())

    /** Turns force-fullscreen on or off for an app. Turning it on also selects the app. */
    fun setFullscreen(pkg: String, on: Boolean) {
        val set = HashSet(prefs.getStringSet(Prefs.KEY_FULLSCREEN, emptySet()) ?: emptySet())
        if (on) {
            set.add(pkg)
            if (selected.add(pkg)) {
                prefs.edit().putStringSet(Prefs.KEY_TARGETS, HashSet(selected)).putStringSet(Prefs.KEY_FULLSCREEN, set).apply()
                return
            }
        } else {
            set.remove(pkg)
        }
        prefs.edit().putStringSet(Prefs.KEY_FULLSCREEN, set).apply()
    }

    fun isTransparent(pkg: String): Boolean =
        pkg in (prefs.getStringSet(Prefs.KEY_TRANSPARENT, emptySet()) ?: emptySet())

    /** Turns the transparent bar on or off for an app. Turning it on also selects the app and clears its edge and fullscreen flags. */
    fun setTransparent(pkg: String, on: Boolean) {
        val set = HashSet(prefs.getStringSet(Prefs.KEY_TRANSPARENT, emptySet()) ?: emptySet())
        if (!on) {
            if (set.remove(pkg)) prefs.edit().putStringSet(Prefs.KEY_TRANSPARENT, set).apply()
            return
        }
        set.add(pkg)
        selected.add(pkg)
        val edge = HashSet(prefs.getStringSet(Prefs.KEY_EDGE, emptySet()) ?: emptySet()).also { it.remove(pkg) }
        val full = HashSet(prefs.getStringSet(Prefs.KEY_FULLSCREEN, emptySet()) ?: emptySet()).also { it.remove(pkg) }
        prefs.edit()
            .putStringSet(Prefs.KEY_TARGETS, HashSet(selected))
            .putStringSet(Prefs.KEY_EDGE, edge)
            .putStringSet(Prefs.KEY_FULLSCREEN, full)
            .putStringSet(Prefs.KEY_TRANSPARENT, set)
            .apply()
    }

    fun isEdge(pkg: String): Boolean =
        pkg in (prefs.getStringSet(Prefs.KEY_EDGE, emptySet()) ?: emptySet())

    /** Turns edge to edge on or off for an app. Turning it on also selects the app. */
    fun setEdge(pkg: String, on: Boolean) {
        val set = HashSet(prefs.getStringSet(Prefs.KEY_EDGE, emptySet()) ?: emptySet())
        if (on) {
            set.add(pkg)
            if (selected.add(pkg)) {
                prefs.edit().putStringSet(Prefs.KEY_TARGETS, HashSet(selected)).putStringSet(Prefs.KEY_EDGE, set).apply()
                return
            }
        } else {
            set.remove(pkg)
        }
        prefs.edit().putStringSet(Prefs.KEY_EDGE, set).apply()
    }

    fun reloadSelection() {
        selected.clear()
        selected.addAll(prefs.getStringSet(Prefs.KEY_TARGETS, emptySet()) ?: emptySet())
    }

    /** Runs [work] off the main thread and delivers the result on it, unless the screen is gone. */
    fun <T> background(work: () -> T, done: (Result<T>) -> Unit) {
        Thread {
            val result = runCatching { work() }
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) done(result)
            }
        }.start()
    }

    /** Asks the root backend for Vector's version and scope, then updates the cached snapshot. */
    fun syncRuntime(onDone: () -> Unit) {
        if (syncing) return
        syncing = true
        onDone()
        for (listener in syncListeners) listener()
        background({ controller.syncRuntime() }) { result ->
            syncing = false
            val value = result.getOrNull()
            if (value == null && Variant.isCommand) {
                ui.toast(if (uiPrefs.execUid >= 0) R.string.runtime_sync_done else R.string.runtime_sync_failed)
            } else if (value == null) {
                ui.toast(R.string.runtime_sync_failed)
            } else {
                uiPrefs.saveSnapshot(value)
                snapshot = value
                ui.toast(R.string.runtime_sync_done)
            }
            onDone()
            for (listener in syncListeners) listener()
            notifySelection()
        }
    }
}
