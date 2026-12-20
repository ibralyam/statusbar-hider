package io.github.ibralyam.sbhider

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hooks installed in each target app process (Android 8.1 / API 27 up to Android 17 / API 37).
 *
 * Everything that needs Android 11+ classes lives in [InsetsHooks] and is only touched after an
 * SDK_INT check, so older devices never load those classes. Each layer is installed on its own:
 * one failure (for example a method renamed by an OEM) never disables the other layers.
 */
internal object AppProcessHooks {

    private const val API_P = 28
    private const val API_R = 30

    private const val TYPE_BASE_APPLICATION = WindowManager.LayoutParams.TYPE_BASE_APPLICATION
    private const val FLAG_FULLSCREEN = WindowManager.LayoutParams.FLAG_FULLSCREEN

    // layoutInDisplayCutoutMode values. ALWAYS only exists on API 30+, SHORT_EDGES on API 28+.
    private const val CUTOUT_SHORT_EDGES = 1
    private const val CUTOUT_ALWAYS = 3

    @Suppress("DEPRECATION")
    private const val UI_FLAGS = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY

    /** Force fullscreen: the same plus hidden navigation bar, laid out edge to edge. */
    @Suppress("DEPRECATION")
    private const val UI_FLAGS_FULL = UI_FLAGS or
        View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION

    private val installed = AtomicBoolean(false)

    fun install(engine: Engine, pkg: String) {
        val config = engine.loadConfig()
        SbLog.enabled = config.logging
        if (config.targets.isEmpty()) {
            Heartbeat.line = "$pkg api=${Build.VERSION.SDK_INT} settings=EMPTY (the hooks could not read the module settings)"
            Heartbeat.hook(engine)
            return
        }
        if (config.transparentFor(pkg)) {
            installTransparent(engine, pkg, config)
            return
        }
        if (pkg !in config.targets) return
        if (!installed.compareAndSet(false, true)) return

        val sdk = Build.VERSION.SDK_INT
        val forceCutout = config.forceCutoutFor(pkg)
        val keepPadding = config.cutoutPaddingFor(pkg)
        val fullscreen = config.fullscreenFor(pkg)
        val report = StringBuilder()

        fun step(name: String, block: () -> Unit) {
            try {
                block()
                report.append(" +").append(name)
            } catch (t: Throwable) {
                report.append(" -").append(name)
                SbLog.e("$name@$pkg", t)
            }
        }

        step("layoutParams") { hookLayoutParams(engine, forceCutout || config.edgeFor(pkg)) }
        if (sdk >= API_R) {
            step("insetsShow") { InsetsHooks.hookShow(engine, fullscreen) }
            step("behavior") { InsetsHooks.hookBehavior(engine) }
        }
        if (config.edgeFor(pkg)) step("edgeToEdge") { EdgeToEdge.install(engine) }
        step("lifecycle") { hookActivityLifecycle(engine, fullscreen) }
        step("legacyFlags") { hookLegacyFlags(engine, fullscreen) }
        if (sdk >= API_R && config.tapReveal) {
            step("tapReveal") { NotifReveal.installTap(engine, fullscreen, config.autohideMs) }
        }
        if (sdk >= API_R && config.notifReveal) {
            step("notifReveal") { NotifReveal.install(engine, fullscreen) }
        }
        if (sdk >= API_R && keepPadding && !config.edgeFor(pkg)) {
            step("cutoutPadding") { InsetsHooks.hookCutoutPadding(engine) }
        }

        val text = "$pkg api=$sdk engine=${engine.name} cutout=$forceCutout padding=$keepPadding fullscreen=$fullscreen edge=${config.edgeFor(pkg)} targets=${config.targets.size}:$report"
        SbLog.i(text)
        Heartbeat.line = text
        Heartbeat.hook(engine)
    }

    /** Transparent status bar only. Nothing is hidden. The app is drawn behind the visible bars. */
    private fun installTransparent(engine: Engine, pkg: String, config: Config) {
        if (!installed.compareAndSet(false, true)) return
        val report = StringBuilder()
        fun step(name: String, block: () -> Unit) {
            try {
                block()
                report.append(" +").append(name)
            } catch (t: Throwable) {
                report.append(" -").append(name)
                SbLog.e("$name@$pkg", t)
            }
        }
        step("layoutParams") { hookCutoutOnly(engine) }
        step("edgeToEdge") { EdgeToEdge.install(engine) }
        step("lifecycle") { EdgeToEdge.hookLifecycle(engine) }
        val text = "$pkg api=${Build.VERSION.SDK_INT} engine=${engine.name} transparent=true targets=${config.targets.size}:$report"
        SbLog.i(text)
        Heartbeat.line = text
        Heartbeat.hook(engine)
    }

    private fun hookCutoutOnly(engine: Engine) {
        if (Build.VERSION.SDK_INT < API_P) return
        val count = engine.hookAll(
            Class.forName("android.view.ViewRootImpl"),
            "setLayoutParams",
            before("ViewRootImpl.setLayoutParams") { call ->
                val params = call.args.getOrNull(0) as? WindowManager.LayoutParams ?: return@before
                if (params.type != TYPE_BASE_APPLICATION) return@before
                params.layoutInDisplayCutoutMode =
                    if (Build.VERSION.SDK_INT >= API_R) CUTOUT_ALWAYS else CUTOUT_SHORT_EDGES
            },
        )
        check(count > 0) { "ViewRootImpl.setLayoutParams not found" }
    }

    /**
     * L1. Single point where every window attribute change passes before it reaches system_server
     * (Window.setFlags, setAttributes, updateViewLayout all end in ViewRootImpl.setLayoutParams).
     * Forcing FLAG_FULLSCREEN here stops per-page flag resets. Forcing the cutout mode here
     * prevents a black bar in the notch area.
     */
    private fun hookLayoutParams(engine: Engine, forceCutout: Boolean) {
        val viewRootImpl = Class.forName("android.view.ViewRootImpl")
        val count = engine.hookAll(
            viewRootImpl,
            "setLayoutParams",
            before("ViewRootImpl.setLayoutParams") { call ->
                val params = call.args.getOrNull(0) as? WindowManager.LayoutParams ?: return@before
                if (params.type != TYPE_BASE_APPLICATION) return@before
                if (!NotifReveal.active) params.flags = params.flags or FLAG_FULLSCREEN
                if (forceCutout && Build.VERSION.SDK_INT >= API_P) {
                    params.layoutInDisplayCutoutMode =
                        if (Build.VERSION.SDK_INT >= API_R) CUTOUT_ALWAYS else CUTOUT_SHORT_EDGES
                }
            },
        )
        check(count > 0) { "ViewRootImpl.setLayoutParams not found" }
    }

    /** Hide at start and enforce again on resume and focus changes. */
    private fun hookActivityLifecycle(engine: Engine, fullscreen: Boolean) {
        val activity = Activity::class.java
        var count = 0
        if (engine.hookMethod(
                activity,
                "onPostCreate",
                Reflect.types(Bundle::class.java),
                after("Activity.onPostCreate") { enforce(it.thisObject as Activity, fullscreen) },
            )
        ) count++
        if (engine.hookMethod(
                activity,
                "onResume",
                Reflect.types(),
                after("Activity.onResume") { enforce(it.thisObject as Activity, fullscreen) },
            )
        ) count++
        if (engine.hookMethod(
                activity,
                "onWindowFocusChanged",
                Reflect.types(java.lang.Boolean.TYPE),
                after("Activity.onWindowFocusChanged") {
                    if (it.args[0] == true) enforce(it.thisObject as Activity, fullscreen)
                },
            )
        ) count++
        check(count > 0) { "no Activity lifecycle method could be hooked" }
    }

    private fun enforce(activity: Activity, fullscreen: Boolean) {
        EdgeToEdge.apply(activity)
        // During a notification reveal the bar stays until the timer hides it.
        if (NotifReveal.active) return
        try {
            if (Build.VERSION.SDK_INT >= API_R) {
                InsetsHooks.hideBars(activity, fullscreen)
            } else {
                legacyHide(activity, fullscreen)
            }
        } catch (t: Throwable) {
            SbLog.e("enforce", t)
        }
    }

    /** Android 8.1 to 10: no WindowInsetsController, so use the legacy flags. */
    @Suppress("DEPRECATION")
    private fun legacyHide(activity: Activity, fullscreen: Boolean) {
        val window = activity.window ?: return
        window.addFlags(FLAG_FULLSCREEN)
        val decor = window.decorView
        decor.systemUiVisibility = decor.systemUiVisibility or (if (fullscreen) UI_FLAGS_FULL else UI_FLAGS)
    }

    /** L4. Legacy SYSTEM_UI_FLAG_* path, still used by many older apps and WebView pages. */
    @Suppress("DEPRECATION")
    private fun hookLegacyFlags(engine: Engine, fullscreen: Boolean) {
        val flags = if (fullscreen) UI_FLAGS_FULL else UI_FLAGS
        val hooked = engine.hookMethod(
            View::class.java,
            "setSystemUiVisibility",
            Reflect.types(Int::class.javaPrimitiveType!!),
            before("View.setSystemUiVisibility") { call ->
                if (!NotifReveal.active) call.args[0] = (call.args[0] as Int) or flags
            },
        )
        check(hooked) { "View.setSystemUiVisibility not found" }
    }
}
