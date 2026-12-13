package io.github.ibralyam.sbhider

import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.lang.reflect.Executable
import java.lang.reflect.Modifier

/**
 * Modern entry point (libxposed API 101+), registered in META-INF/xposed/java_init.list.
 * Frameworks that only know the legacy API ignore this class and use HookEntry instead.
 */
class ModernModule : XposedModule() {

    private val engine = ModernEngine(this)

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        try {
            val pkg = param.packageName
            when (pkg) {
                "android" -> Unit
                Prefs.MODULE_PKG -> Core.onSelf(engine, param.classLoader)
                else -> Core.onAppProcess(engine, pkg)
            }
        } catch (t: Throwable) {
            SbLog.e("modern.onPackageReady", t)
        }
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        try {
            Core.onSystemServer(engine, param.classLoader)
        } catch (t: Throwable) {
            SbLog.e("modern.onSystemServerStarting", t)
        }
    }
}

/** Hooking backend for the modern libxposed API. */
internal class ModernEngine(private val module: XposedModule) : Engine {
    override val name = "modern"

    override fun log(message: String) {
        module.log(Log.INFO, "SBHider", message)
    }

    override fun hookAll(cls: Class<*>, methodName: String, hook: Hook): Int {
        var count = 0
        for (method in cls.declaredMethods) {
            if (method.name != methodName) continue
            if (Modifier.isAbstract(method.modifiers) || Modifier.isNative(method.modifiers)) continue
            if (hookExecutable(method, hook)) count++
        }
        return count
    }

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
        return hookExecutable(method, hook)
    }

    private fun hookExecutable(executable: Executable, hook: Hook): Boolean = try {
        module.hook(executable).intercept { chain -> dispatch(chain, hook) }
        true
    } catch (t: Throwable) {
        SbLog.e("modern.hook:${executable.name}", t)
        false
    }

    private fun dispatch(chain: XposedInterface.Chain, hook: Hook): Any? {
        val count = chain.executable.parameterCount
        val args = arrayOfNulls<Any>(count)
        for (i in 0 until count) {
            args[i] = chain.getArg(i)
        }
        val call = Call(chain.thisObject, args)
        hook.before(call)
        val result: Any? = if (call.skipOriginal) call.result else chain.proceed(args)
        call.result = result
        hook.after(call)
        return call.result
    }

    /**
     * Prefers the framework's remote preferences. The manager screen writes a world-readable
     * preferences file, so fall back to XSharedPreferences when remote preferences are empty.
     */
    override fun loadConfig(): Config {
        try {
            val remote = module.getRemotePreferences(Prefs.FILE)
            if (remote != null && remote.contains(Prefs.KEY_TARGETS)) return Config.from(remote)
        } catch (t: Throwable) {
            SbLog.e("config.remote", t)
        }
        return try {
            LegacyConfig.load()
        } catch (t: Throwable) {
            SbLog.e("config.fallback", t)
            Config.EMPTY
        }
    }

    /** Reflection keeps this compile-safe if a libxposed release renames a getter. */
    override fun frameworkInfo(): FrameworkInfo {
        val name = Reflect.callNoArg(module, "getFrameworkName") as? String
        val version = Reflect.callNoArg(module, "getFrameworkVersion") as? String
        val code = (Reflect.callNoArg(module, "getFrameworkVersionCode") as? Number)?.toLong()
        val api = (Reflect.callNoArg(module, "getApiVersion") as? Number)?.toInt()
        return FrameworkInfo(name, version, code, api, "modern")
    }
}
