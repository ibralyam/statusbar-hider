package io.github.ibralyam.sbhider

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Runtime facts about the Xposed framework, in three tiers:
 *
 *  1. Live, no root: [ModuleState] is hooked inside this app's own process, so the framework can
 *     answer "active", "API version" and, on the modern API, its name and version.
 *  2. Root sync, only when the user taps Sync: reads the Vector module.prop and the Vector
 *     configuration database through `su`. This is the only way to read the real scope.
 *  3. Manual: text the user types. The module cannot change the Vector scope itself.
 */
internal object RuntimeProbe {

    /** Tier 1. Returns null when the module is not hooked in this process. */
    fun live(): FrameworkInfo? = try {
        if (ModuleState.isActive()) FrameworkInfo.decode(ModuleState.frameworkRaw()) ?: FrameworkInfo.NONE else null
    } catch (_: Throwable) {
        null
    }

    private class ModProp(val id: String, val name: String?, val version: String?, val code: Long?)

    /** Tier 2. Blocking: call it from a background thread. Returns null if root is not available. */
    fun rootSync(context: Context): RootSnapshot? {
        val work = File(context.cacheDir, "rt")
        work.mkdirs()
        val script = buildString {
            append("for d in /data/adb/modules/*/; do ")
            append("id=\$(basename \"\$d\"); ")
            append("case \"\$id\" in *lsposed*|*vector*) echo \"MOD:\$id\"; ")
            append("[ -f \"\$d/module.prop\" ] && cat \"\$d/module.prop\"; echo; echo ENDMOD;; esac; done; ")
            append("DB=/data/adb/lspd/config; ")
            append("if [ -f \"\$DB/modules_config.db\" ]; then ")
            append("cp \"\$DB\"/modules_config.db* '${work.absolutePath}'/ && ")
            append("chown -R ${context.applicationInfo.uid}:${context.applicationInfo.uid} '${work.absolutePath}' && ")
            append("chmod 660 '${work.absolutePath}'/modules_config.db* && echo DBOK; ")
            append("else echo DBMISSING; fi")
        }
        val output = runSu(script) ?: return null
        // The script always prints DBOK or DBMISSING when it ran with root.
        if (!output.contains("DBOK") && !output.contains("DBMISSING")) return null

        val mods = parseModules(output)
        val best = mods.firstOrNull { it.id.contains("vector") || it.id.contains("lsposed") } ?: mods.firstOrNull()

        var enabled: Boolean? = null
        var scope: Set<String> = emptySet()
        if (output.contains("DBOK")) {
            val result = readScope(work, context.packageName)
            enabled = result?.first
            scope = result?.second ?: emptySet()
        }
        work.listFiles()?.forEach { it.delete() }

        return RootSnapshot(
            frameworkName = best?.name,
            frameworkVersion = best?.version,
            frameworkVersionCode = best?.code,
            moduleEnabled = enabled,
            scope = scope,
            timeMs = System.currentTimeMillis(),
        )
    }

    private fun runSu(script: String): String? = try {
        val process = ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
        val buffer = StringBuffer()
        val reader = Thread {
            try {
                process.inputStream.bufferedReader().forEachLine { buffer.append(it).append('\n') }
            } catch (_: Throwable) {
                // The process was destroyed. Whatever was read so far is used.
            }
        }
        reader.start()
        // Long enough for the user to answer the root grant prompt.
        val done = process.waitFor(30, TimeUnit.SECONDS)
        if (!done) process.destroyForcibly()
        reader.join(1000)
        if (done && process.exitValue() != 0 && buffer.isEmpty()) null else buffer.toString()
    } catch (_: Throwable) {
        null
    }

    private fun parseModules(text: String): List<ModProp> {
        val result = ArrayList<ModProp>()
        var id: String? = null
        val props = HashMap<String, String>()
        for (line in text.lines()) {
            when {
                line.startsWith("MOD:") -> {
                    id = line.removePrefix("MOD:").trim()
                    props.clear()
                }
                line == "ENDMOD" -> {
                    val current = id
                    if (current != null) {
                        result.add(ModProp(current, props["name"], props["version"], props["versionCode"]?.toLongOrNull()))
                    }
                    id = null
                }
                id != null && line.contains('=') -> {
                    val key = line.substringBefore('=').trim()
                    props[key] = line.substringAfter('=').trim()
                }
            }
        }
        return result
    }

    /** Reads the copied Vector database. Returns (enabled, scope packages) or null on any failure. */
    private fun readScope(dir: File, modulePkg: String): Pair<Boolean?, Set<String>>? {
        val file = File(dir, "modules_config.db")
        if (!file.exists()) return null
        var db: SQLiteDatabase? = null
        return try {
            db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
            var mid = -1L
            var enabled: Boolean? = null
            db.rawQuery("SELECT mid, enabled FROM modules WHERE module_pkg_name = ?", arrayOf(modulePkg)).use {
                if (it.moveToFirst()) {
                    mid = it.getLong(0)
                    enabled = it.getInt(1) != 0
                }
            }
            if (mid < 0) return Pair(null, emptySet())
            val scope = HashSet<String>()
            db.rawQuery("SELECT app_pkg_name FROM scope WHERE mid = ?", arrayOf(mid.toString())).use {
                while (it.moveToNext()) {
                    val name = it.getString(0) ?: continue
                    // Older frameworks store the System Framework as "system".
                    scope.add(if (name == "system") "android" else name)
                }
            }
            Pair(enabled, scope)
        } catch (_: Throwable) {
            null
        } finally {
            try {
                db?.close()
            } catch (_: Throwable) {
                // Nothing to do.
            }
        }
    }
}
