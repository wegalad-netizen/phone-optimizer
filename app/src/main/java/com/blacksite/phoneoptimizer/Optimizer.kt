package com.blacksite.phoneoptimizer

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.os.storage.StorageManager
import android.provider.Settings
import java.io.File
import java.util.Locale

data class RamInfo(val totalKb: Long, val availKb: Long) {
    val usedKb: Long get() = (totalKb - availKb).coerceAtLeast(0)
}

data class StorageInfo(val totalBytes: Long, val availBytes: Long)

data class CacheApp(
    val pkg: String,
    val label: String,
    val cacheBytes: Long,
    val appBytes: Long,
    val dataBytes: Long,
)

data class RunningApp(
    val pkg: String,
    val label: String,
    val importance: Int,
    val pssKb: Long,
)

data class RecentApp(
    val pkg: String,
    val label: String,
    val lastUsedMs: Long,
)

data class JunkInfo(
    val ownCacheBytes: Long,
    val codeCacheBytes: Long,
    val externalCacheBytes: Long,
) {
    val totalBytes: Long get() = ownCacheBytes + codeCacheBytes + externalCacheBytes
}

data class BoostResult(
    val killedPackages: Int,
    val junkFreedBytes: Long,
    val ramBeforeAvailKb: Long,
    val ramAfterAvailKb: Long,
)

/**
 * All optimization work that a normal (non-root, non-system) app is allowed to do.
 *
 * Honest limits of Android without root:
 *  - Another app's cache can NOT be cleared programmatically; the user must tap
 *    through to that app's Settings page (Storage > Clear cache).
 *  - Other apps can be asked to stop via killBackgroundProcesses(), but
 *    foreground / persistent / system processes ignore it and apps may restart.
 *  - Per-app cache sizes need the user's "Usage access" grant (PACKAGE_USAGE_STATS).
 */
object Optimizer {

    // ------------------------------------------------------------------ RAM / storage

    fun ramInfo(context: Context): RamInfo {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return RamInfo(info.totalMem / 1024, info.availMem / 1024)
    }

    fun storageInfo(): StorageInfo {
        val stat = StatFs(Environment.getDataDirectory().absolutePath)
        return StorageInfo(stat.totalBytes, stat.availableBytes)
    }

    /**
     * Weighted health score 0-100:
     *  50% free RAM, 30% free storage, 20% junk-cache score (less junk = better).
     */
    fun healthScore(ram: RamInfo, storage: StorageInfo, junkBytes: Long): Int {
        val ramPct = if (ram.totalKb > 0) ram.availKb * 100.0 / ram.totalKb else 0.0
        val storagePct =
            if (storage.totalBytes > 0) storage.availBytes * 100.0 / storage.totalBytes else 0.0
        val mb = 1024L * 1024L
        val junkScore = when {
            junkBytes <= 50 * mb -> 100.0
            junkBytes >= 2 * 1024L * mb -> 0.0
            else -> 100.0 - (junkBytes - 50 * mb) * 100.0 / (2 * 1024L * mb - 50 * mb)
        }
        val score = ramPct * 0.50 + storagePct * 0.30 + junkScore * 0.20
        return score.toInt().coerceIn(0, 100)
    }

    fun scoreLabel(score: Int): String = when {
        score >= 80 -> "Healthy — phone should feel smooth"
        score >= 60 -> "Fair — a quick boost will help"
        score >= 40 -> "Sluggish — boost recommended"
        else -> "Needs attention — boost now"
    }

    // ------------------------------------------------------------------ permissions / intents

    fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName,
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun openUsageAccess(context: Context) {
        val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
        runCatching { context.startActivity(intent) }
            .onFailure {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(Uri.parse("package:${context.packageName}")),
                    )
                }
            }
    }

    fun openAppDetails(context: Context, pkg: String) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:$pkg"))
        runCatching { context.startActivity(intent) }
    }

    fun openBatteryOptimizationSettings(context: Context) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    // ------------------------------------------------------------------ per-app cache sizes

    @Suppress("DEPRECATION")
    fun largestCacheApps(context: Context, limit: Int = 15): List<CacheApp> {
        if (!hasUsageAccess(context)) return emptyList()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return emptyList()
        val ssm = context.getSystemService(Context.STORAGE_STATS_SERVICE) as? StorageStatsManager
            ?: return emptyList()
        val pm = context.packageManager
        val installed = runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList())
        val now = SystemClock.elapsedRealtime()
        val results = mutableListOf<CacheApp>()
        for (appInfo in installed) {
            if (appInfo.packageName == context.packageName) continue
            if (appInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0) continue
            try {
                val stats = ssm.queryStatsForUid(
                    StorageManager.UUID_DEFAULT,
                    appInfo.uid,
                    now,
                )
                if (stats.cacheBytes <= 0) continue
                results.add(
                    CacheApp(
                        pkg = appInfo.packageName,
                        label = pm.getApplicationLabel(appInfo).toString(),
                        cacheBytes = stats.cacheBytes,
                        appBytes = stats.appBytes,
                        dataBytes = stats.dataBytes,
                    ),
                )
            } catch (_: Exception) {
                // Some apps / volumes refuse stats; skip them quietly.
            }
        }
        return results.sortedByDescending { it.cacheBytes }.take(limit)
    }

    // ------------------------------------------------------------------ running / recent apps

    fun runningApps(context: Context): List<RunningApp> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val processes = runCatching { am.runningAppProcesses }.getOrNull() ?: return emptyList()
        val pm = context.packageManager
        val byPkg = mutableMapOf<String, RunningApp>()
        for (proc in processes) {
            val pkg = proc.processName?.substringBefore(':') ?: continue
            if (pkg.isBlank() || pkg == context.packageName) continue
            val pssKb = try {
                val mem = am.getProcessMemoryInfo(intArrayOf(proc.pid))
                if (mem.isNotEmpty()) mem[0].totalPss.toLong() else 0L
            } catch (_: Exception) {
                0L
            }
            val existing = byPkg[pkg]
            if (existing == null) {
                byPkg[pkg] = RunningApp(
                    pkg = pkg,
                    label = labelFor(context, pm, pkg),
                    importance = proc.importance,
                    pssKb = pssKb,
                )
            } else {
                byPkg[pkg] = existing.copy(
                    importance = minOf(existing.importance, proc.importance),
                    pssKb = existing.pssKb + pssKb,
                )
            }
        }
        return byPkg.values.sortedBy { it.importance }
    }

    fun recentApps(context: Context, limit: Int = 10): List<RecentApp> {
        if (!hasUsageAccess(context)) return emptyList()
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyList()
        val now = System.currentTimeMillis()
        val begin = now - 7L * 24 * 60 * 60 * 1000
        val stats = runCatching {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST, begin, now)
        }.getOrNull() ?: return emptyList()
        val pm = context.packageManager
        val seen = mutableMapOf<String, RecentApp>()
        for (stat in stats) {
            val pkg = stat.packageName ?: continue
            if (pkg == context.packageName || stat.lastTimeUsed <= 0) continue
            val existing = seen[pkg]
            if (existing == null || stat.lastTimeUsed > existing.lastUsedMs) {
                seen[pkg] = RecentApp(
                    pkg = pkg,
                    label = labelFor(context, pm, pkg),
                    lastUsedMs = stat.lastTimeUsed,
                )
            }
        }
        return seen.values.sortedByDescending { it.lastUsedMs }.take(limit)
    }

    private fun labelFor(
        context: Context,
        pm: android.content.pm.PackageManager,
        pkg: String,
    ): String = try {
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        pkg
    }

    fun importanceLabel(importance: Int): String {
        val info = ActivityManager.RunningAppProcessInfo::class.java
        return when {
            importance <= info.getField("IMPORTANCE_FOREGROUND").getInt(null) -> "Foreground"
            importance <= info.getField("IMPORTANCE_FOREGROUND_SERVICE").getInt(null) -> "Foreground service"
            importance <= info.getField("IMPORTANCE_VISIBLE").getInt(null) -> "Visible"
            importance <= info.getField("IMPORTANCE_SERVICE").getInt(null) -> "Service"
            importance <= info.getField("IMPORTANCE_BACKGROUND").getInt(null) -> "Background"
            importance <= info.getField("IMPORTANCE_EMPTY").getInt(null) -> "Empty"
            else -> "Cached"
        }
    }

    // ------------------------------------------------------------------ boost / junk

    /** Ask Android to kill background/cached processes. Returns distinct packages targeted. */
    fun killBackground(context: Context): Int {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val processes = runCatching { am.runningAppProcesses }.getOrNull() ?: return 0
        val targets = processes
            .mapNotNull { it.processName?.substringBefore(':') }
            .filter {
                it.isNotBlank() &&
                    it != context.packageName &&
                    it != "android"
            }
            .distinct()
            .filter { pkg ->
                processes.any {
                    it.processName?.substringBefore(':') == pkg &&
                        it.importance >= ActivityManager.RunningAppProcessInfo.IMPORTANCE_BACKGROUND
                }
            }
        for (pkg in targets) {
            runCatching { am.killBackgroundProcesses(pkg) }
        }
        return targets.size
    }

    fun killPackage(context: Context, pkg: String) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        runCatching { am.killBackgroundProcesses(pkg) }
    }

    fun junkSize(context: Context): JunkInfo {
        return JunkInfo(
            ownCacheBytes = dirSize(context.cacheDir),
            codeCacheBytes = dirSize(context.codeCacheDir),
            externalCacheBytes = externalCacheDirs(context).sumOf { dirSize(it) },
        )
    }

    /** Deletes this app's own caches only. Returns bytes freed. */
    fun clearOwnCaches(context: Context): Long {
        val before = junkSize(context).totalBytes
        deleteContents(context.cacheDir)
        deleteContents(context.codeCacheDir)
        externalCacheDirs(context).forEach { deleteContents(it) }
        val after = junkSize(context).totalBytes
        return (before - after).coerceAtLeast(0)
    }

    /** One-tap boost: kill background processes + clear own junk + GC. */
    fun boost(context: Context): BoostResult {
        val before = ramInfo(context).availKb
        val killed = killBackground(context)
        val freed = clearOwnCaches(context)
        Runtime.getRuntime().gc()
        val after = ramInfo(context).availKb
        return BoostResult(
            killedPackages = killed,
            junkFreedBytes = freed,
            ramBeforeAvailKb = before,
            ramAfterAvailKb = after,
        )
    }

    private fun externalCacheDirs(context: Context): List<File> {
        val dirs = mutableListOf<File>()
        runCatching { context.getExternalCacheDirs(null) }
            .getOrNull()
            ?.forEach { if (it != null) dirs.add(it) }
        runCatching { context.externalCacheDir }.getOrNull()?.let { dirs.add(it) }
        return dirs.distinctBy { it.absolutePath }
    }

    private fun dirSize(file: File?): Long {
        if (file == null) return 0L
        return runCatching {
            if (!file.exists()) 0L
            else if (file.isFile) file.length()
            else file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }

    private fun deleteContents(dir: File?) {
        if (dir == null || !dir.exists()) return
        runCatching {
            dir.listFiles()?.forEach { child ->
                runCatching {
                    if (child.isDirectory) child.deleteRecursively() else child.delete()
                }
            }
        }
    }

    // ------------------------------------------------------------------ formatting

    fun formatBytes(bytes: Long): String {
        if (bytes < 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024.0 && unit < units.lastIndex) {
            value /= 1024.0
            unit++
        }
        return if (unit == 0) {
            "$bytes B"
        } else {
            String.format(Locale.US, "%.1f %s", value, units[unit])
        }
    }

    fun formatKb(kb: Long): String = formatBytes(kb * 1024)
}
