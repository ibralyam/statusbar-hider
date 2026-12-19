package io.github.ibralyam.sbhider

import android.app.Activity
import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.WindowManager
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Names shared by the two halves of the notification reveal. */
internal object NotifBus {
    const val ACTION = "io.github.ibralyam.sbhider.NOTIF_REVEAL"
    const val EXTRA_MS = "ms"
}

/**
 * system_server half. Watches new notifications and tells the target apps to show their status
 * bar. It never changes or blocks a notification. The hook runs after the original method, and
 * the broadcast goes out from a background thread.
 */
internal object NotifHooks {

    private val installed = AtomicBoolean(false)

    @Volatile
    private var lastAt = 0L

    private val worker: Handler by lazy {
        val thread = HandlerThread("sbhider-notif")
        thread.start()
        Handler(thread.looper)
    }

    fun install(engine: Engine, loader: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return
        val cls = Reflect.classOrNull(loader, "com.android.server.notification.NotificationManagerService")
        if (cls == null) {
            SbLog.i("system: NotificationManagerService not found, notification reveal off")
            return
        }
        val count = engine.hookAll(
            cls,
            "enqueueNotificationInternal",
            after("Notif.enqueue") { call -> onPosted(engine, call) },
        )
        SbLog.i("system: notification reveal hooks=$count")
    }

    /** Reaches work-profile and dual-app copies too. Falls back to the owner user. */
    private fun sendToAllUsers(context: Context, intent: Intent) {
        try {
            val all = android.os.UserHandle::class.java.getField("ALL").get(null)
            val method = Context::class.java.getMethod(
                "sendBroadcastAsUser", Intent::class.java, android.os.UserHandle::class.java, String::class.java,
            )
            method.invoke(context, intent, all, "android.permission.STATUS_BAR")
        } catch (_: Throwable) {
            context.sendBroadcast(intent)
        }
    }

    private fun onPosted(engine: Engine, call: Call) {
        val config = SystemServerHooks.config(engine)
        if (!config.notifReveal || config.targets.isEmpty()) return
        val notification = call.args.firstOrNull { it is Notification } as? Notification ?: return
        val ongoing = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE
        if (config.notifIgnoreOngoing && notification.flags and ongoing != 0) return

        // One reveal per cooldown window, so a burst of messages does not keep the bar up.
        val now = System.currentTimeMillis()
        synchronized(this) {
            if (now - lastAt < config.notifCooldownMs) return
            lastAt = now
        }
        val context = call.thisObject?.let { Reflect.getField(it, "mContext") } as? Context ?: return
        val targets = config.targets.filter { config.hides(it) }
        val ms = config.autohideMs
        worker.post {
            for (pkg in targets) {
                try {
                    val intent = Intent(NotifBus.ACTION)
                        .setPackage(pkg)
                        .putExtra(NotifBus.EXTRA_MS, ms)
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    sendToAllUsers(context, intent)
                } catch (t: Throwable) {
                    SbLog.e("system.notif.send", t)
                }
            }
        }
    }
}

/**
 * App-process half (Android 11+). While a target app is on screen it listens for the broadcast,
 * lets the status bar show, and hides it again after the auto-hide delay. While [active] is set
 * the layers that normally block the bar step aside.
 */
internal object NotifReveal {

    @Volatile
    var active = false
        private set

    private val main = Handler(Looper.getMainLooper())
    private val receivers = WeakHashMap<Activity, BroadcastReceiver>()
    private var endTask: Runnable? = null

    fun install(engine: Engine, fullscreen: Boolean) {
        var count = 0
        var paused = false
        if (engine.hookMethod(
                Activity::class.java,
                "onResume",
                Reflect.types(),
                after("NotifReveal.onResume") { attach(it.thisObject as Activity, fullscreen) },
            )
        ) count++
        if (engine.hookMethod(
                Activity::class.java,
                "onPause",
                Reflect.types(),
                after("NotifReveal.onPause") { detach(it.thisObject as Activity, fullscreen) },
            )
        ) paused = true
        // Without the pause hook receivers would never be released, so the layer stays off.
        check(count > 0 && paused) { "Activity.onResume or onPause not found" }
    }

    private fun attach(activity: Activity, fullscreen: Boolean) {
        if (receivers.containsKey(activity)) return
        val ref = java.lang.ref.WeakReference(activity)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != NotifBus.ACTION) return
                val target = ref.get() ?: return
                val ms = intent.getLongExtra(NotifBus.EXTRA_MS, Prefs.DEFAULT_AUTOHIDE_MS)
                    .coerceIn(Prefs.MIN_AUTOHIDE_MS, Prefs.MAX_AUTOHIDE_MS)
                reveal(target, fullscreen, ms)
            }
        }
        val filter = IntentFilter(NotifBus.ACTION)
        // The sender is system_server, so the receiver must be exported. Requiring the STATUS_BAR
        // permission keeps other apps from sending the same broadcast.
        val permission = "android.permission.STATUS_BAR"
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(receiver, filter, permission, null, Context.RECEIVER_EXPORTED)
        } else {
            activity.registerReceiver(receiver, filter, permission, null)
        }
        receivers[activity] = receiver
    }

    private fun detach(activity: Activity, fullscreen: Boolean) {
        receivers.remove(activity)?.let {
            try {
                activity.unregisterReceiver(it)
            } catch (_: Throwable) {
            }
        }
        if (active) finish(activity, fullscreen)
    }

    // ---- tap on the top edge -------------------------------------------------------------

    private var tapTracking = false
    private var tapMoved = false
    private var tapDownX = 0f
    private var tapDownY = 0f
    private var tapDownAt = 0L

    /**
     * A single tap in the thin strip at the top edge shows the bar for [delayMs], like the swipe.
     * The strip's touches are taken so the app under it does not also get the tap. Anything that
     * moves is treated as a swipe: it is still taken, but nothing is shown, and the system's own
     * swipe from the top keeps working because it reads the touches separately.
     */
    fun installTap(engine: Engine, fullscreen: Boolean, delayMs: Long) {
        val hooked = engine.hookMethod(
            Activity::class.java,
            "dispatchTouchEvent",
            Reflect.types(android.view.MotionEvent::class.java),
            before("TapReveal") { call -> onTouch(call, fullscreen, delayMs) },
        )
        check(hooked) { "Activity.dispatchTouchEvent not found" }
    }

    private fun onTouch(call: Call, fullscreen: Boolean, delayMs: Long) {
        val event = call.args[0] as? android.view.MotionEvent ?: return
        val activity = call.thisObject as? Activity ?: return
        if (active) return
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                tapTracking = event.pointerCount == 1 && event.y <= stripHeight(activity)
                if (!tapTracking) return
                tapMoved = false
                tapDownX = event.x
                tapDownY = event.y
                tapDownAt = event.eventTime
                call.returnEarly(true)
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                if (!tapTracking) return
                val slop = android.view.ViewConfiguration.get(activity).scaledTouchSlop
                if (Math.abs(event.x - tapDownX) > slop || Math.abs(event.y - tapDownY) > slop) tapMoved = true
                call.returnEarly(true)
            }
            android.view.MotionEvent.ACTION_UP -> {
                if (!tapTracking) return
                tapTracking = false
                if (!tapMoved && event.eventTime - tapDownAt < 300L) {
                    reveal(activity, fullscreen, delayMs.coerceIn(Prefs.MIN_AUTOHIDE_MS, Prefs.MAX_AUTOHIDE_MS))
                }
                call.returnEarly(true)
            }
            android.view.MotionEvent.ACTION_CANCEL -> {
                if (!tapTracking) return
                tapTracking = false
                call.returnEarly(true)
            }
        }
    }

    /** Height of the status bar strip, with sane limits when the resource is missing. */
    private fun stripHeight(activity: Activity): Int {
        val density = activity.resources.displayMetrics.density
        val id = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
        val bar = if (id > 0) activity.resources.getDimensionPixelSize(id) else (24 * density).toInt()
        return bar.coerceIn((16 * density).toInt(), (48 * density).toInt())
    }

    private fun reveal(activity: Activity, fullscreen: Boolean, ms: Long) {
        endTask?.let { main.removeCallbacks(it) }
        active = true
        // FLAG_FULLSCREEN would keep the bar hidden, so it is off until the reveal ends.
        activity.window?.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        try {
            InsetsHooks.showStatusBar(activity)
        } catch (t: Throwable) {
            SbLog.e("NotifReveal.show", t)
        }
        val task = Runnable { finish(activity, fullscreen) }
        endTask = task
        main.postDelayed(task, ms)
    }

    private fun finish(activity: Activity, fullscreen: Boolean) {
        endTask?.let { main.removeCallbacks(it) }
        endTask = null
        active = false
        try {
            activity.window?.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            InsetsHooks.hideBars(activity, fullscreen)
        } catch (t: Throwable) {
            SbLog.e("NotifReveal.hide", t)
        }
    }
}
