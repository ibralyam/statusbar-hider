package io.github.ibralyam.sbhider

import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * L6. Auto-hide watchdog for the transient status bar, installed in system_server.
 *
 * Whenever InsetsPolicy shows a transient bar for a target app, a hide is scheduled after the
 * configured delay (default 3000 ms). This does not depend on the SystemUI timer, which OEMs
 * may change. Requires Android 11+ (InsetsPolicy does not exist before). Every internal member
 * is read through reflection with fallback names. If something is missing, this layer turns
 * itself off and logs the reason. The app-process layers keep working.
 */
internal object SystemServerHooks {

    private const val API_R = 30

    private val hideMethodNames = arrayOf("hideTransient", "abortTransient")
    private val installed = AtomicBoolean(false)
    private val pending = AtomicReference<Runnable?>(null)

    private val worker: Handler by lazy {
        val thread = HandlerThread("sbhider-autohide")
        thread.start()
        Handler(thread.looper)
    }

    fun install(engine: Engine, loader: ClassLoader) {
        val sdk = Build.VERSION.SDK_INT
        if (sdk < API_R) {
            SbLog.i("system: api=$sdk has no InsetsPolicy, watchdog off (the OS handles auto-hide)")
            return
        }
        if (!installed.compareAndSet(false, true)) return
        SbLog.enabled = engine.loadConfig().logging

        try {
            NotifHooks.install(engine, loader)
        } catch (t: Throwable) {
            SbLog.e("system.notif", t)
        }

        val policy = Reflect.classOrNull(loader, "com.android.server.wm.InsetsPolicy")
        if (policy == null) {
            SbLog.i("system: InsetsPolicy not found (api=$sdk), watchdog off")
            return
        }
        val hide = findHideMethod(policy)
        if (hide == null) {
            SbLog.i("system: no hide-transient method (api=$sdk), watchdog off")
            return
        }
        val count = engine.hookAll(
            policy,
            "showTransient",
            after("InsetsPolicy.showTransient") { call ->
                val instance = call.thisObject ?: return@after
                onTransientShown(engine, instance, hide)
            },
        )
        SbLog.i("system: api=$sdk engine=${engine.name} hide=${hide.name} showTransient=$count")
    }

    private fun findHideMethod(policy: Class<*>): Method? {
        val exact = Reflect.findNoArgMethod(policy, *hideMethodNames)
        if (exact != null) return exact
        val fuzzy = policy.declaredMethods.firstOrNull {
            it.parameterCount == 0 &&
                (it.name.startsWith("hideTransient") || it.name.startsWith("abortTransient"))
        }
        fuzzy?.isAccessible = true
        return fuzzy
    }

    @Volatile
    private var cachedConfig: Config = Config.EMPTY

    @Volatile
    private var cachedAt = 0L

    /** Reads the settings file at most every 2 seconds. Keeps file I/O short inside the WM lock. */
    fun config(engine: Engine): Config {
        val now = System.currentTimeMillis()
        if (now - cachedAt > 2000L) {
            cachedConfig = engine.loadConfig()
            SbLog.enabled = cachedConfig.logging
            cachedAt = now
        }
        return cachedConfig
    }

    /** Runs inside the window manager lock (showTransient is called under mGlobalLock). */
    private fun onTransientShown(engine: Engine, policy: Any, hide: Method) {
        val config = config(engine)
        if (!config.systemWatchdog) return
        val pkg = focusedPackage(policy) ?: return
        if (pkg !in config.targets) return
        val lock = lockOf(policy) ?: return

        val task = Runnable { fire(engine, policy, hide, lock) }
        pending.getAndSet(task)?.let { worker.removeCallbacks(it) }
        worker.postDelayed(task, config.autohideMs)
    }

    private fun fire(engine: Engine, policy: Any, hide: Method, lock: Any) {
        try {
            val targets = config(engine).targets
            synchronized(lock) {
                if (!isTransientShowing(policy)) return
                val pkg = focusedPackage(policy) ?: return
                if (pkg !in targets) return
                hide.invoke(policy)
            }
        } catch (t: Throwable) {
            SbLog.e("system.fire", t)
        }
    }

    private fun displayContent(policy: Any): Any? = Reflect.getField(policy, "mDisplayContent")

    private fun lockOf(policy: Any): Any? {
        val dc = displayContent(policy) ?: return null
        val service = Reflect.getField(dc, "mWmService", "mService") ?: return null
        return Reflect.getField(service, "mGlobalLock")
    }

    private fun focusedPackage(policy: Any): String? {
        val dc = displayContent(policy) ?: return null
        val focus = Reflect.getField(dc, "mCurrentFocus") ?: return null
        return Reflect.callNoArg(focus, "getOwningPackage") as? String
    }

    /** mShowingTransientTypes is an Int bitmask or an android.util.IntArray depending on version. */
    private fun isTransientShowing(policy: Any): Boolean {
        return try {
            when (val value = Reflect.getField(policy, "mShowingTransientTypes")) {
                null -> true
                is Int -> value != 0
                else -> (Reflect.callNoArg(value, "size") as? Int ?: 1) > 0
            }
        } catch (_: Throwable) {
            true
        }
    }
}
