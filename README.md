# StatusBar Hider (Vector / LSPosed module) v2.0.0

StatusBar Hider hides the status bar in the apps you choose. This helps prevent screen burn-in on OLED screens.
When you open a selected app, the status bar is hidden right away. Swipe down from the top edge and it shows for a
short time, then hides again after 3 seconds (you can change the delay).

**Status: not tested on a device yet.** The code was written against the AOSP source and the public API docs,
and every hook is fail-safe. Check the Vector log for lines that start with `[SBHider]`.

## What is new in 2.0.0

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

## Supported systems

| Android | API | What runs |
|---|---|---|
| 8.1 to 10 | 27 to 29 | L1 (fullscreen flag and cutout mode on API 28+), L3 (legacy flags), L4. No Android 11+ class is loaded. |
| 11 to 17 | 30 to 37 | All layers, including the insets hooks (L2, L5) and the system watchdog (L6). |

On Android 8.1 to 10 the OS controls how long the status bar stays visible after a swipe. The delay setting
does not apply there, and the cutout padding layer (L5) is off.

Works on AOSP-based ROMs (LineageOS, Pixel, crDroid) and on OEM ROMs (One UI, HyperOS, ColorOS, Funtouch OS).
It needs root with a Vector / LSPosed setup (for example Zygisk Next).

## Layers

| Layer | Where | Hook | What it does |
|---|---|---|---|
| L1 | App | `ViewRootImpl.setLayoutParams` | Forces `FLAG_FULLSCREEN` on the main window. Forces the display cutout mode (`ALWAYS` on API 30+, `SHORT_EDGES` on API 28 and 29) so there is no black bar at the notch. |
| L2 | App (API 30+) | `InsetsController.show`, `setSystemBarsBehavior` | Removes the status bar bit from app `show()` requests. Keeps system bars transient. |
| L3 | App | `Activity.onPostCreate`, `onResume`, `onWindowFocusChanged` | Hides the status bar at start and again on resume and focus. |
| L4 | App | `View.setSystemUiVisibility` | Adds the legacy fullscreen and sticky immersive flags. |
| L5 | App (API 30+) | `WindowInsets.getInsets` | While the status bar is hidden, reports the notch height as the top inset so apps keep their top buttons below the camera hole. |
| L6 | system_server (API 30+) | `InsetsPolicy.showTransient` | Hides the transient status bar after your chosen delay, only when the focused app is a selected app. |

Every layer is installed on its own. If one fails (for example an OEM renamed a method), the others keep working.
The log line shows the result, for example:
`[SBHider] com.example.app api=36 engine=legacy cutout=true padding=true: +layoutParams +insetsShow +behavior +lifecycle +legacyFlags +cutoutPadding`
A `+` means the layer is on. A `-` means it failed.

### Android 17 and future versions

Nothing in the hook code is compiled against Android 17 internals. Classes are found by name at run time,
fields are read through reflection with fallback names, and any missing member turns off only that layer. The
system watchdog logs why it is off, for example `system: no hide-transient method (api=37), watchdog off`.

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
reach the hooks on a modern-only framework, build a legacy-only APK (see below).

**Legacy-only build (default).** The default build now excludes the modern entry, because it was verified on Vector 2.2 / Android 16. To add the modern entry, run the workflow with `modern_entry=true` or build with `-PmodernEntry=true`. The old note follows:

```
gh workflow run build.yml -f modern_entry=false
```

or locally: `gradle :app:assembleDebug -PmodernEntry=false`.

## Build

GitHub Actions builds the APK on every push to `main` (workflow `build`). It uses JDK 17, Android Gradle Plugin
9.5.0, Gradle 9.6.0, `compileSdk` 37, and `minSdk` 27. The artifact is named `StatusBarHider-debug`.

Locally:

```
gradle :app:assembleDebug
```

The legacy Xposed API 82 comes from `https://api.xposed.info/`. If that host is not reachable, put
`XposedBridge-api-82.jar` in `app/libs/` and replace the dependency with `compileOnly(files("libs/XposedBridge-api-82.jar"))`.

## Install and set up

1. Install the APK.
2. In Vector, turn on **StatusBar Hider**.
3. In the module scope, select **System Framework** and every app you want to hide the status bar in.
   The module itself should be in scope too, so the manager screen can show that the module is active.
4. Reboot once.
5. Open the manager screen and select the apps.
6. Force stop each selected app. Settings are read when an app process starts.

The manager screen lists user apps and system apps. Turn on "Show all packages" to also list packages without a
launcher icon. Use the chips to narrow the list.

## Manager screen

- **Chips:** All, Selected, User Apps, System Apps.
- **Select All / Deselect All:** only the apps that are shown. A confirmation appears when more than 20 apps would be selected.
- **Long-press an app:** notch options for that app (use global setting, always on, always off).
- **Menu (three dots):** Settings, Export backup, Import backup.
- **Settings:** extend into the notch area, keep padding below the notch, auto-hide watchdog on or off, auto-hide delay.

## Backup file

Export saves a JSON file with the selected apps, the global settings, and the per-app overrides. Import asks for
confirmation, then replaces your current selection and settings. Example:

```json
{
  "format": "sbhider-backup",
  "version": 1,
  "settings": {
    "force_cutout": true,
    "keep_cutout_padding": true,
    "system_watchdog": true,
    "autohide_ms": 3000
  },
  "targets": ["com.android.chrome", "com.zhiliaoapp.musically"],
  "overrides": {
    "com.example.app": { "cutout": 2, "padding": 0 }
  }
}
```

Override values: 0 = use global setting, 1 = always on, 2 = always off.

## Test with logcat

```
su -c "logcat -c"
su -c "am force-stop com.zhiliaoapp.musically"
su -c "monkey -p com.zhiliaoapp.musically -c android.intent.category.LAUNCHER 1"
sleep 4
su -c "logcat -d" | grep SBHider
```

Expect one app line with `+` marks and one `system:` line after boot. Then check the behavior by eye:
the status bar is hidden when the app opens, a swipe from the top shows it, and it hides again after your delay.

## Known limits

- Not tested on a device. Expect to adjust names that an OEM changed.
- Remote preferences are not written by the manager screen (see "Settings in modern mode").
- The watchdog depends on internal names in `InsetsPolicy` (`mDisplayContent`, `mCurrentFocus`, `mGlobalLock`).
  It turns itself off if they are missing.
- Forcing fullscreen on an old app that does not use edge-to-edge makes its content use the status bar area.
- Setting changes need a force stop of the app. Scope changes in Vector usually need a reboot.
- `MODE_WORLD_READABLE` only works while the module is active in Vector. The manager screen shows a warning if not.
