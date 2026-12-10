package io.github.ibralyam.sbhider

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import org.json.JSONObject

/** The newest release seen on GitHub. [latestTag] is null when the repository has no release yet. */
internal class UpdateInfo(val latestTag: String?, val url: String?, val checkedAt: Long)

/** How an update check ended. Only [OK] carries data. */
internal enum class UpdateFailure { OFFLINE, TIMEOUT, RATE_LIMIT, SERVER, BAD_REPLY }

internal class UpdateResult(val info: UpdateInfo?, val failure: UpdateFailure?)

/**
 * On-demand check against the GitHub releases API. Nothing runs in the background and nothing is
 * downloaded: a newer release only opens its page in the browser. Short timeouts, a size limit
 * on the reply, and every failure mapped to a state the screen can explain.
 */
internal object Updater {

    const val REPO = "ibralyam/statusbar-hider"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val CONNECT_TIMEOUT_MS = 6000
    private const val READ_TIMEOUT_MS = 8000
    private const val MAX_BYTES = 256 * 1024

    /** Blocking. Call from a background thread. */
    fun check(userAgent: String): UpdateResult {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(API).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                useCaches = false
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", userAgent)
            }
            when (val code = connection.responseCode) {
                200 -> parse(readLimited(connection))
                // No release has been published yet. That is a valid answer, not an error.
                404 -> UpdateResult(UpdateInfo(null, null, System.currentTimeMillis()), null)
                403, 429 -> UpdateResult(null, UpdateFailure.RATE_LIMIT)
                else -> UpdateResult(null, if (code >= 500) UpdateFailure.SERVER else UpdateFailure.BAD_REPLY)
            }
        } catch (_: UnknownHostException) {
            UpdateResult(null, UpdateFailure.OFFLINE)
        } catch (_: SocketTimeoutException) {
            UpdateResult(null, UpdateFailure.TIMEOUT)
        } catch (_: IOException) {
            UpdateResult(null, UpdateFailure.OFFLINE)
        } catch (_: Throwable) {
            UpdateResult(null, UpdateFailure.BAD_REPLY)
        } finally {
            try {
                connection?.disconnect()
            } catch (_: Throwable) {
                // Nothing to clean up.
            }
        }
    }

    private fun readLimited(connection: HttpURLConnection): String {
        val out = ByteArrayOutputStream()
        connection.inputStream.use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (out.size() + n > MAX_BYTES) throw IOException("reply too large")
                out.write(buffer, 0, n)
            }
        }
        return out.toString("UTF-8")
    }

    private fun parse(body: String): UpdateResult {
        return try {
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "").trim()
            if (tag.isEmpty()) return UpdateResult(null, UpdateFailure.BAD_REPLY)
            val page = json.optString("html_url", "").takeIf { it.startsWith("https://github.com/") }
            UpdateResult(UpdateInfo(tag, page ?: RELEASES_PAGE, System.currentTimeMillis()), null)
        } catch (_: Throwable) {
            UpdateResult(null, UpdateFailure.BAD_REPLY)
        }
    }

    /** "v2.5.0", "2.5" and "2.5.0-beta" become number lists. Anything else gives an empty list. */
    fun parseVersion(text: String?): List<Int> {
        if (text == null) return emptyList()
        val core = text.trim().removePrefix("v").removePrefix("V").takeWhile { it.isDigit() || it == '.' }
        if (core.isEmpty()) return emptyList()
        return core.split('.').filter { it.isNotEmpty() }.map { it.toIntOrNull() ?: 0 }
    }

    /** Positive when [a] is newer than [b]. Missing parts count as zero. */
    fun compare(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }
}
