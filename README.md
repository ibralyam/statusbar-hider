# StatusBar Hider (Vector / LSPosed module) v2.5.0

StatusBar Hider hides the status bar in the apps you choose, to reduce burn-in on OLED screens. When a selected app
opens, the bar is hidden right away. A swipe from the top edge shows it for a short time, then it hides again after
a delay you set (default 3 s). A single tap on the top edge shows it the same way, and so can a new notification.
The content either extends into the notch area or keeps padding below it (global setting, per-app override). As a bonus,
per app, it can also hide the navigation bar. That part depends on the ROM.

**Status: not run on a device.** The code was written against AOSP source and the public API docs, and it compiles
against the Android API 36 stubs. There was no Gradle build and no test on a phone. Every hook is fail-safe, so a
wrong guess turns off one layer and nothing else. Look for `[SBHider]` lines in the Vector log (see "Test with logcat").

## Supported systems

| Android | API | What runs |
|---|---|---|
| 8.1 to 10 | 27 to 29 | L1 (fullscreen flag, cutout mode on API 28+), L3 (legacy flags), L4. No Android 11+ class is loaded. The navigation bar option uses the legacy navigation flags. No notification reveal. |
| 11 to 17 | 30 to 37 | All layers: insets hooks (L2, L5), system watchdog (L6), notification reveal (N1, N2). |

On Android 8.1 to 10 the OS controls how long the bar stays visible after a swipe. The delay setting does not
apply there, and the cutout padding layer (L5) is off.

Works on AOSP-based ROMs (LineageOS, Pixel, crDroid) and on OEM ROMs (One UI, HyperOS, ColorOS, Funtouch OS). It needs
root and a Vector / LSPosed setup, for example Zygisk Next.

## Layers

| Layer | Where | Hook | What it does |
|---|---|---|---|
| L1 | App | `ViewRootImpl.setLayoutParams` | Forces `FLAG_FULLSCREEN` on the main window. Forces the display cutout mode (`ALWAYS` on API 30+, `SHORT_EDGES` on API 28 and 29) so there is no black bar at the notch. |
| L2 | App (API 30+) | `InsetsController.show`, `setSystemBarsBehavior` | Removes the status bar bit from app `show()` requests, and the navigation bar bit when you hide it for that app. Keeps system bars transient. |
| L3 | App | `Activity.onPostCreate`, `onResume`, `onWindowFocusChanged` | Hides the status bar (and the navigation bar, when you hide it for that app) at start and again on resume and focus. |
| L4 | App | `View.setSystemUiVisibility` | Adds the legacy fullscreen and sticky immersive flags. With the navigation bar option it also adds `HIDE_NAVIGATION` and the `LAYOUT_*` flags. |
| L5 | App (API 30+) | `WindowInsets.getInsets` | While the status bar is hidden, reports the notch height as the top inset so apps keep their top buttons below the camera hole. |
| L6 | system_server (API 30+) | `InsetsPolicy.showTransient` | Hides the transient bars after your chosen delay, only when the focused app is a selected app. |
| E1 | App | `Window.setStatusBarColor`, `setNavigationBarColor`, `setDecorFitsSystemWindows`, `set*BarContrastEnforced` | Per app edge to edge. Lays the app out behind the status and navigation bars and makes them transparent. Stops the app from turning them opaque again. Applied with L3. |
| T1 | App (API 30+) | `Activity.dispatchTouchEvent` | A single tap in the top strip shows the bar for the auto-hide delay. Moves in the strip count as a swipe and show nothing. |
| N1 | system_server (API 30+) | `NotificationManagerService.enqueueNotificationInternal` | Sees a new notification and sends a protected broadcast to the selected apps. Never changes or blocks the notification. |
| N2 | App (API 30+) | `Activity.onResume`, `onPause` | While a selected app is on screen it listens for that broadcast, shows the bar, and hides it again after the delay. |

Every layer is installed on its own. If one fails (for example an OEM renamed a method), the others keep working.
The log line shows the result. A `+` means the layer is on, a `-` means it failed:

```
[SBHider] com.example.app api=36 engine=legacy cutout=true padding=true fullscreen=false: +layoutParams +insetsShow +behavior +lifecycle +legacyFlags +notifReveal +cutoutPadding
```

### How a layer stays fail-safe

All feature code talks to the `Engine` interface, never to a framework directly. Hooks are built with `before` and
`after` helpers that catch everything, and each layer is installed inside `step`, which records `+name` or `-name`
(`Engine.kt`, `AppProcessHooks.kt`):

```kotlin
internal inline fun after(tag: String, crossinline block: (Call) -> Unit): Hook = object : Hook {
    override fun after(call: Call) {
        try { block(call) } catch (t: Throwable) { SbLog.e(tag, t) }
    }
}

fun step(name: String, block: () -> Unit) {
    try { block(); report.append(" +").append(name) }
    catch (t: Throwable) { report.append(" -").append(name); SbLog.e("$name@$pkg", t) }
}

step("layoutParams") { hookLayoutParams(engine, forceCutout) }
if (sdk >= API_R) step("insetsShow") { InsetsHooks.hookShow(engine, fullscreen) }
```

A hook that finds nothing throws (`check(count > 0) { "InsetsController.show not found" }`), so `step` marks it `-`.

### Notch and padding (the core of the module)

Two global switches, each with a per-app override (0 = follow global, 1 = on, 2 = off):

- **Extend into the notch area** (L1): the window uses the cutout mode `ALWAYS` (API 30+) or `SHORT_EDGES` (API 28 and 29), so
  content is drawn behind the camera cutout and the hidden status bar. This is what removes the black strip.
- **Keep padding below the notch** (L5): while the bar is hidden, `WindowInsets.getInsets` reports the cutout height as the top
  inset, so apps keep their top buttons below the camera. Turn it off for an app that should fill the whole screen.

On a phone without a cutout both settings change nothing visible.

### Hide navigation bar (per app, bonus)

Not a new layer. It is a flag, `Config.fullscreenFor(pkg)` (stored as the `fullscreen` set), that widens what L2, L3 and L4
already do. It is true only for packages that are also selected, so deselecting an app clears it. The UI calls it
"Hide navigation bar" and it is optional: the notch and status bar behavior above works without it.

```kotlin
var types = WindowInsets.Type.statusBars()
if (fullscreen) types = types or WindowInsets.Type.navigationBars()
controller.hide(types)

val blocked = WindowInsets.Type.statusBars() or
    (if (fullscreen) WindowInsets.Type.navigationBars() else 0)
```

L6 needs no change: it already hides every transient bar for a selected app, navigation included. Some ROMs ignore
a hidden navigation bar (three-button mode on some OEM skins, gesture hints). That is why this is best effort.

### Edge to edge (per app)

Draws an app behind the status and navigation bars, with transparent bars, like the edge to edge pictures in the Android
documentation. Switch it on in the long-press dialog of an app. Turning it on also selects the app.

```kotlin
window.addFlags(FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
window.clearFlags(FLAG_TRANSLUCENT_STATUS or FLAG_TRANSLUCENT_NAVIGATION)
window.statusBarColor = Color.TRANSPARENT
window.navigationBarColor = Color.TRANSPARENT
window.isNavigationBarContrastEnforced = false
window.setDecorFitsSystemWindows(false)
```

Below API 30 the last line becomes `SYSTEM_UI_FLAG_LAYOUT_STABLE`, `LAYOUT_FULLSCREEN` and `LAYOUT_HIDE_NAVIGATION`. The
color, contrast and fit setters are also hooked so the app cannot undo the mode later. Apps that target Android 15 or
newer are already edge to edge, so for them this mostly turns off the navigation bar contrast scrim. Content that ignores
insets runs under the bars, so some apps show buttons under the clock. That is expected, and the switch is per app.
It is not run on a device yet.

### Tap on the top edge

T1 is a `before` hook on `Activity.dispatchTouchEvent`. A touch that starts in the status bar strip (the `status_bar_height`
dimension, limited to 16 to 48 dp) is taken by the module. If it ends within 300 ms without moving past the touch slop, it is a
tap and `NotifReveal.reveal` runs, the same path the notification broadcast uses. If it moves, it is a swipe: it is still
taken, nothing is shown, and the real swipe from the top keeps working, because the system reads that touch separately.
While a reveal is running the hook steps aside. The option is on by default and can be turned off in Notch & auto-hide.

### Notification reveal

N1 runs in `system_server` after `enqueueNotificationInternal`. It skips ongoing notifications (optional), applies a
cooldown so a burst counts once, and sends the broadcast from a background thread (`NotifReveal.kt`):

```kotlin
val notification = call.args.firstOrNull { it is Notification } as? Notification ?: return
val ongoing = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE
if (config.notifIgnoreOngoing && notification.flags and ongoing != 0) return
synchronized(this) {
    if (now - lastAt < config.notifCooldownMs) return
    lastAt = now
}
worker.post { for (pkg in targets) sendToAllUsers(context, Intent(ACTION).setPackage(pkg)...) }
```

`sendToAllUsers` calls `sendBroadcastAsUser(intent, UserHandle.ALL, "android.permission.STATUS_BAR")` by reflection, so
work-profile and dual-app copies get it, and falls back to `sendBroadcast`.

N2 registers a receiver while the activity is resumed. The receiver is exported because the sender is `system_server`,
but it requires `android.permission.STATUS_BAR`, which third-party apps do not hold, so no other app can trigger it:

```kotlin
val permission = "android.permission.STATUS_BAR"
if (Build.VERSION.SDK_INT >= 33)
    activity.registerReceiver(receiver, filter, permission, null, Context.RECEIVER_EXPORTED)
else
    activity.registerReceiver(receiver, filter, permission, null)
```

During a reveal `NotifReveal.active` is true. L1 stops adding `FLAG_FULLSCREEN`, L2 lets `show()` through, L4 stops
adding flags, and L3's `enforce` returns early. The timer then runs `finish`, which re-applies L3:

```kotlin
private fun reveal(activity: Activity, fullscreen: Boolean, ms: Long) {
    active = true
    activity.window?.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
    InsetsHooks.showStatusBar(activity)
    main.postDelayed({ finish(activity, fullscreen) }, ms)
}
private fun finish(activity: Activity, fullscreen: Boolean) {
    active = false
    activity.window?.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
    InsetsHooks.hideBars(activity, fullscreen)
}
```

L6 does not fire here, because the reveal uses `show()`, not `showTransient`. The reveal needs System Framework in
the Vector scope. If either hook (`onResume` or `onPause`) is missing, the whole layer turns itself off (`-notifReveal`),
because without `onPause` receivers would never be released.

### Android 17 and future versions

Nothing in the hook code is compiled against Android 17 internals. Classes are found by name at run time, fields are
read through reflection with fallback names, and any missing member turns off only that layer. The system watchdog
logs why it is off, for example `system: no hide-transient method (api=37), watchdog off`. N1 logs
`system: NotificationManagerService not found, notification reveal off`.

## Two entry points

| API | Entry | Files |
|---|---|---|
| Legacy (82) | `HookEntry` | `assets/xposed_init`, manifest meta-data |
| Modern libxposed (101 and up) | `ModernModule` | `META-INF/xposed/java_init.list`, `module.prop`, `scope.list` |

Both entry points use the same feature code through the `Engine` interface. `LegacyEngine` uses `XposedBridge`.
`ModernEngine` uses `XposedModule.hook(...).intercept(...)`. The modern entry is compiled against libxposed API
102.0.0 and declares `minApiVersion=101` and `targetApiVersion=102`.

**Settings in modern mode.** The manager screen writes a world-readable preferences file. In modern mode the hooks
first try the framework remote preferences. If those are empty they fall back to that same file through
`XSharedPreferences`. Writing remote preferences from the manager screen is not built yet. If the settings do not
reach the hooks on a modern-only framework, build a legacy-only APK.

**Legacy-only build (default).** The default build excludes the modern entry, because the legacy build was the one
verified on Vector 2.2 / Android 16. To add the modern entry, run the workflow with `modern_entry=true` or build with
`-PmodernEntry=true`:

```
gh workflow run build.yml -f modern_entry=true
gradle :app:assembleDebug -PmodernEntry=true
```

## Execution layer

Anything privileged (restart, reboot, log export, scope sync, orientation) goes through `Executor`, never straight to
`su`. The UI only knows `Controller`. Today only the root backend exists. Shizuku is a placeholder that reports
"unavailable" (`Exec.kt`):

```kotlin
internal interface Executor {
    val mode: ExecMode
    fun run(command: String, timeoutMs: Long = EXEC_TIMEOUT_MS): ExecResult
}

internal object SuExecutor : Executor {
    override fun run(command: String, timeoutMs: Long): ExecResult = try {
        val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        ...
    } catch (t: Throwable) { ExecResult.unavailable(t.message ?: "su not available") }
}
```

To add Shizuku: write one `Executor`, set `ExecMode.SHIZUKU.implemented = true`, return it from `ExecBackends.resolve`.
Nothing in the UI changes. A denied `su` still starts and exits non-zero, so callers check `result.ok`, not only
`result.unavailable`.

## Build

GitHub Actions builds the APK on every push to `main` (workflow `build`). It uses JDK 17, Android Gradle Plugin
9.5.0, Gradle 9.6.0, `compileSdk` 37 and `minSdk` 27. The artifact is named `StatusBarHider-debug`. The debug build
uses a fixed keystore (`app/debug.keystore`), so `pm install -r` works for updates.

Locally:

```
gradle :app:assembleDebug
```

The legacy Xposed API 82 comes from `https://api.xposed.info/`. If that host is not reachable, put
`XposedBridge-api-82.jar` in `app/libs/` and replace the dependency with `compileOnly(files("libs/XposedBridge-api-82.jar"))`.

## Install and set up

1. Install the APK.
2. In Vector, turn on **StatusBar Hider**.
3. In the module scope, select **System Framework** and every app you want to hide the status bar in. System
   Framework is needed for the auto-hide timer (L6) and for notification reveal (N1). Put the module itself in scope
   too, so the manager screen can show that it is active.
4. Reboot once.
5. Open the manager screen and select the apps.
6. Force stop each selected app. Settings are read when an app process starts.

## Manager screen

Two tabs, Home and Apps. Tap the floating bottom bar or swipe sideways; the pill under the tabs follows the finger. Everything else opens as a sheet that grows out of
the view you tapped.

- **Home:** hero banner (opens Appearance), pills (apps, screen orientation, and the backend name only after root has really answered), environment cards (framework,
  scope), two tiles, device info (expanded by default).
- **Notch & auto-hide** tile: global notch options, auto-hide timer and delay, tap on the top edge, and notification reveal (ignore
  ongoing, cooldown). Changes are staged and written on **Apply**.
- **Updates & backup** tile: on-demand release check, Import and Export.
- **Apps:** search with a clear button, chips (All, Selected, Nav hidden, User, System), Select All / Deselect All for the shown
  rows, a count line (shown of total, selected, nav hidden) and a scope line. Tap a row to select it. The corner
  button on a row toggles "Hide navigation bar". Long-press opens notch, padding and navigation options for that app.
- **Top bar:** logo menu (Choose image, Reset, Pin to home screen), About, Save log (long-press: pause or resume
  logging, clear logs), Restart menu (Reboot, Quick restart, SystemUI, selected apps).
- **Pull down** on Home or Apps reloads the app list and syncs the Vector scope.
- **Appearance:** accent, surface, banner, launcher icon, language, bottom bar style, monospace text, icons, badges,
  compact rows, pull to refresh, haptics.

## Backup file

Export saves a JSON file with the selected apps, the global settings, the hide-navigation-bar set (`fullscreen`), the edge to edge set (`edge`) and the per-app
overrides. Import asks for confirmation, then replaces your current selection and settings. Old backups (no
`fullscreen` or `edge` array, no notification keys) still import. Example:

```json
{
  "format": "sbhider-backup",
  "version": 1,
  "settings": {
    "force_cutout": true,
    "keep_cutout_padding": true,
    "system_watchdog": true,
    "autohide_ms": 3000,
    "tap_reveal": true,
    "notif_reveal": true,
    "notif_ignore_ongoing": true,
    "notif_cooldown_s": 5,
    "logging": true
  },
  "targets": ["com.android.chrome", "com.zhiliaoapp.musically"],
  "fullscreen": ["com.zhiliaoapp.musically"],
  "edge": ["com.android.chrome"],
  "overrides": {
    "com.example.app": { "cutout": 2, "padding": 0 }
  }
}
```

Override values: 0 = use global setting, 1 = always on, 2 = always off. Names in `fullscreen` that are not in `targets`
are dropped on import.

## Test with logcat

```
su -c "logcat -c"
su -c "am force-stop com.zhiliaoapp.musically"
su -c "monkey -p com.zhiliaoapp.musically -c android.intent.category.LAUNCHER 1"
sleep 4
su -c "logcat -d" | grep SBHider
```

Expect one app line with `+` marks and one `system:` line after boot. Then check by eye: the bar is hidden when the
app opens, a swipe from the top shows it, and it hides again after your delay. For notification reveal, post a test
notification from another app and watch the bar appear and leave after the delay:

```
su -c "cmd notification post -t Test sbhider-test hello"
```

## Diagnostic log export

**Save log** (top bar) writes one text file through the system file picker. Layout:

1. Header: version, time, API, device, ROM, backend, whether settings are readable, the config, language, targets.
2. The last 250 lines of the newest `/data/adb/lspd/log/modules_*.log`, unfiltered.
3. A logcat excerpt (`main,system,crash`, last 6000 lines) filtered to `SBHider`, `LSPosed`, `lspd`, `Xposed`,
   `Vector`, `InsetsController`, `InsetsPolicy`, `ActivityTaskManager`, `AndroidRuntime`, capped at 250 lines.
4. Everything is passed through `Redact` last: e-mail, IPv4 and IPv6, MAC, tokens and passwords, long hex ids, URL
   queries. Package names and error text stay, because debugging needs them.

It is one root command, so the permission prompt shows once. A refused or timed-out `su` falls back to the app's own
log lines instead of writing a half-empty file. Illustrative sample (the format is real, the values are made up):

```
StatusBar Hider 2.5.0 (io.github.ibralyam.sbhider)
Time: 2026-12-08 05:51:12 +0700
Android: 16 (API 36)
Device: samsung SM-A505F
ROM: InfinityX-A16-20261201
Backend: su
Settings readable: true
Config: cutout=true padding=true watchdog=true delay=3000ms notifReveal=true ignoreOngoing=true cooldown=5s logging=true
Language: system
Targets: 3 (nav hidden 1)
Target apps: com.android.chrome, com.zhiliaoapp.musically, com.google.android.youtube
- [AUTO] Connected: Vector 2.2 (2200) (API 93)
- [ROOT] Full scope: Chrome, TikTok, YouTube
- [AUTO] Apps: 214 total, 3 selected, 3 in scope, 1 nav hidden.
- [MANUAL] Backend: Superuser

[ 2026-12-08T05:02:41.318 I/SBHider ] system: api=36 engine=legacy hide=hideTransient showTransient=1
[ 2026-12-08T05:02:41.320 I/SBHider ] system: notification reveal hooks=1
[ 2026-12-08T05:03:07.902 I/SBHider ] com.zhiliaoapp.musically api=36 engine=legacy cutout=true padding=true fullscreen=true: +layoutParams +insetsShow +behavior +lifecycle +legacyFlags +notifReveal +cutoutPadding
...

Filter: SBHider, LSPosed, lspd, Xposed, Vector, Insets*, ActivityTaskManager, AndroidRuntime
12-08 05:03:07.911  1534  1534 I SBHider: com.zhiliaoapp.musically api=36 engine=legacy ... +notifReveal +cutoutPadding
12-08 05:03:08.020  1203  1245 I ActivityTaskManager: START u0 {act=android.intent.action.MAIN cmp=com.zhiliaoapp.musically/.MainActivity}
12-08 05:11:40.455  1203  4410 W SBHider: NotifReveal.show failed: java.lang.IllegalStateException: token=<redacted> ...
12-08 05:12:02.116   903  903 D VectorModules: update check from <ip> token=<redacted>

-- Redacted: e-mail addresses, IP and MAC addresses, tokens and passwords, long hex ids, URL queries.
```

Long-press **Save log** for two actions. **Pause module logging** sets `logging=false` in the settings; `SbLog`
stops writing, and apps pick it up when they restart (system_server within about 2 seconds). The button dims while
logging is paused. **Clear logs** empties logcat and the files in `/data/adb/lspd/log/`, after a confirmation.

## Variants

Three apps are built from the same sources. They are separate on purpose. Each can be installed next to the others,
and a bug in one cannot break another. They may be merged later, once all three are proven on devices.

| Variant | Module | Package | Needs | Workflow |
| --- | --- | --- | --- | --- |
| Vector | `:app` | `io.github.ibralyam.sbhider` | Root, Zygisk, Vector | `build.yml` |
| Lite | `:lite` | `io.github.ibralyam.sbhider.lite` | Root only, any root manager | `build-lite.yml` |
| Shizuku | `:shizuku` | `io.github.ibralyam.sbhider.shizuku` | Shizuku, or adbd on a local port | `build-shizuku.yml` |

`BuildConfig.VARIANT` and `Variant.kt` choose the behavior. The Vector build always uses hooks and its sources and
manifest are unchanged apart from that field. Lite and Shizuku always use the command engine, carry no Xposed metadata
and no hook entry, and add the watcher service and boot receiver. The Shizuku artifacts are a dependency of `:shizuku`
only, so the Vector and Lite builds never resolve them.

Build locally or in CI.

```sh
gradle :app:assembleDebug
gradle :lite:assembleDebug
gradle :shizuku:assembleDebug
```

Release by pushing a tag. `lite-v2.5.0` runs `build-lite.yml` and `shizuku-v2.5.0` runs `build-shizuku.yml`. Both
publish a prerelease with the APK. The Vector workflow is untouched. Pre-releases are skipped by the update check.

## Command tier

Phases 0 to 3 of [docs/ROADMAP.md](docs/ROADMAP.md) are written and compile. They have not run on a device.

| Part | File |
| --- | --- |
| Capabilities, engines, strategy, journal | `Policy.kt` |
| Backends | `Exec.kt` (Superuser), `ExecShizuku.kt`, `ExecAdb.kt` |
| Foreground watcher and boot receiver | `WatcherService.kt` |
| Probe script | `tools/probe_command_tier.sh` |

```kotlin
internal interface PolicyEngine {
    val tier: Tier
    val capabilities: Capabilities
    fun onForeground(pkg: String?, config: Config): ExecResult
    fun clear(): ExecResult
    fun foreground(): String?
}
```

The UI hides options the active engine cannot do. The banner and the log export name the variant, engine, backend
and uid. Run the probe on each Android version first.

```sh
adb push tools/probe_command_tier.sh /data/local/tmp/probe.sh
adb shell sh /data/local/tmp/probe.sh
adb pull /data/local/tmp/probe_result.txt
```

Limits. The Shizuku coordinates `dev.rikka.shizuku:api` and `provider` 13.1.5 could not be resolved in the sandbox.
The modules share sources through the symlinks `lite/src/main/kotlin` and `shizuku/src/main/kotlin`, which point at `app/src/main/kotlin`. A `java.srcDir` was tried first and produced APKs without code. Keep the symlinks when copying the repo, and on Windows enable `git config core.symlinks true`. Each workflow fails if the APK has no `MainActivity`.
ADB talks to adbd over classic TCP, so run `adb tcpip 5555` once from a computer. Wireless debugging over TLS is
not implemented. On Android 11 and newer no command is known to hide the bar, so command variants report no
capabilities there. The Lite and Shizuku update check still reads the repository's latest release.

## Known limits

- Not run on a device. Expect to adjust names that an OEM changed.
- Hiding the navigation bar is best effort. Some ROMs ignore it, and an old app that does not use
  edge-to-edge will draw its content under the bars.
- Notification reveal needs Android 11+, System Framework in the Vector scope, and a restart of the target apps after
  you change its settings. It does not know about notification channels or priority, only the ongoing flags.
- Remote preferences are not written by the manager screen (see "Settings in modern mode").
- The watchdog depends on internal names in `InsetsPolicy` (`mDisplayContent`, `mCurrentFocus`, `mGlobalLock`). It
  turns itself off if they are missing.
- Setting changes need a force stop of the app. Scope changes in Vector usually need a reboot. A SystemUI restart does
  not reload `system_server` hooks; Quick restart or a reboot does.
- `MODE_WORLD_READABLE` only works while the module is active in Vector. The manager screen shows a warning if not.
- The update check needs the INTERNET permission, runs only when you tap, and only opens the release page.
- Orientation, Reboot, Quick restart and Clear logs need root. Arabic keeps a left-to-right layout (no RTL mirroring).

# Version history

## Version 2.5.0: navigation bar option, reveal, swipe tabs, updates, languages

- **Hide navigation bar per app** (bonus; the notch and status bar behavior does not depend on it). Toggle on each app row
  or in its long-press dialog, filter chip "Nav hidden", badge on the row. Included in backups. Turning it on also selects the app.
- **Edge to edge per app** (E1). Draws the app behind transparent status and navigation bars. Switch in the long-press dialog, badge "Edge" on the row, included in backups.
- **Tap on the top edge** (T1) shows the bar like the swipe does. On by default, can be turned off.
- **Swipe between tabs.** The pages follow the finger, the bottom pill follows the pages, and a short fling or a drag past a third of the
  width commits. Sideways scrollers (chip rows) and sliders keep their own drags.
- **Banner:** the backend name (Superuser) shows only once root has answered. The phone drawing no longer has a notch or camera dot.
- **About** is complete: features, getting started, layers (L1 to L6, N1, N2), architecture, compatibility, limits, history, credits.
- **Reveal on notification** (N1, N2). Cooldown 0 to 30 s, optional ignore of ongoing notifications. Broadcast is
  protected by `android.permission.STATUS_BAR` and goes to all users.
- **Updates & backup.** On-demand GitHub release check (6 s connect, 8 s read timeout, 256 KB cap). Offline, timeout,
  rate limit (403/429), server (5xx) and bad reply are separate messages. A 404 means "no release yet". Import and export sit at the bottom of the same sheet.
- **Restart bubble menu** under the top-right button: Reboot, Quick restart, SystemUI, selected apps. Reboot and Quick
  restart ask first.
- **Logo bubble menu** (tap the round logo): Choose image, Reset, Pin to home screen.
- **Pull down to refresh** on Home and Apps. The page is moved by the touch listener itself, so scrolling and the tab
  swap are untouched.
- **Better log export** with config, targets, tailed module log, filtered logcat and redaction (see above).
- **Sheets** drag down from anywhere once the inner scroll is at the top. A tick marks the dismiss threshold.
  Unapplied changes in Notch & auto-hide nudge the sheet instead of closing it.
- **Apps screen:** search clear button and 120 ms debounce, scope line (synced, partial, not synced, syncing) that
  matches the Home cards, density, icon and badge options.
- **Appearance:** language (system, English, Indonesian, Chinese, Spanish, Russian, Portuguese, Arabic, Hindi,
  Japanese), glass bottom bar, monospace technical text. The orange accent was removed.
- Backup export and import run off the main thread.
- Version code 7, version name 2.5.0.


## Version 2.4.0: orientation, one control sheet, spring tabs

- **Notch and auto-hide** are one tile and one sheet. The delay slider dims while the timer is off.
- **Screen orientation pill** in the hero, in place of the delay pill. Tap cycles Auto (sensor), 0, 90, 180, 270. Hold it to pick directly. The circular arrow turns to the angle, forward only. It sets the system `accelerometer_rotation` and `user_rotation` values, so it needs root or the "Modify system settings" permission. 180 works only on ROMs that allow it.
- **Tabs** (Home, Apps) changed only by tapping the bottom bar in this version (swiping arrived in 2.5.0). The active pill stretches and glides on a damped spring (ratio 0.75, under 2 percent overshoot). Pages cross-fade with a small drift and scale, from their live state if tapped mid-swap.
- **Device info** opens expanded by default and can still be collapsed.
- **About** ends with the repository and the contributor profile (links open the browser).
- The activity handles rotation itself (`configChanges`), so a rotation change does not recreate it.
- Unused strings and glyphs were removed. The app contains no reference to other projects.
- Hook and engine code is unchanged. Not run on a device.

## Version 2.3.0: fewer tabs, morphing sheets

- **Two tabs.** Home and Apps. Appearance and About are sheets now.
- **Direct triggers.** The hero banner opens Appearance. The hero pills open Apps, Auto-hide and the backend setting. Environment cards, tiles, and the top-bar icons (About, Save log, Restart) open their own sheets.
- **Morphing container.** A sheet starts at the exact bounds and corner radius of the view you tapped, grows to the target, and returns to that view's current bounds on close. Content stays at full size and fades in late, so it never looks squeezed. Scrim is 92% black. Curves are emphasized decelerate (open, 400 ms) and accelerate (close, 300 ms), without overshoot. On stop, running animations finish at once. On destroy, sheets are dropped.
- **Scope status.** Partial and unsynced scope are amber or neutral with a short explanation. Red is only for a module that Vector reports as disabled.
- After an accent or surface change, the activity recreates and the Appearance sheet reopens.
- Hook and engine code is unchanged. Not run on a device.

## Version 2.2.0: tabs, motion, execution layer

- **Tabs.** Floating bottom nav: Home, Apps, Style, About. The last tab is remembered.
- **Dialogs.** Drawn inside the activity with scale, fade and backdrop dim. Back closes the top dialog, then returns to Home, then exits.
- **Hero.** A device frame built from the real display (aspect, corner radius, cutout). Its position is fixed, so a banner style change never moves it. Banner styles: Waves, Grid, Plain.
- **Live timer.** Counts from boot (`00h 00m 00s`), because the hooks load at boot. It runs only while the module is active, the app is started and Home is visible. It stops in `onStop` and `onDestroy`.
- **Top bar.** Save Log and Restart, side by side.
  - Save Log writes a text file through the system file picker: an environment header plus `SBHider` lines from logcat and Vector module logs. Without a backend it falls back to the app's own log lines.
  - Restart offers SystemUI, the selected apps (confirm above 5), or one app. Restarting SystemUI does not reload `system_server` hooks. Reboot for L6.
- **Environment.** Two compact cards (Framework, Scope). Tap for the long explanation and manual notes.
- **Execution layer.** `Exec.kt` defines `ExecMode` and `Executor`. `SuExecutor` works now. `SHIZUKU` is a placeholder that reports "unavailable". To add it, write one `Executor` and map it in `ExecBackends.resolve`. `Controller` holds restart, log and sync logic and owns no views.
- **Files.** `MainActivity` is a thin coordinator. Pages: `HomePage`, `AppsPage`, `StylePage`, `AboutPage`. Shared: `Session`, `Ui`, `Motion`, `Dialogs`, `BottomNav`.
- Hook and engine code is unchanged.

Not run on a device. The code compiles against the Android API 36 stubs and was reviewed, but there was no Gradle build here.

## Version 2.1.0: new manager screen

One scrolling page. No tabs.

- **Hero banner** with status chips (active, selected apps, auto-hide delay). The default banner is pure black line art, so most pixels stay off on an OLED panel.
- **Runtime card** replaces any "official build" badge. It shows the framework and the scope, and tags every line with where the data came from.
- **Four tiles**: Auto-hide, Notch, Backup, Appearance.
- **Appearance**: accent presets, OLED black or Graphite surface, custom banner, custom logo, launcher icon choice.
- **Apps**: search, filter chips, Select All and Deselect All for the shown rows, per-app notch override (long-press).

### What is read automatically, what needs root, what is manual

| Item | Source | Notes |
|---|---|---|
| Module active | AUTO | The manager process is hooked, and the hook answers. No root. |
| Hook entry and API number | AUTO | Legacy build: the legacy API number (93). Modern build: framework name, version, code and API, through reflection. |
| Framework name, version, version code | ROOT | Read from the Vector `module.prop` under `/data/adb/modules` when you tap Sync with root. |
| Real Vector scope and enabled state | ROOT | Copies `modules_config.db` to the app cache, reads it, deletes the copy. Needs root and a Vector schema with the `modules` and `scope` tables. |
| Missing apps in scope, missing System Framework | ROOT | Computed by comparing your selection with the synced scope. |
| Which apps get hidden | MANUAL | Your selection in this screen. |
| Framework label and scope note | MANUAL | The pencil button. Shown only when nothing better is known. |
| Editing the Vector scope | Not possible | Only the Vector manager can change it. This module can only tell you what is missing. |

The synced result is cached, so the card still shows the last sync after a restart. Each sync is a user action. The screen never runs `su` on its own.

### Launcher icon

Three `activity-alias` entries own the launcher filter: `.IconLight`, `.IconDark` (default) and `.IconNone`. `MainActivity` has no launcher filter itself.

- Switching enables the new alias first and checks it, then disables the others.
- On every start the screen repairs the state: if no alias is enabled it enables the dark one, and if more than one is enabled it keeps one.
- All three are adaptive icons with a `monochrome` layer for themed icons.

Limits you cannot code around:

- The launcher decides the mask shape, the colors and when it refreshes. Some need a restart or a few seconds.
- Themed icons need Android 13 or newer, with the option on in the launcher. Older Android shows the normal layers.
- "No background" is a transparent background layer. How it looks depends on the launcher and wallpaper.
- Icon packs and some OEM theme engines replace the icon completely.
- Android cannot change the icon image of the app at runtime. A custom logo is therefore offered as a pinned home screen shortcut, which is a separate icon.
- The Vector manager lists the app with the manifest default icon (dark).

### Customization storage

Banner and logo are copied into the app's private storage after you pick them, so nothing depends on the original file. Theme and image settings live in a private preferences file. The hooks only read the separate `config` file, so none of this reaches other processes.

### Build default

The default build is legacy-only, and the debug build uses a fixed keystore (`app/debug.keystore`), so `pm install -r` works for updates. If you installed an older CI build, uninstall it once.

## Version 2.0.0

- US English only. All UI text is in `values/strings.xml`.
- Select All / Deselect All. They only apply to the apps that are shown with the current search, chip, and filter.
- Quick filter chips: All, Selected, User Apps, System Apps.
- Adjustable auto-hide delay (1.0 to 10.0 seconds, default 3.0) for the system watchdog.
- Two entry points in one APK: legacy Xposed API 82 and modern libxposed API (101 and up).
- Per-app notch options: you can turn off "extend into the notch area" and "keep padding below the notch"
  for one app without changing the global setting. Long-press an app to open them.
- Export and import of your selected apps and settings as a JSON file (Storage Access Framework).
- Android 8.1 (API 27) to Android 17 (API 37).
- Version code 2, version name 2.0.0.
