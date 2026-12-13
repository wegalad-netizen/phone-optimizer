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

## v2.0 additions

- **Daily auto-boost** — schedules a `JobScheduler` periodic job that runs the
  same boost about once a day in the background (Android schedules periodic
  jobs flexibly, not at an exact time). Survives reboot; turn it off any time.
- **Battery card** — level, charging state, saver on/off, health, temperature
  and voltage, plus the user apps exempt from battery optimization
  ("Unrestricted"); tap one to set it back to Optimized.
- **Animation speed** — shows window/transition/animator scales and offers
  0.5x / Off / 1x buttons. These only write directly if
  `WRITE_SECURE_SETTINGS` was granted via ADB (below); otherwise the app opens
  Developer options so you can set the scales yourself.
- **Largest apps (total size)** — app + data + cache footprint ranking.
- **Large files cleaner** — lists files ≥ 50 MB visible via `MediaStore`
  (needs media access, requested at runtime) with a Delete button per file.
  Deletion always goes through Android's own confirmation dialog.
- **Screen time today** — per-app foreground time for today (`UsageStatsManager`
  daily interval).

Optional one-time ADB grant for direct animation control:

```bash
adb shell pm grant com.blacksite.phoneoptimizer android.permission.WRITE_SECURE_SETTINGS
```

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
| `PACKAGE_USAGE_STATS` | Per-app cache sizes, largest apps, screen time (user-granted) |
| `WRITE_SECURE_SETTINGS` | Optional animation-speed control (only if you grant it via ADB) |
| `RECEIVE_BOOT_COMPLETED` | Keeps the daily auto-boost job scheduled after reboot |
| `READ_MEDIA_IMAGES/VIDEO/AUDIO` | Optional large-files scan (runtime permission, Android 13+) |

No internet permission, no ads, no tracking.

## Build

The APK is built by GitHub Actions (`.github/workflows/build-apk.yml`) on
every push to `main`:

```bash
gradle assembleRelease --no-daemon   # signed when KEYSTORE_* env vars are set (CI secrets)
# APK: app/build/outputs/apk/release/app-release.apk
```

Requirements: JDK 17, Gradle 8.9, Android SDK 35. Min Android 8.0 (API 26),
target Android 15 (API 35).

Release builds are signed with a **stable keystore** kept in GitHub Secrets
(`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`), so
updates install over previous versions. Older builds (≤2.0) used ephemeral CI
debug keys — if Android rejects an update with a signature error for those,
uninstall the old app once and install the new one; every build from 2.1 on
uses the stable key.

The keystore file itself (`phone-optimizer-release.p12`) and its passwords
live only on the developer's phone and in GitHub Secrets — never in this repo
(see `.gitignore`).

## Project layout

```
app/src/main/java/com/blacksite/phoneoptimizer/
  MainActivity.kt   # UI (framework views, dark theme, no dependencies)
  Optimizer.kt      # RAM/storage stats, cache ranking, boost, junk cleaning
  Features.kt       # v2: battery, largest apps, screen time, animations,
                    #     large files, daily auto-boost job
```
