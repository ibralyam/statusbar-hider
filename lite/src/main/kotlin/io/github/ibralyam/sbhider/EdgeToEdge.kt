package io.github.ibralyam.sbhider

import android.app.Activity
import android.os.Build
import android.view.View
import android.view.Window

/**
 * E1. Per app edge to edge: the app is laid out behind the status and navigation bars, and the bars
 * turn transparent. Apps that target Android 15 or newer already do this. Older apps, and apps that
 * opted out, get it here. Content that ignores insets will run under the bars, which is the point.
 */
internal object EdgeToEdge {
    @Volatile var enabled = false

    private const val API_Q = 29
    private const val API_R = 30
    private const val API_V = 35
    private const val TRANSPARENT = 0
    private const val FLAG_DRAWS_BAR_BACKGROUNDS = 0x80000000.toInt()
    private const val FLAG_TRANSLUCENT_STATUS = 0x04000000
    private const val FLAG_TRANSLUCENT_NAVIGATION = 0x08000000

    @Suppress("DEPRECATION")
    private const val LEGACY_FLAGS = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION

    /** Stops the app from turning the bars opaque or fitting itself inside them again. */
    fun install(engine: Engine) {
        enabled = true
        var count = 0
        val classes = ArrayList<Class<*>>()
        classes.add(Window::class.java)
        try {
            classes.add(Class.forName("com.android.internal.policy.PhoneWindow"))
        } catch (_: Throwable) {
        }
        for (cls in classes) {
            count += engine.hookAll(cls, "setStatusBarColor", before("Window.setStatusBarColor") { it.args[0] = TRANSPARENT })
            count += engine.hookAll(cls, "setNavigationBarColor", before("Window.setNavigationBarColor") { it.args[0] = TRANSPARENT })
            count += engine.hookAll(cls, "setDecorFitsSystemWindows", before("Window.setDecorFitsSystemWindows") { it.args[0] = false })
            count += engine.hookAll(cls, "setNavigationBarContrastEnforced", before("Window.setNavigationBarContrastEnforced") { it.args[0] = false })
            count += engine.hookAll(cls, "setStatusBarContrastEnforced", before("Window.setStatusBarContrastEnforced") { it.args[0] = false })
        }
        check(count > 0) { "no Window bar setter could be hooked" }
    }

    /** Applies the mode to a window now. Called with the rest of the lifecycle enforcement. */
    @Suppress("DEPRECATION")
    fun apply(activity: Activity) {
        if (!enabled) return
        val window = activity.window ?: return
        try {
            window.addFlags(FLAG_DRAWS_BAR_BACKGROUNDS)
            window.clearFlags(FLAG_TRANSLUCENT_STATUS or FLAG_TRANSLUCENT_NAVIGATION)
            window.statusBarColor = TRANSPARENT
            window.navigationBarColor = TRANSPARENT
            if (Build.VERSION.SDK_INT >= API_Q) window.isNavigationBarContrastEnforced = false
            if (Build.VERSION.SDK_INT >= API_V) {
                try {
                    Window::class.java.getMethod("setStatusBarContrastEnforced", java.lang.Boolean.TYPE).invoke(window, false)
                } catch (_: Throwable) {
                }
            }
            if (Build.VERSION.SDK_INT >= API_R) {
                window.setDecorFitsSystemWindows(false)
            } else {
                val decor = window.decorView
                decor.systemUiVisibility = decor.systemUiVisibility or LEGACY_FLAGS
            }
        } catch (t: Throwable) {
            SbLog.e("edgeToEdge", t)
        }
    }
}
