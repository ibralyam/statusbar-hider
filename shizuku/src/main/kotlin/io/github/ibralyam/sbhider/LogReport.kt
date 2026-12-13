package io.github.ibralyam.sbhider

/**
 * Builds the exported log: a context header, the tail of the newest framework module log, and a
 * filtered logcat excerpt. Everything is cut to a fixed size and passed through [Redact] last, so
 * nothing reaches the file unfiltered.
 */
internal object LogReport {

    const val FRAMEWORK_TAIL = 250
    const val LOGCAT_TAIL = 250
    private const val MAX_CHARS = 300_000

    private const val FW_MARK = "##FW "
    private const val NO_FW_MARK = "##NOFW"
    private const val LC_MARK = "##LOGCAT"

    /**
     * One root script, so the permission prompt shows once. Part one: tail of the newest
     * modules_*.log. Part two: logcat narrowed to this module, the frameworks and the window
     * system. "Vector" must be followed by a non-letter, which skips VectorDrawable noise.
     */
    val SCRIPT: String = """
        L=${'$'}(ls -t /data/adb/lspd/log/modules_*.log 2>/dev/null | head -n 1)
        if [ -n "${'$'}L" ]; then echo "$FW_MARK${'$'}L"; tail -n $FRAMEWORK_TAIL "${'$'}L"; else echo "$NO_FW_MARK"; fi
        echo "$LC_MARK"
        ( logcat -d -b main,system,crash -v threadtime -t 6000 2>/dev/null || logcat -d -v threadtime -t 6000 2>/dev/null ) |
          grep -E -i 'SBHider|StatusBarHider|sbhider|LSPosed|lspd|Xposed|Vector[^A-Za-z]|InsetsController|InsetsPolicy|ActivityTaskManager|AndroidRuntime|FATAL EXCEPTION' |
          tail -n $LOGCAT_TAIL
        true
    """.trimIndent()

    /** Splits the script output and lays the report out. [raw] is null when no backend ran. */
    fun build(header: String, raw: String?, fallback: () -> String, backend: String): String {
        val sb = StringBuilder(header).append("\n\n")
        if (raw == null || raw.isBlank()) {
            sb.append("## Own process log only (no backend)\n").append(fallback()).append('\n')
        } else {
            val lcAt = raw.indexOf(LC_MARK)
            val fwPart = if (lcAt >= 0) raw.substring(0, lcAt) else raw
            val lcPart = if (lcAt >= 0) raw.substring(lcAt + LC_MARK.length) else ""
            sb.append(framework(fwPart))
            val lines = lcPart.trim().lines().filter { it.isNotBlank() }
            sb.append("## Logcat, filtered (").append(backend).append(", ").append(lines.size).append(" lines)\n")
            sb.append("Filter: SBHider, LSPosed, lspd, Xposed, Vector, Insets*, ActivityTaskManager, AndroidRuntime\n")
            sb.append(if (lines.isEmpty()) "(no matching lines)" else lines.joinToString("\n")).append('\n')
        }
        var text = sb.toString()
        if (text.length > MAX_CHARS) text = text.substring(text.length - MAX_CHARS)
        return Redact.apply(text) + "\n" + Redact.NOTE + "\n"
    }

    private fun framework(part: String): String {
        val text = part.trim()
        if (text.isEmpty() || text.startsWith(NO_FW_MARK)) {
            return "## Framework module log\n(no /data/adb/lspd/log/modules_*.log found)\n\n"
        }
        val firstLine = text.lineSequence().first()
        val path = firstLine.removePrefix(FW_MARK).trim()
        val body = text.lines().drop(1)
        return "## Framework module log: $path (last ${body.size} lines)\n" + body.joinToString("\n") + "\n\n"
    }
}

/** Basic redaction of personal data. Package names and error text stay, because debugging needs them. */
internal object Redact {

    const val NOTE = "-- Redacted: e-mail addresses, IP and MAC addresses, tokens and passwords, long hex ids, URL queries."

    private val rules: List<Pair<Regex, String>> = listOf(
        Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+") to "<email>",
        Regex("(https?://[^\\s?#]+)[?#]\\S+") to "$1?<query>",
        // Auth headers first: the scheme word must not be taken as the value.
        Regex("(?i)\\b(Bearer|Basic)[ \\t]+[A-Za-z0-9._~+/=-]{8,}") to "$1 <redacted>",
        Regex(
            "(?i)\\b([\\w-]*(?:token|password|passwd|secret|api[_-]?key|session[_-]?id|cookie|authorization))\\b" +
                "([\"']?[ \\t]*[:=][ \\t]*[\"']?)[^\\s\"',;&]+",
        ) to "$1$2<redacted>",
        Regex(
            "(?i)\\b(serial(?:no|number)?|android[_-]?id|imei|imsi|iccid|ssid|bssid)\\b([ \\t]*[:=][ \\t]*)[^\\s,;]+",
        ) to "$1$2<redacted>",
        Regex("\\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\\b") to "<mac>",
        Regex("\\b(?:[0-9A-Fa-f]{1,4}:){4,7}[0-9A-Fa-f]{1,4}\\b") to "<ipv6>",
        Regex("(?i)(?<![\\w:])(?:fe80|::1)[0-9a-f:]*(?:%\\w+)?(?![\\w:])") to "<ipv6>",
        // A dotted quad that is not part of a longer dotted number, so versions like 1.2.3.4.5 survive.
        Regex(
            "(?<![\\w.])(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)(?:\\.(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}(?![\\w]|\\.\\d)",
        ) to "<ip>",
        Regex("\\b[0-9A-Fa-f]{32,}\\b") to "<hex>",
    )

    fun apply(text: String): String {
        var out = text
        for ((pattern, replacement) in rules) out = pattern.replace(out, replacement)
        return out
    }
}
