package io.github.ibralyam.sbhider

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.callbacks.XC_LoadPackage

/** Legacy entry point (Xposed API 82), registered in assets/xposed_init. */
class HookEntry : IXposedHookLoadPackage {

    private val engine by lazy { LegacyEngine() }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        try {
            when (lpparam.packageName) {
                Prefs.MODULE_PKG -> Core.onSelf(engine, lpparam.classLoader)
                "android" -> {
                    if (lpparam.processName == "android") {
                        Core.onSystemServer(engine, lpparam.classLoader)
                    }
                }
                else -> Core.onAppProcess(engine, lpparam.packageName)
            }
        } catch (t: Throwable) {
            SbLog.e("legacy.entry:${lpparam.packageName}", t)
        }
    }
}
