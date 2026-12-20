package io.github.ibralyam.sbhider

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Proof of life. A hooked app process cannot write to the module, and the framework log or logcat may be
 * unreadable, so the first resumed Activity sends one explicit broadcast with what the hooks did.
 * The manager prints the result in the saved log.
 */
internal object Heartbeat {
    const val ACTION = "io.github.ibralyam.sbhider.HEARTBEAT"
    const val EXTRA_PKG = "pkg"
    const val EXTRA_LINE = "line"
    private const val STORE = "heartbeat"
    private const val MAX_ENTRIES = 80
    private const val MAX_LINE = 600

    @Volatile var line: String? = null
    private val sent = AtomicBoolean(false)
    private val hooked = AtomicBoolean(false)

    /** Sends the line once per process, on the first resumed Activity. */
    fun hook(engine: Engine) {
        if (!hooked.compareAndSet(false, true)) return
        engine.hookMethod(
            Activity::class.java,
            "onResume",
            Reflect.types(),
            after("Heartbeat.onResume") { send(it.thisObject as Activity) },
        )
    }

    private fun send(activity: Activity) {
        val text = line ?: return
        if (!sent.compareAndSet(false, true)) return
        try {
            activity.sendBroadcast(
                Intent(ACTION)
                    .setPackage(Prefs.MODULE_PKG)
                    .putExtra(EXTRA_PKG, activity.packageName)
                    .putExtra(EXTRA_LINE, text.take(MAX_LINE)),
            )
        } catch (t: Throwable) {
            SbLog.e("heartbeat", t)
        }
    }

    fun store(context: Context, pkg: String, text: String) {
        val sp = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        val edit = sp.edit()
        if (sp.all.size >= MAX_ENTRIES) edit.clear()
        edit.putString(pkg.take(120), System.currentTimeMillis().toString() + "|" + text.take(MAX_LINE)).apply()
    }

    /** Text block for the saved log. */
    fun report(context: Context): String {
        val all = context.getSharedPreferences(STORE, Context.MODE_PRIVATE).all
        val sb = StringBuilder("## Hook heartbeats (one line per app, sent by the hooks themselves)\n")
        if (all.isEmpty()) {
            sb.append("(none yet. Open a selected app after a force stop. No line means its hooks did not run.)\n")
        } else {
            val fmt = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
            for ((pkg, value) in all.entries.sortedBy { it.key }) {
                val raw = value as? String ?: continue
                val at = raw.substringBefore('|').toLongOrNull()
                val time = if (at != null) fmt.format(java.util.Date(at)) else "?"
                sb.append(time).append("  ").append(pkg).append("  ").append(raw.substringAfter('|')).append('\n')
            }
        }
        return sb.toString()
    }
}

/** Receives the heartbeat from hooked apps. Exported because the sender is another app. */
class HeartbeatReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Heartbeat.ACTION) return
        val pkg = intent.getStringExtra(Heartbeat.EXTRA_PKG) ?: return
        val line = intent.getStringExtra(Heartbeat.EXTRA_LINE) ?: return
        Heartbeat.store(context, pkg, line)
    }
}
