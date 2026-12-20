package io.github.ibralyam.sbhider

import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * Engine-neutral view of one hooked call.
 *
 * [args] is mutable: changing it before the original method runs changes what the method receives.
 * In an after hook, [result] holds the original result and can be replaced.
 */
class Call(val thisObject: Any?, val args: Array<Any?>) {
    var result: Any? = null

    var skipOriginal: Boolean = false
        private set

    /** Before hooks only: skip the original method and return [value] instead. */
    fun returnEarly(value: Any?) {
        result = value
        skipOriginal = true
    }
}

interface Hook {
    fun before(call: Call) {}

    fun after(call: Call) {}
}

/**
 * Hooking backend. All feature code talks to this interface only, so the same hooks run on
 * the legacy Xposed API (82) and on the modern libxposed API (101+).
 */
interface Engine {
    val name: String

    fun log(message: String)

    /** Hooks every method with this name declared in [cls]. Returns how many were hooked. */
    fun hookAll(cls: Class<*>, methodName: String, hook: Hook): Int

    /** Hooks one method with exact parameter types. Returns false if it does not exist. */
    fun hookMethod(cls: Class<*>, methodName: String, paramTypes: Array<Class<*>>, hook: Hook): Boolean

    /** Reads the current settings. Never throws. */
    fun loadConfig(): Config

    /** What the framework tells a module about itself. Never throws. */
    fun frameworkInfo(): FrameworkInfo = FrameworkInfo.NONE
}

/** Framework facts that can be read at runtime. Any field can be missing. */
class FrameworkInfo(
    val name: String?,
    val version: String?,
    val versionCode: Long?,
    val api: Int?,
    val entry: String,
) {
    fun encode(): String =
        listOf(name.orEmpty(), version.orEmpty(), versionCode?.toString().orEmpty(), api?.toString().orEmpty(), entry)
            .joinToString(SEP.toString())

    companion object {
        private const val SEP = '\u001F'
        val NONE = FrameworkInfo(null, null, null, null, "")

        fun decode(raw: String): FrameworkInfo? {
            if (raw.isEmpty()) return null
            val parts = raw.split(SEP)
            if (parts.size < 5) return null
            return FrameworkInfo(
                name = parts[0].ifEmpty { null },
                version = parts[1].ifEmpty { null },
                versionCode = parts[2].toLongOrNull(),
                api = parts[3].toIntOrNull(),
                entry = parts[4],
            )
        }
    }
}

internal object SbLog {
    private const val TAG = "SBHider"

    @Volatile
    private var sink: Engine? = null
    private val seen = ConcurrentHashMap.newKeySet<String>()

    /** Off when the user paused module logging. Read from the settings at start. */
    @Volatile
    var enabled = true

    fun attach(engine: Engine) {
        sink = engine
    }

    fun i(message: String) {
        if (!enabled) return
        val engine = sink
        Log.i(TAG, message)
        if (engine != null) engine.log("[$TAG] $message")
    }

    /** Logs an error once per tag so logcat does not flood. */
    fun e(tag: String, t: Throwable) {
        if (!enabled || !seen.add(tag)) return
        val text = "$tag failed: $t"
        val engine = sink
        Log.e(TAG, text)
        if (engine != null) engine.log("[$TAG] $text")
    }
}

/** Before hook that never lets an exception escape into the target app. */
internal inline fun before(tag: String, crossinline block: (Call) -> Unit): Hook = object : Hook {
    override fun before(call: Call) {
        try {
            block(call)
        } catch (t: Throwable) {
            SbLog.e(tag, t)
        }
    }
}

/** After hook that never lets an exception escape into the target app. */
internal inline fun after(tag: String, crossinline block: (Call) -> Unit): Hook = object : Hook {
    override fun after(call: Call) {
        try {
            block(call)
        } catch (t: Throwable) {
            SbLog.e(tag, t)
        }
    }
}
