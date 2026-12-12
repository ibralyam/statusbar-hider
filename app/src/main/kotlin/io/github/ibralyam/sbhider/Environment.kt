package io.github.ibralyam.sbhider

import android.content.Context

/** One line of the detail dialog: where the data came from, and the text. */
internal class EnvLine(val tag: String, val text: String, val warn: Boolean = false)

/**
 * What the compact environment cards and the detail dialog show. Built from the session without
 * touching any view, so it can be tested and reused.
 */
internal class EnvSummary(
    val connected: Boolean,
    val fwTitle: String,
    val fwSub: String,
    val fwTag: String,
    val scopeTitle: String,
    val scopeSub: String,
    val scopeTag: String,
    val scopeWarn: Boolean,
    val scopeSevere: Boolean,
    val details: List<EnvLine>,
    val meta: String,
)

/**
 * The app counts every screen uses, so Home and Apps always agree. [inScope] and [missing] are
 * null until a root sync has read Vector's scope.
 */
internal class Counts(val total: Int, val selected: Int, val fullscreen: Int, val inScope: Int?) {
    val missing: Int? get() = inScope?.let { selected - it }
}

internal object Environment {

    fun counts(s: Session): Counts {
        val snap = s.snapshot
        val known = snap != null && snap.moduleEnabled != null
        val fullscreen = s.config().fullscreen.count { it in s.selected }
        return Counts(
            total = s.allApps.size,
            selected = s.selected.size,
            fullscreen = fullscreen,
            inScope = if (known) s.selected.count { it in snap!!.scope } else null,
        )
    }

    fun build(s: Session, now: Long = System.currentTimeMillis()): EnvSummary {
        val c: Context = s.activity
        val info = s.live
        val snap = s.snapshot
        val manualFw = s.uiPrefs.manualFramework
        val config = s.config()
        val tagAuto = c.getString(R.string.tag_auto)
        val tagRoot = c.getString(R.string.tag_root)
        val tagManual = c.getString(R.string.tag_manual)

        // Framework: name and version from the live hook, else the root sync, else manual text.
        val name: String?
        val fwTag: String
        when {
            info?.name != null -> { name = info.name; fwTag = tagAuto }
            snap?.frameworkName != null -> { name = snap.frameworkName; fwTag = tagRoot }
            manualFw.isNotEmpty() -> { name = manualFw; fwTag = tagManual }
            else -> { name = null; fwTag = tagAuto }
        }
        val version = info?.version ?: snap?.frameworkVersion
        val code = info?.versionCode ?: snap?.frameworkVersionCode
        val api = info?.api
        val nameText = listOfNotNull(name, version).joinToString(" ")

        val fwTitle: String
        val fwSub: String
        val connectedLine: EnvLine
        if (info == null) {
            fwTitle = c.getString(R.string.env_not_connected)
            fwSub = c.getString(R.string.env_not_connected_sub)
            connectedLine = EnvLine(tagAuto, c.getString(R.string.runtime_not_connected), warn = true)
        } else {
            fwTitle = nameText.ifEmpty { c.getString(R.string.env_fw_unknown) }
            val parts = ArrayList<String>()
            if (code != null && name != null) parts.add("($code)")
            if (api != null) parts.add("API $api")
            if (info.entry.isNotEmpty()) parts.add(info.entry)
            fwSub = parts.joinToString(" · ").ifEmpty { c.getString(R.string.env_fw_unknown_sub) }

            var full = nameText.ifEmpty { c.getString(R.string.runtime_framework_unknown) }
            if (code != null && name != null) full = c.getString(R.string.runtime_fw_with_code, full, code)
            if (api != null) full = c.getString(R.string.runtime_connected_api, full, api)
            connectedLine = EnvLine(fwTag, c.getString(R.string.runtime_connected, full))
        }

        // Scope: only a root sync can read the real Vector scope.
        val scopeTitle: String
        val scopeSub: String
        val scopeTag: String
        var scopeWarn = false
        var scopeSevere = false
        val scopeLines = ArrayList<EnvLine>()
        if (snap == null || snap.moduleEnabled == null) {
            val manual = s.uiPrefs.manualScope
            if (manual.isNotEmpty()) {
                scopeTag = tagManual
                scopeTitle = c.getString(R.string.env_scope_manual)
                scopeSub = manual
                scopeLines.add(EnvLine(tagManual, manual))
            } else {
                scopeTag = tagRoot
                scopeTitle = c.getString(R.string.env_scope_unsynced)
                scopeSub = c.getString(R.string.env_scope_unsynced_sub)
                scopeLines.add(EnvLine(tagRoot, c.getString(R.string.runtime_scope_unsynced)))
            }
        } else {
            scopeTag = tagRoot
            val missing = s.selected.filter { it !in snap.scope }
            val frameworkMissing = (config.systemWatchdog || config.notifReveal) && "android" !in snap.scope
            when {
                snap.moduleEnabled == false -> {
                    scopeTitle = c.getString(R.string.env_scope_disabled)
                    scopeSub = c.getString(R.string.env_scope_disabled_sub)
                    scopeWarn = true
                    scopeSevere = true
                    scopeLines.add(EnvLine(tagRoot, c.getString(R.string.runtime_scope_module_disabled), warn = true))
                }
                s.selected.isEmpty() -> {
                    scopeTitle = c.getString(R.string.env_scope_empty)
                    scopeSub = c.getString(R.string.env_scope_empty_sub)
                    scopeLines.add(EnvLine(tagRoot, c.getString(R.string.runtime_scope_none_selected)))
                }
                missing.isEmpty() -> {
                    scopeTitle = c.getString(R.string.env_scope_full)
                    scopeSub = c.getString(R.string.env_scope_full_sub, s.selected.size, s.selected.size)
                    scopeLines.add(EnvLine(tagRoot, c.getString(R.string.runtime_scope_full, names(s, s.selected))))
                }
                else -> {
                    scopeTitle = c.getString(R.string.env_scope_missing)
                    scopeSub = c.getString(R.string.env_scope_missing_sub, missing.size, s.selected.size)
                    scopeWarn = true
                    scopeLines.add(EnvLine(tagRoot, c.getString(R.string.runtime_scope_missing, names(s, missing)), warn = true))
                }
            }
            if (frameworkMissing) {
                scopeWarn = true
                scopeLines.add(EnvLine(tagRoot, c.getString(R.string.runtime_scope_framework_missing), warn = true))
            }
        }

        val meta = when {
            s.syncing -> c.getString(R.string.runtime_syncing)
            snap == null -> c.getString(R.string.runtime_never_synced)
            else -> c.getString(
                R.string.runtime_synced_at,
                android.text.format.DateUtils.getRelativeTimeSpanString(
                    snap.timeMs, now, android.text.format.DateUtils.MINUTE_IN_MILLIS,
                ),
            )
        }

        val details = ArrayList<EnvLine>()
        details.add(connectedLine)
        details.addAll(scopeLines)
        val n = counts(s)
        details.add(
            EnvLine(
                tagAuto,
                c.getString(
                    R.string.env_counts, n.total, n.selected,
                    n.inScope?.toString() ?: "?", n.fullscreen,
                ),
            ),
        )
        details.add(EnvLine(tagManual, c.getString(R.string.env_backend, modeLabel(c, s.controller.mode))))

        return EnvSummary(
            connected = info != null,
            fwTitle = fwTitle,
            fwSub = fwSub,
            fwTag = fwTag,
            scopeTitle = scopeTitle,
            scopeSub = scopeSub,
            scopeTag = scopeTag,
            scopeWarn = scopeWarn,
            scopeSevere = scopeSevere,
            details = details,
            meta = meta,
        )
    }

    fun modeLabel(c: Context, mode: ExecMode): String = when (mode) {
        ExecMode.SU -> c.getString(R.string.exec_su)
        ExecMode.SHIZUKU -> c.getString(R.string.exec_shizuku)
        ExecMode.ADB -> c.getString(R.string.exec_adb)
    }

    fun engineLabel(c: Context, tier: Tier): String =
        c.getString(if (tier == Tier.HOOK) R.string.engine_hook else R.string.engine_command)

    /** Engine, backend and uid for the banner. The uid is left out until a probe has answered. */
    fun engineChip(c: Context, s: Session): String {
        val engine = engineLabel(c, s.engine().tier)
        val backend = modeLabel(c, s.controller.mode)
        val uid = s.uiPrefs.execUid
        return if (uid >= 0) c.getString(R.string.chip_engine_uid, engine, backend, uid) else c.getString(R.string.chip_engine, engine, backend)
    }

    /** Sorted labels, shortened to [limit] with a "+N more" tail. */
    private fun names(s: Session, packages: Collection<String>, limit: Int = 3): String {
        val list = packages.map { s.labelOf(it) }.sortedBy { it.lowercase() }
        if (list.size <= limit) return list.joinToString(", ")
        return s.activity.getString(R.string.runtime_more_format, list.take(limit).joinToString(", "), list.size - limit)
    }
}
