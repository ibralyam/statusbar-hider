package io.github.ibralyam.sbhider

import android.app.Activity
import android.graphics.Insets
import android.os.Build
import android.view.WindowInsets

/**
 * Hooks that need Android 11+ (API 30) classes: WindowInsetsController, WindowInsets.Type and
 * the internal InsetsController. This object is only touched after an SDK_INT >= 30 check.
 */
internal object InsetsHooks {

    // Transient-by-swipe behavior: BEHAVIOR_SHOW_BARS_BY_SWIPE (1) on API 30,
    // BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE (2) on API 31+.
    private fun transientBehavior(): Int = if (Build.VERSION.SDK_INT >= 31) 2 else 1

    fun hideStatusBars(activity: Activity) {
        val controller = activity.window?.insetsController ?: return
        controller.systemBarsBehavior = transientBehavior()
        controller.hide(WindowInsets.Type.statusBars())
    }

    /**
     * L2. Removes the statusBars() bit from show() requests made by the app. Navigation bar and
     * IME bits still pass through. The swipe from the top edge is handled in system_server and
     * does not call show() from the app side, so the real gesture keeps working.
     * hookAll covers the signature differences between Android versions.
     */
    fun hookShow(engine: Engine) {
        val controller = Class.forName("android.view.InsetsController")
        val count = engine.hookAll(
            controller,
            "show",
            before("InsetsController.show") { call ->
                val types = call.args.getOrNull(0) as? Int ?: return@before
                val status = WindowInsets.Type.statusBars()
                if (types and status == 0) return@before
                val rest = types and status.inv()
                if (rest == 0) {
                    call.returnEarly(null)
                } else {
                    call.args[0] = rest
                }
            },
        )
        check(count > 0) { "InsetsController.show not found" }
    }

    /** L2. Keep system bars transient so a bar shown by swipe does not stay on screen. */
    fun hookBehavior(engine: Engine) {
        val controller = Class.forName("android.view.InsetsController")
        val count = engine.hookAll(
            controller,
            "setSystemBarsBehavior",
            before("InsetsController.setSystemBarsBehavior") { call ->
                call.args[0] = transientBehavior()
            },
        )
        check(count > 0) { "InsetsController.setSystemBarsBehavior not found" }
    }

    /**
     * L5. While the status bar is hidden, getInsets(statusBars()) returns 0 and apps that only
     * read that value put their UI under the camera hole. Report the display cutout height
     * instead. Devices without a cutout are not affected (safeInsetTop is 0).
     */
    fun hookCutoutPadding(engine: Engine) {
        val hooked = engine.hookMethod(
            WindowInsets::class.java,
            "getInsets",
            Reflect.types(Int::class.javaPrimitiveType!!),
            after("WindowInsets.getInsets") { call ->
                val mask = call.args[0] as Int
                if (mask and WindowInsets.Type.statusBars() == 0) return@after
                if (mask and WindowInsets.Type.displayCutout() != 0) return@after
                val current = call.result as? Insets ?: return@after
                if (current.top != 0) return@after
                val cutoutTop = (call.thisObject as WindowInsets).displayCutout?.safeInsetTop ?: 0
                if (cutoutTop > 0) {
                    call.result = Insets.of(current.left, cutoutTop, current.right, current.bottom)
                }
            },
        )
        check(hooked) { "WindowInsets.getInsets not found" }
    }
}
