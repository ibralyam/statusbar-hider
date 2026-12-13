package io.github.ibralyam.sbhider

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Watches the foreground app and lets [CommandEngine] react. Runs only in command mode.
 * The journal in [CommandState] makes it safe to be killed at any point. The next start, the
 * boot receiver or the manager screen puts the system back.
 */
internal class WatcherService : Service() {

    @Volatile private var running = false
    private var worker: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        if (!running) {
            running = true
            CommandState(this).enabled = true
            worker = Thread({ loop() }, "sbh-watcher").also { it.start() }
        }
        return START_STICKY
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.watcher_channel), NotificationManager.IMPORTANCE_MIN),
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(applicationInfo.icon)
            .setContentTitle(getString(R.string.watcher_title))
            .setContentText(getString(R.string.watcher_text))
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(ID, n)
        }
    }

    private fun loop() {
        val uiPrefs = UiPrefs(this)
        val state = CommandState(this)
        var last: String? = "\u0000"
        var failures = 0
        while (running) {
            try {
                val engine = EngineResolver.command(this, uiPrefs)
                val config = Config.from(getSharedPreferences(Prefs.FILE, MODE_PRIVATE))
                val now = engine.foreground()
                if (now == null) {
                    failures++
                } else {
                    failures = 0
                    if (now != last || state.dirty != (now in config.targets)) {
                        val r = engine.onForeground(now, config)
                        if (!r.ok) failures++ else last = now
                    }
                }
                if (failures >= MAX_FAILURES) {
                    state.lastError = "watcher stopped after $failures failed checks"
                    running = false
                    state.enabled = false
                    break
                }
                Thread.sleep(POLL_MS)
            } catch (_: InterruptedException) {
                break
            } catch (t: Throwable) {
                state.lastError = t.message ?: t.javaClass.simpleName
                failures++
                try {
                    Thread.sleep(POLL_MS)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
        EngineResolver.restoreIfDirty(this)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        val w = worker
        w?.interrupt()
        try {
            w?.join(5000)
        } catch (_: InterruptedException) {
        }
        if (w == null || !w.isAlive) return
        Thread { EngineResolver.restoreIfDirty(applicationContext) }.start()
    }

    companion object {
        const val ACTION_STOP = "io.github.ibralyam.sbhider.WATCHER_STOP"
        private const val CHANNEL = "sbh_watcher"
        private const val ID = 4107
        private const val POLL_MS = 2000L
        private const val MAX_FAILURES = 6

        fun start(context: Context) {
            val intent = Intent(context, WatcherService::class.java)
            try {
                context.startForegroundService(intent)
            } catch (t: Throwable) {
                CommandState(context).lastError = t.message ?: "could not start"
            }
        }

        /** Stops the watcher and puts the system back. Blocking, so call it off the main thread. */
        fun stop(context: Context): ExecResult {
            val app = context.applicationContext
            CommandState(app).enabled = false
            app.stopService(Intent(app, WatcherService::class.java))
            return EngineResolver.restoreIfDirty(app)
        }
    }
}

/** After a reboot: restart the watcher when it was on, otherwise clear any value left behind. */
internal class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val state = CommandState(context)
        if (state.enabled) {
            WatcherService.start(context)
        } else if (state.dirty) {
            val pending = goAsync()
            Thread {
                try {
                    EngineResolver.restoreIfDirty(context)
                } finally {
                    pending.finish()
                }
            }.start()
        }
    }
}
