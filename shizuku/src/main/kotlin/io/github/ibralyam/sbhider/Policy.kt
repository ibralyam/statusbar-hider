package io.github.ibralyam.sbhider

import android.content.Context
import android.content.SharedPreferences
import android.os.Build

/** What the active engine can really do. The UI hides or dims whatever is false. */
internal data class Capabilities(
    val hideStatusBar: Boolean,
    val notchPadding: Boolean,
    val hideNavigationBar: Boolean,
    val tapReveal: Boolean,
    val notifReveal: Boolean,
    val verified: Boolean,
    val edgeToEdge: Boolean = false,
) {
    companion object {
        val FULL = Capabilities(true, true, true, true, true, true, edgeToEdge = true)
        val NONE = Capabilities(false, false, false, false, false, true)
    }
}

internal enum class Tier(val id: String) { HOOK("hook"), COMMAND("command") }

/**
 * Applies the user's [Config]. The hook engine does it inside each app. The command engine does it
 * from the manager side by running commands, so it can only reach what a command can reach.
 */
internal interface PolicyEngine {
    val tier: Tier
    val capabilities: Capabilities

    /** Reacts to the app now in front. [pkg] is null when it is unknown. */
    fun onForeground(pkg: String?, config: Config): ExecResult

    /** Undoes everything this engine changed. Safe to call when nothing was changed. */
    fun clear(): ExecResult

    /** The package in front, or null when this engine cannot tell. */
    fun foreground(): String?
}

/** The Vector path. Hooks read [Config] themselves, so there is nothing to apply from here. */
internal object HookEngine : PolicyEngine {
    override val tier = Tier.HOOK
    override val capabilities = Capabilities.FULL
    private val done = ExecResult(true, 0, "")

    override fun onForeground(pkg: String?, config: Config) = done
    override fun clear() = done
    override fun foreground(): String? = null
}

/** One way to change the system from a command line. [min] and [max] gate it by API level. */
internal interface CommandStrategy {
    val id: String
    val min: Int
    val max: Int
    val capabilities: Capabilities
    fun read(exec: Executor): String?
    fun enter(exec: Executor, pkg: String): ExecResult
    fun restore(exec: Executor, original: String?): ExecResult
}

/**
 * Global `policy_control`. Written from memory of Android 10 and older, never run by this project.
 * Capabilities stay marked unverified until the probe script confirms it on a device.
 */
internal object PolicyControlStrategy : CommandStrategy {
    override val id = "policy_control"
    override val min = 27
    override val max = 29
    override val capabilities = Capabilities(
        hideStatusBar = true,
        notchPadding = false,
        hideNavigationBar = false,
        tapReveal = false,
        notifReveal = false,
        verified = false,
    )

    private const val KEY = "policy_control"

    override fun read(exec: Executor): String? {
        val r = exec.run("settings get global $KEY")
        if (!r.ok) return null
        val v = r.output.trim()
        return if (v.isEmpty() || v == "null") null else v
    }

    override fun enter(exec: Executor, pkg: String): ExecResult =
        exec.run("settings put global $KEY 'immersive.status=$pkg'")

    override fun restore(exec: Executor, original: String?): ExecResult =
        if (original == null) {
            exec.run("settings delete global $KEY")
        } else {
            exec.run("settings put global $KEY '${original.replace("'", "")}'")
        }
}

/** The journal that survives process death. While [dirty] is true the system holds a value we set. */
internal class CommandState(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("cmd_state", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    val dirty: Boolean get() = sp.getBoolean("dirty", false)
    val original: String? get() = if (sp.getBoolean("has_original", false)) sp.getString("original", null) else null
    val applied: String? get() = sp.getString("applied", null)

    var lastError: String
        get() = sp.getString("error", "") ?: ""
        set(v) = sp.edit().putString("error", v).apply()

    fun markApplied(original: String?, pkg: String) {
        val e = sp.edit()
        if (!dirty) e.putBoolean("has_original", true).putString("original", original)
        e.putBoolean("dirty", true).putString("applied", pkg).apply()
    }

    fun markClean() {
        sp.edit().putBoolean("dirty", false).remove("applied").remove("original").putBoolean("has_original", false).apply()
    }
}

internal class CommandEngine(
    private val exec: Executor,
    private val state: CommandState,
    private val sdk: Int = Build.VERSION.SDK_INT,
) : PolicyEngine {
    override val tier = Tier.COMMAND

    private val strategy: CommandStrategy? = listOf(PolicyControlStrategy).firstOrNull { sdk in it.min..it.max }

    override val capabilities: Capabilities get() = strategy?.capabilities ?: Capabilities.NONE

    override fun onForeground(pkg: String?, config: Config): ExecResult {
        val s = strategy ?: return ExecResult.unavailable("No command works on API $sdk")
        if (pkg != null && pkg in config.targets) {
            if (state.dirty && state.applied == pkg) return ExecResult(true, 0, "")
            val original = if (state.dirty) state.original else s.read(exec)
            val result = s.enter(exec, pkg)
            if (result.ok) state.markApplied(original, pkg)
            return result
        }
        return if (state.dirty) clear() else ExecResult(true, 0, "")
    }

    override fun clear(): ExecResult {
        val s = strategy ?: return ExecResult(true, 0, "")
        if (!state.dirty) return ExecResult(true, 0, "")
        val result = s.restore(exec, state.original)
        if (result.ok) state.markClean()
        return result
    }

    override fun foreground(): String? {
        val r = exec.run("dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity' | head -3")
        if (!r.ok && r.output.isBlank()) return null
        return FG.find(r.output)?.groupValues?.get(1)
    }

    private companion object {
        val FG = Regex(" u\\d+ ([A-Za-z0-9_.]+)/")
    }
}

internal object EngineResolver {
    /** The Vector build always uses hooks. The Lite and Shizuku builds always use commands. */
    fun resolve(context: Context, uiPrefs: UiPrefs, hookActive: Boolean): PolicyEngine {
        if (Variant.isVector) return HookEngine
        return command(context, uiPrefs)
    }

    fun command(context: Context, uiPrefs: UiPrefs): CommandEngine {
        AdbExecutor.context = context.applicationContext
        AdbExecutor.port = uiPrefs.adbPort
        return CommandEngine(ExecBackends.resolve(uiPrefs.execMode), CommandState(context.applicationContext))
    }

    /** Puts back anything a crashed or stopped watcher left behind. Blocking. */
    fun restoreIfDirty(context: Context): ExecResult {
        val state = CommandState(context.applicationContext)
        if (!state.dirty) return ExecResult(true, 0, "")
        return command(context, UiPrefs(context.applicationContext)).clear()
    }
}
