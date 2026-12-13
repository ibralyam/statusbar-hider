package io.github.ibralyam.sbhider

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Keeps the last crash on disk so the next start can show it. Used by the Lite and Shizuku builds,
 * where nobody has a hook framework log to read. Plain views only, so the report screen cannot
 * fail for the same reason as the app.
 */
internal object CrashGuard {
    private const val FILE = "last_crash.txt"

    fun install(context: Context) {
        val file = File(context.filesDir, FILE)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val text = StringWriter()
                error.printStackTrace(PrintWriter(text))
                file.writeText("StatusBar Hider ${Variant.id} on Android ${android.os.Build.VERSION.SDK_INT}\n\n$text")
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun pending(context: Context): String? {
        val file = File(context.filesDir, FILE)
        return if (file.exists()) file.readText() else null
    }

    fun clear(context: Context) {
        File(context.filesDir, FILE).delete()
    }
}

internal class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val report = CrashGuard.pending(this) ?: ""
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(pad, pad * 2, pad, pad)
        }
        root.addView(TextView(this).apply {
            text = "Last crash"
            textSize = 20f
            setTextColor(Color.WHITE)
        })
        val body = TextView(this).apply {
            text = report
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(0xFFCCCCCC.toInt())
            setTextIsSelectable(true)
        }
        root.addView(
            ScrollView(this).apply { addView(body) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        val row = LinearLayout(this).apply { gravity = Gravity.END }
        row.addView(Button(this).apply {
            text = "Copy"
            setOnClickListener {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("crash", report))
            }
        })
        row.addView(Button(this).apply {
            text = "Continue"
            setOnClickListener {
                CrashGuard.clear(this@CrashActivity)
                startActivity(Intent(this@CrashActivity, MainActivity::class.java))
                finish()
            }
        })
        root.addView(row)
        setContentView(root)
    }
}
