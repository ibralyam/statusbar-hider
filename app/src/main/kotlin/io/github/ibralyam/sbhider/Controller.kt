package io.github.ibralyam.sbhider

import android.app.ActivityManager
import android.content.Context

/** A finished action with a message that is ready to show. */
internal class Outcome(val ok: Boolean, val message: String)

/**
 * Everything that acts on the system: restart, log export, runtime sync. It owns no views.
 * All functions block, so the UI calls them from a background thread.
 */
internal class Controller(private val context: Context, private val uiPrefs: UiPrefs) {

    private val packagePattern = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

    /** Packages that are never force-stopped: the framework, SystemUI and this app. */
    private val protectedPackages = setOf("android", "system", "com.android.systemui")

    val mode: ExecMode get() = uiPrefs.execMode

    private val executor: Executor get() = ExecBackends.resolve(uiPrefs.execMode)

    fun syncRuntime(): RootSnapshot? = RuntimeProbe.rootSync(context, executor)

    fun restartSystemUi(): Outcome {
        val result = executor.run(
            "killall com.android.systemui 2>/dev/null || pkill -f '[c]om.android.systemui'",
            EXEC_GRANT_TIMEOUT_MS,
        )
        return if (result.ok) {
            Outcome(true, context.getString(R.string.restart_systemui_ok))
        } else {
            Outcome(false, context.getString(R.string.restart_systemui_failed))
        }
    }

    /** Applies a rotation mode. Backend first, then a direct write if the user allowed it. */
    fun setOrientation(mode: Orient): Outcome {
        if (executor.run(mode.command(), EXEC_GRANT_TIMEOUT_MS).ok) return Outcome(true, "")
        if (android.provider.Settings.System.canWrite(context) && Orient.write(context, mode)) return Outcome(true, "")
        return Outcome(false, context.getString(R.string.orient_failed))
    }

    fun restartApps(packages: Collection<String>): Outcome {
        val safe = packages
            .filter { it != context.packageName && it !in protectedPackages && packagePattern.matches(it) }
            .distinct()
        if (safe.isEmpty()) return Outcome(false, context.getString(R.string.restart_none))

        // Every package is tried. The script exits 1 if any of them failed.
        val command = "rc=0; " + safe.joinToString(" ") { "am force-stop '$it' || rc=1;" } + " exit \$rc"
        val result = executor.run(command, EXEC_GRANT_TIMEOUT_MS)
        if (result.ok) {
            return Outcome(true, context.getString(R.string.restart_apps_ok, safe.size))
        }

        // No backend, or it refused. This soft path only closes apps that are in the background.
        val manager = context.getSystemService(ActivityManager::class.java)
        var closed = 0
        for (pkg in safe) {
            try {
                manager?.killBackgroundProcesses(pkg)
                closed++
            } catch (_: Throwable) {
                // Missing permission or unknown package. Skip it.
            }
        }
        return Outcome(false, context.getString(R.string.restart_apps_soft, closed))
    }

    /** Builds the text for "Save Log". [header] is the environment summary from the UI. */
    fun collectLog(header: String): String {
        val sb = StringBuilder(header).append("\n\n")
        val result = executor.run(
            "logcat -d -b all -v time 2>/dev/null | grep -F SBHider | tail -n 400; " +
                "for f in /data/adb/lspd/log/modules_*.log; do " +
                "[ -f \"\$f\" ] && { echo \"== \$f\"; grep -h SBHider \"\$f\" | tail -n 200; }; done; true",
            EXEC_GRANT_TIMEOUT_MS,
        )
        if (!result.unavailable && result.output.isNotBlank()) {
            sb.append("## Framework and system log (").append(executor.mode.id).append(")\n")
            sb.append(result.output.trim()).append('\n')
        } else {
            sb.append("## Own process log only (no backend)\n")
            sb.append(ownLog()).append('\n')
        }
        return sb.toString()
    }

    /** Without a backend Android only lets an app read its own log lines. */
    private fun ownLog(): String = try {
        val process = ProcessBuilder("logcat", "-d", "-v", "time", "-t", "500").redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().readText()
        process.waitFor()
        text.lineSequence().filter { it.contains("SBHider") }.joinToString("\n").ifBlank { "(no lines)" }
    } catch (t: Throwable) {
        "(could not read log: ${t.message})"
    }
}
