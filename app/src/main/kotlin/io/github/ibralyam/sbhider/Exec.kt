package io.github.ibralyam.sbhider

import java.util.concurrent.TimeUnit

/**
 * How privileged commands are run. The UI never talks to a backend directly. It goes through
 * [Controller], which asks [ExecBackends] for the executor of the selected mode.
 *
 * To add Shizuku later: write a class that implements [Executor] with mode [ExecMode.SHIZUKU],
 * flip [ExecMode.implemented] to true, and return it from [ExecBackends.resolve]. Nothing in
 * the UI has to change.
 */
internal enum class ExecMode(val id: String, val implemented: Boolean) {
    SU("su", true),
    SHIZUKU("shizuku", false);

    companion object {
        fun fromId(id: String?): ExecMode = values().firstOrNull { it.id == id } ?: SU
    }
}

/** Outcome of one command. [unavailable] means the backend itself is missing or not usable. */
internal class ExecResult(
    val ok: Boolean,
    val exitCode: Int,
    val output: String,
    val unavailable: Boolean = false,
) {
    companion object {
        fun unavailable(reason: String) = ExecResult(false, -1, reason, true)
    }
}

internal const val EXEC_TIMEOUT_MS = 15_000L

/** Long enough for the user to answer a root or Shizuku permission prompt. */
internal const val EXEC_GRANT_TIMEOUT_MS = 30_000L

internal interface Executor {
    val mode: ExecMode

    /** Runs one shell command. Blocking: call it from a background thread. Never throws. */
    fun run(command: String, timeoutMs: Long = EXEC_TIMEOUT_MS): ExecResult
}

/** Superuser backend: `su -c <command>`. */
internal object SuExecutor : Executor {
    override val mode = ExecMode.SU

    override fun run(command: String, timeoutMs: Long): ExecResult = try {
        val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        val buffer = StringBuffer()
        val reader = Thread {
            try {
                process.inputStream.bufferedReader().forEachLine { buffer.append(it).append('\n') }
            } catch (_: Throwable) {
                // The process was destroyed. Whatever was read so far is kept.
            }
        }
        reader.start()
        val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!finished) process.destroyForcibly()
        reader.join(1000)
        if (!finished) {
            ExecResult(false, -1, buffer.toString())
        } else {
            val code = process.exitValue()
            ExecResult(code == 0, code, buffer.toString())
        }
    } catch (t: Throwable) {
        // No su binary on this device, or it could not be started.
        ExecResult.unavailable(t.message ?: "su not available")
    }
}

/** Placeholder for backends that are planned but not written yet. */
internal class UnavailableExecutor(override val mode: ExecMode, private val reason: String) : Executor {
    override fun run(command: String, timeoutMs: Long): ExecResult = ExecResult.unavailable(reason)
}

internal object ExecBackends {
    fun resolve(mode: ExecMode): Executor = when (mode) {
        ExecMode.SU -> SuExecutor
        ExecMode.SHIZUKU -> UnavailableExecutor(mode, "Shizuku backend is not implemented yet")
    }
}
