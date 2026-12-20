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

    private val executor: Executor get() = Tracking(ExecBackends.resolve(uiPrefs.execMode))

    /** Remembers whether the backend really ran a command, for the banner. */
    private inner class Tracking(private val inner: Executor) : Executor {
        override val mode get() = inner.mode

        override fun run(command: String, timeoutMs: Long): ExecResult {
            val result = inner.run(command, timeoutMs)
            when {
                result.ok -> uiPrefs.markRoot(true)
                result.unavailable -> uiPrefs.markRoot(false)
                Regex("(?i)denied|not allowed|permission").containsMatchIn(result.output.take(300)) -> uiPrefs.markRoot(false)
            }
            return result
        }
    }

    fun syncRuntime(): RootSnapshot? {
        val snapshot = if (Variant.isVector) RuntimeProbe.rootSync(context, executor) else null
        probeUid()
        return snapshot
    }

    /** Asks the backend which uid it runs as, so the banner and the log can say so. */
    fun probeUid(): Int {
        AdbExecutor.context = context.applicationContext
        AdbExecutor.port = uiPrefs.adbPort
        val result = executor.run("id -u")
        val uid = if (result.ok) result.output.trim().toIntOrNull() ?: -1 else -1
        uiPrefs.execUid = uid
        return uid
    }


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

    /** Normal full reboot. */
    fun reboot(): Outcome {
        val result = executor.run("svc power reboot || reboot", EXEC_GRANT_TIMEOUT_MS)
        return if (result.ok) {
            Outcome(true, context.getString(R.string.reboot_started))
        } else {
            Outcome(false, context.getString(R.string.reboot_failed))
        }
    }

    /**
     * Soft restart: restarting zygote kills every app and restarts system_server without a full
     * boot. Hooks in system_server load again, which a SystemUI restart does not do.
     */
    fun quickRestart(): Outcome {
        val result = executor.run(
            "setprop ctl.restart zygote 2>/dev/null || killall system_server",
            EXEC_GRANT_TIMEOUT_MS,
        )
        return if (result.ok) {
            Outcome(true, context.getString(R.string.quick_started))
        } else {
            Outcome(false, context.getString(R.string.quick_failed))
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
        val result = executor.run(LogReport.SCRIPT, EXEC_GRANT_TIMEOUT_MS)
        // A refused or timed-out su still prints something, so only a finished run with both parts counts.
        val raw = if (result.unavailable || !result.ok || !result.output.contains("##LOGCAT")) null else result.output
        return LogReport.build(header + "\n\n" + Heartbeat.report(context), raw, ::ownLog, executor.mode.id)
    }

    /** Empties logcat and the framework's log files. Needs the root backend. */
    fun clearLogs(): Outcome {
        val result = executor.run(
            "logcat -c 2>/dev/null; for f in /data/adb/lspd/log/*.log; do [ -f \"\$f\" ] && : > \"\$f\"; done; true",
            EXEC_GRANT_TIMEOUT_MS,
        )
        return if (result.ok) {
            Outcome(true, context.getString(R.string.log_cleared))
        } else {
            Outcome(false, context.getString(R.string.log_clear_failed))
        }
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
