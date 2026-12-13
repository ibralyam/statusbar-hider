package io.github.ibralyam.sbhider

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge

/** Reads the module settings through XSharedPreferences. Isolated so a missing class fails safe. */
internal object LegacyConfig {
    fun load(): Config {
        val sp = XSharedPreferences(Prefs.MODULE_PKG, Prefs.FILE)
        sp.reload()
        return Config.from(sp)
    }
}

/** Hooking backend for the legacy Xposed API (82). */
internal class LegacyEngine : Engine {
    override val name = "legacy"

    override fun log(message: String) {
        XposedBridge.log(message)
    }

    private fun callback(hook: Hook): XC_MethodHook = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            val call = Call(param.thisObject, param.args)
            hook.before(call)
            if (call.skipOriginal) param.result = call.result
        }

        override fun afterHookedMethod(param: MethodHookParam) {
            val original = param.result
            val call = Call(param.thisObject, param.args)
            call.result = original
            hook.after(call)
            if (call.result !== original) param.result = call.result
        }
    }

    override fun hookAll(cls: Class<*>, methodName: String, hook: Hook): Int =
        XposedBridge.hookAllMethods(cls, methodName, callback(hook)).size

    override fun hookMethod(
        cls: Class<*>,
        methodName: String,
        paramTypes: Array<Class<*>>,
        hook: Hook,
    ): Boolean {
        val method = try {
            cls.getDeclaredMethod(methodName, *paramTypes)
        } catch (_: NoSuchMethodException) {
            return false
        }
        XposedBridge.hookMethod(method, callback(hook))
        return true
    }

    override fun loadConfig(): Config = try {
        LegacyConfig.load()
    } catch (t: Throwable) {
        SbLog.e("config.legacy", t)
        Config.EMPTY
    }

    override fun frameworkInfo(): FrameworkInfo = try {
        FrameworkInfo(null, null, null, XposedBridge.getXposedVersion(), "legacy")
    } catch (t: Throwable) {
        SbLog.e("framework.legacy", t)
        FrameworkInfo(null, null, null, null, "legacy")
    }
}
