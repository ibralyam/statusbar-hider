# Roadmap: running without Vector

Status: Phases 0 to 3 are written and compile, split into three apps. None of it has run on a device.
Items marked **unverified** come from memory or secondary sources and must be tested before they are relied on.

## Variants

Decision. Hook, Lite and Shizuku ship as three separate apps until all three are proven on devices. Merging is a later
step. The split lives in Gradle modules `:app`, `:lite` and `:shizuku`, with one workflow each. See the README.

## Implementation status

| Phase | Written | Where | Still open |
| --- | --- | --- | --- |
| 0 Probe | Yes | `tools/probe_command_tier.sh` | Run it on real devices and record the table |
| 1 Engines | Yes | `Policy.kt`, `Session.engine()`, UI gating | Hook tier untouched, command tier unverified |
| 2 Superuser | Yes | `CommandEngine`, `WatcherService`, `BootReceiver` | One strategy only, for API 27 to 29, unverified |
| 3 Shizuku and ADB | Yes | `ExecShizuku.kt`, `ExecAdb.kt` | Not run. Shizuku needs the API artifact. ADB is classic TCP only |

Honest capabilities. On Android 11 and newer no strategy exists, so `Capabilities.NONE` is returned and the UI says no
command is known to work. On Android 8.1 to 10 the `policy_control` strategy is offered but marked unverified. The
command tier never hides notch padding, the navigation bar, tap reveal or notification reveal.

Restore rules. `CommandState` is a journal in its own preferences file. It stores the original value before the first
change. The system is put back when the watcher stops, when the switch is turned off, when the watcher loses its
backend six checks in a row, at boot when the watcher is off, and when the manager opens with the watcher off.
It cannot help if power is lost between a change and its journal write.

Run the probe.

```sh
adb push tools/probe_command_tier.sh /data/local/tmp/probe.sh
adb shell sh /data/local/tmp/probe.sh
adb pull /data/local/tmp/probe_result.txt
```

## Goal

Today StatusBar Hider needs root, Zygisk and Vector. The aim is three tiers that share one manager UI and one config.

| Tier | Needs | Works by |
| --- | --- | --- |
| Hook | Root, Zygisk, Vector | In-process hooks, as today |
| Superuser only | Root, no Vector | Commands run through `su`, plus a small watcher |
| Non-root | Shizuku, Dhizuku or wireless ADB | The same commands, run with shell privileges |

The hook tier stays the most complete. The other tiers trade reach for a simpler setup.

## What each tier can and cannot do

| Feature | Hook | Superuser only | Non-root |
| --- | --- | --- | --- |
| Hide status bar per app | Yes | Unverified, depends on a command | Unverified, same command |
| Notch padding per app | Yes | No, needs in-process hooks | No |
| Block an app's own show requests | Yes | No | No |
| Hide navigation bar per app | Best effort | Unverified | Unverified |
| Reveal on notification | Yes | Possible through a listener, unverified | Needs notification access |
| Log export | Yes | Yes | Partial, shell can read logcat |

Rows marked No are limits of the approach, not missing work. Without code running inside the app, the module cannot change its window flags or insets.

## Architecture

Split the work into two engines behind one interface.

- `HookEngine` is the current path. It is chosen when the module is active in Vector.
- `CommandEngine` applies a policy by running commands through an `Executor`.

The `Executor` and `ExecMode` types already exist. `ExecMode.SHIZUKU` is a placeholder. Add one `Executor` per backend:

| Backend | Executor | Runs as |
| --- | --- | --- |
| `SuExecutor` | exists | root |
| `ShizukuExecutor` | new | shell (uid 2000) or root, as Shizuku was started |
| `AdbExecutor` | new | shell, over wireless debugging |
| `DhizukuExecutor` | new | device owner delegate, narrow scope |

The UI reads a `Capabilities` value from the active engine and hides or disables options it cannot honor. It never shows a switch that does nothing.

```kotlin
internal interface Capabilities {
    val hideStatusBar: Boolean
    val notchPadding: Boolean
    val hideNavigationBar: Boolean
    val notifReveal: Boolean
}

internal interface PolicyEngine {
    val capabilities: Capabilities
    fun apply(config: Config): ExecResult
    fun clear(): ExecResult
}
```

## Phases

### Phase 0. Verify the mechanisms

Run on a real device, one Android version at a time, and record the result in this file.

- Which command hides the status bar for one foreground app on Android 8.1 to 17.
  Candidates, all **unverified**: `settings put global policy_control immersive.status=<pkg>` (believed removed in Android 11),
  `cmd statusbar` subcommands, `wm` overscan or inset commands.
- How to learn the foreground app without hooks. Candidates, all **unverified**: `dumpsys activity activities`,
  `dumpsys window`, UsageStats, an accessibility service.
- Whether the shell user may run each command. Compare shell and root.
- Which permissions can be granted once through `adb`, for example `WRITE_SECURE_SETTINGS`. **Unverified** per version.

Exit check. A table of command, Android version, uid, result. If no command hides the bar on Android 11 and newer, the command tier ships as "unsupported there" and says so in the UI.

### Phase 1. Engine split

- Move current hook installation behind `HookEngine`. No behavior change.
- Add `PolicyEngine`, `Capabilities` and a resolver that picks an engine from what is available.
- Keep `Config` as the single source. Both engines read it.

Exit check. Build passes, hook tier behaves the same, logs show which engine is active.

### Phase 2. Superuser only

- `CommandEngine` over `SuExecutor`.
- A foreground watcher that applies the policy when a selected app comes to the front and restores it when it leaves.
- Run the watcher as a foreground service with a visible notification. Handle process death by re-reading the config at start.
- Restore system state on stop and on boot. Never leave a global setting changed after the module is turned off.

Exit check. Select an app, bring it to the front, confirm the bar hides, leave the app, confirm it returns. Kill the manager, repeat.

### Phase 3. Shizuku and wireless ADB

- `ShizukuExecutor` through the Shizuku API, with the permission flow in the UI.
- `AdbExecutor` through wireless debugging, for devices without root.
- Capabilities reflect the real uid. Features that need root show as unavailable.
- Setup screen that explains what to start and what to grant, one step per row.

Exit check. Same checklist as Phase 2, on a device without root.

### Phase 4. Dhizuku and other backends

Only if Phase 0 shows a useful command that a device owner delegate can run. Otherwise drop it.

## Risks

- Commands that change global settings can leave the device in a changed state after a crash. Every apply needs a matching restore.
- A watcher polls or listens, so it uses battery. Measure it and prefer events over polling.
- Android versions differ. Each command needs a version gate and a clear "not supported here" state.
- Shizuku stops after a reboot on non-root devices. The UI must say so and offer a restart path.

## Verification checklist

- Capabilities match what actually works on the device, checked per tier.
- Turning the module off restores every changed setting.
- Reboot, then confirm the state is clean.
- Logs state engine, backend, uid and each command result.
- Log export still redacts, and includes the engine and backend in its header.
- The hook tier is unchanged by all of the above.
