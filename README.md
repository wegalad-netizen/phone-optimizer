# Phone Optimizer

Android app (Kotlin, no root) that shows where your phone's RAM and storage
cache are going, and helps you free them up with a one-tap boost.

## What it does

- **Health score (0-100)** — weighted from free RAM (50%), free storage (30%)
  and this app's junk-cache size (20%). Updates live while the app is open.
- **One-Tap Boost** — asks Android to stop background/cached processes
  (`killBackgroundProcesses`), clears this app's own cache junk, runs GC, and
  reports how much was cleared plus free RAM before/after.
- **Junk scan / clean** — sizes and deletes this app's own temp caches
  (`cacheDir`, `codeCacheDir`, external caches), which it is allowed to delete.
- **Largest app caches** — with your *Usage Access* grant, lists the user apps
  holding the most cache (via `StorageStatsManager`), sorted biggest first.
  Tap an app to open its Settings page and clear its cache there; **Kill**
  asks Android to stop that app's background processes.
- **Running now / Recently used** — processes Android reports, plus recently
  used apps from `UsageStatsManager` (also needs Usage Access).

## Honest limits (no root)

Android intentionally does **not** let a normal app:

- clear another app's cache directly — you tap through to that app's
  Settings → Storage → Clear cache (the app opens that page for you);
- force-stop foreground, persistent, or system apps — `killBackgroundProcesses`
  only works on background/cached processes, and apps can restart on their own;
- see other apps' processes/RAM reliably on modern Android — lists may be
  empty, and the app says so instead of faking numbers.

Free-RAM numbers also jump around because Android reuses cached memory rather
than leaving it idle. Judge the result by how the phone feels.

## Usage Access permission

Per-app cache sizes and recent-apps need the special
`PACKAGE_USAGE_STATS` permission, granted by you in:

Settings → Security → Usage access → Phone Optimizer → Allow

The app only reads this data locally on the phone; nothing is sent anywhere.
Without it, RAM/storage stats, boost, and junk cleaning still work — you just
don't get the per-app cache ranking.

## Permissions used

| Permission | Why |
|---|---|
| `KILL_BACKGROUND_PROCESSES` | One-tap boost asks Android to stop background apps |
| `PACKAGE_USAGE_STATS` | Per-app cache sizes + recently used apps (user-granted) |

No internet permission, no ads, no tracking.

## Build

The APK is built by GitHub Actions (`.github/workflows/build-apk.yml`) on
every push to `main`:

```bash
gradle assembleDebug --no-daemon
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Requirements: JDK 17, Gradle 8.7, Android SDK 35. Min Android 8.0 (API 26),
target Android 15 (API 35).

Debug builds are signed with the CI runner's ephemeral debug key, so if
installing an update says the signature conflicts, uninstall the old copy first.

## Project layout

```
app/src/main/java/com/blacksite/phoneoptimizer/
  MainActivity.kt   # UI (framework views, dark theme, no dependencies)
  Optimizer.kt      # RAM/storage stats, cache ranking, boost, junk cleaning
```
