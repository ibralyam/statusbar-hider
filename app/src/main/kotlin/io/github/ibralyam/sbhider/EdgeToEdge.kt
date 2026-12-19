package io.github.ibralyam.sbhider

import android.app.Activity
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsets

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
        hookInsets(engine)
    }

    /**
     * Apps that draw their own black spacer read the top inset and pad by it. With the bars hidden
     * the cutout inset is still reported, so the black strip stays. Strip the top status bar and cutout
     * values before the view tree sees them, so the content really runs under the camera hole.
     */
    private fun hookInsets(engine: Engine) {
        val hooked = engine.hookMethod(
            View::class.java,
            "dispatchApplyWindowInsets",
            Reflect.types(WindowInsets::class.java),
            before("View.dispatchApplyWindowInsets") { call ->
                val insets = call.args.getOrNull(0) as? WindowInsets ?: return@before
                call.args[0] = stripTop(insets)
            },
        )
        check(hooked) { "View.dispatchApplyWindowInsets not found" }
    }

    @Suppress("DEPRECATION")
    private fun stripTop(insets: WindowInsets): WindowInsets {
        if (Build.VERSION.SDK_INT >= API_R) {
            val top = insets.getInsets(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
            if (top == 0 && insets.displayCutout == null) return insets
            val none = android.graphics.Insets.NONE
            val builder = WindowInsets.Builder(insets)
            builder.setInsets(WindowInsets.Type.statusBars(), none)
            builder.setInsetsIgnoringVisibility(WindowInsets.Type.statusBars(), none)
            builder.setDisplayCutout(null)
            return builder.build()
        }
        if (insets.systemWindowInsetTop == 0) return insets
        return insets.replaceSystemWindowInsets(insets.systemWindowInsetLeft, 0, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
    }

    /** Applies the mode as the activity starts, resumes and gains focus. Used when nothing is hidden. */
    fun hookLifecycle(engine: Engine) {
        val activity = Activity::class.java
        var count = 0
        if (engine.hookMethod(activity, "onPostCreate", Reflect.types(android.os.Bundle::class.java), after("Activity.onPostCreate") { apply(it.thisObject as Activity) })) count++
        if (engine.hookMethod(activity, "onResume", Reflect.types(), after("Activity.onResume") { apply(it.thisObject as Activity) })) count++
        if (engine.hookMethod(
                activity,
                "onWindowFocusChanged",
                Reflect.types(java.lang.Boolean.TYPE),
                after("Activity.onWindowFocusChanged") { if (it.args[0] == true) apply(it.thisObject as Activity) },
            )
        ) count++
        check(count > 0) { "no Activity lifecycle method could be hooked" }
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
