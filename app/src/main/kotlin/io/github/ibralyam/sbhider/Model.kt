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

    fun config(): Config = Config.from(prefs)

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
        prefs.edit().putStringSet(Prefs.KEY_TARGETS, HashSet(selected)).apply()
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
        background({ controller.syncRuntime() }) { result ->
            syncing = false
            val value = result.getOrNull()
            if (value == null) {
                ui.toast(R.string.runtime_sync_failed)
            } else {
                uiPrefs.saveSnapshot(value)
                snapshot = value
                ui.toast(R.string.runtime_sync_done)
            }
            onDone()
            notifySelection()
        }
    }
}
