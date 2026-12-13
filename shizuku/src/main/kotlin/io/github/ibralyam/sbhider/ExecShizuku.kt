package io.github.ibralyam.sbhider

import android.app.Activity

/**
 * Shizuku backend. Every call goes through reflection, so a build without the Shizuku API still
 * compiles and reports "not bundled" instead of crashing. Commands run as the uid Shizuku runs as,
 * which is shell (2000) when it was started over adb and root (0) when it was started with root.
 */
internal object ShizukuExecutor : Executor {
    override val mode = ExecMode.SHIZUKU

    private const val CLASS = "rikka.shizuku.Shizuku"
    private const val GRANTED = 0

    private fun api(): Class<*>? = try {
        Class.forName(CLASS)
    } catch (_: Throwable) {
        null
    }

    fun bundled(): Boolean = api() != null

    fun running(): Boolean = try {
        api()?.getMethod("pingBinder")?.invoke(null) as? Boolean ?: false
    } catch (_: Throwable) {
        false
    }

    fun granted(): Boolean = try {
        (api()?.getMethod("checkSelfPermission")?.invoke(null) as? Int) == GRANTED
    } catch (_: Throwable) {
        false
    }

    /** Shows Shizuku's own permission dialog. Safe to call when nothing is installed. */
    fun requestPermission(activity: Activity, code: Int) {
        try {
            api()?.getMethod("requestPermission", Int::class.javaPrimitiveType)?.invoke(null, code)
        } catch (_: Throwable) {
        }
    }

    override fun run(command: String, timeoutMs: Long): ExecResult {
        val cls = api() ?: return ExecResult.unavailable("Shizuku API is not bundled in this build")
        return try {
            if (!running()) return ExecResult.unavailable("Shizuku is not running")
            if (!granted()) return ExecResult.unavailable("Shizuku permission denied")
            val method = cls.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java,
            )
            method.isAccessible = true
            val process = method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
            collectProcess(process, timeoutMs)
        } catch (t: Throwable) {
            ExecResult.unavailable(t.cause?.message ?: t.message ?: "Shizuku call failed")
        }
    }
}
