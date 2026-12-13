package com.blacksite.phoneoptimizer

import android.app.ActivityManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.provider.Settings
import java.util.Calendar
import kotlin.math.roundToInt

data class BatteryInfo(
    val levelPct: Int,
    val isCharging: Boolean,
    val status: String,
    val health: String,
    val tempC: Float,
    val voltageMv: Int,
    val saverOn: Boolean,
)

data class TotalApp(
    val pkg: String,
    val label: String,
    val totalBytes: Long,
    val cacheBytes: Long,
    val appBytes: Long,
    val dataBytes: Long,
)

data class ScreenApp(
    val pkg: String,
    val label: String,
    val foregroundMs: Long,
)

data class ExemptApp(
    val pkg: String,
    val label: String,
)

data class LargeFile(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val folder: String,
)

data class AnimationScales(
    val window: Float,
    val transition: Float,
    val animator: Float,
) {
    val summary: String
        get() = "Window ${trim(window)}x · Transition ${trim(transition)}x · Animator ${trim(animator)}x"

    private fun trim(v: Float): String =
        if (v == v.roundToInt().toFloat()) v.roundToInt().toString() else v.toString()
}

/**
 * v2 features that only use public framework APIs (no root).
 *
 * Honest limits:
 *  - Animation scales can only be written if the user granted
 *    WRITE_SECURE_SETTINGS via ADB; otherwise the UI opens Developer options.
 *  - Large-file deletion always goes through Android's system confirmation
 *    dialog (MediaStore.createDeleteRequest); the app cannot delete silently.
 *  - Periodic jobs are scheduled flexibly by Android ("about once a day"),
 *    not at an exact minute.
 */
object PhoneFeatures {

    // ------------------------------------------------------------------ battery

    fun batteryInfo(context: Context): BatteryInfo {
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val levelPct = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
        val statusCode = intent?.getIntExtra(
            BatteryManager.EXTRA_STATUS,
            BatteryManager.BATTERY_STATUS_UNKNOWN,
        ) ?: BatteryManager.BATTERY_STATUS_UNKNOWN
        val healthCode = intent?.getIntExtra(
            BatteryManager.EXTRA_HEALTH,
            BatteryManager.BATTERY_HEALTH_UNKNOWN,
        ) ?: BatteryManager.BATTERY_HEALTH_UNKNOWN
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val voltage = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return BatteryInfo(
            levelPct = levelPct,
            isCharging = statusCode == BatteryManager.BATTERY_STATUS_CHARGING ||
                statusCode == BatteryManager.BATTERY_STATUS_FULL,
            status = when (statusCode) {
                BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
                BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
                BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
                BatteryManager.BATTERY_STATUS_FULL -> "Full"
                else -> "Unknown"
            },
            health = when (healthCode) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheating"
                BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Failure"
                BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
                else -> "Unknown"
            },
            tempC = tempTenths / 10f,
            voltageMv = voltage,
            saverOn = runCatching { pm?.isPowerSaveMode == true }.getOrDefault(false),
        )
    }

    /**
     * User apps exempt from battery optimization ("Unrestricted" battery apps).
     * These can drain battery in the background, so they are the best
     * candidates to put back on Optimized.
     */
    @Suppress("DEPRECATION")
    fun batteryExemptApps(context: Context, limit: Int = 15): List<ExemptApp> {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return emptyList()
        val packageManager = context.packageManager
        val installed = runCatching { packageManager.getInstalledApplications(0) }
            .getOrDefault(emptyList())
        val result = mutableListOf<ExemptApp>()
        for (appInfo in installed) {
            if (appInfo.packageName == context.packageName) continue
            if (appInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0) continue
            val exempt = runCatching {
                pm.isIgnoringBatteryOptimizations(appInfo.packageName)
            }.getOrDefault(false)
            if (exempt) {
                result.add(
                    ExemptApp(
                        pkg = appInfo.packageName,
                        label = packageManager.getApplicationLabel(appInfo).toString(),
                    ),
                )
                if (result.size >= limit) break
            }
        }
        return result
    }

    fun openBatterySettings(context: Context) {
        val intents = listOf(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (intent in intents) {
            val started = runCatching { context.startActivity(intent) }.isSuccess
            if (started) return
        }
    }

    // ------------------------------------------------------------------ largest apps (total footprint)

    @Suppress("DEPRECATION")
    fun largestApps(context: Context, limit: Int = 15): List<TotalApp> {
        if (!Optimizer.hasUsageAccess(context)) return emptyList()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return emptyList()
        val ssm = context.getSystemService(Context.STORAGE_STATS_SERVICE) as? StorageStatsManager
            ?: return emptyList()
        val pm = context.packageManager
        val installed = runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList())
        val results = mutableListOf<TotalApp>()
        for (appInfo in installed) {
            if (appInfo.packageName == context.packageName) continue
            if (appInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0) continue
            try {
                val stats = ssm.queryStatsForUid(StorageManager.UUID_DEFAULT, appInfo.uid)
                val total = stats.appBytes + stats.dataBytes + stats.cacheBytes
                if (total <= 0) continue
                results.add(
                    TotalApp(
                        pkg = appInfo.packageName,
                        label = pm.getApplicationLabel(appInfo).toString(),
                        totalBytes = total,
                        cacheBytes = stats.cacheBytes,
                        appBytes = stats.appBytes,
                        dataBytes = stats.dataBytes,
                    ),
                )
            } catch (_: Exception) {
                // Skip apps/volumes that refuse stats.
            }
        }
        return results.sortedByDescending { it.totalBytes }.take(limit)
    }

    // ------------------------------------------------------------------ screen time today

    fun screenTimeToday(context: Context, limit: Int = 10): List<ScreenApp> {
        if (!Optimizer.hasUsageAccess(context)) return emptyList()
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyList()
        val startOfDay = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val now = System.currentTimeMillis()
        val stats = runCatching {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, startOfDay, now)
        }.getOrNull() ?: return emptyList()
        val pm = context.packageManager
        val byPkg = mutableMapOf<String, Long>()
        for (stat in stats) {
            val pkg = stat.packageName ?: continue
            val fg = stat.totalTimeInForeground
            if (pkg.isBlank() || fg <= 0) continue
            byPkg[pkg] = (byPkg[pkg] ?: 0L) + fg
        }
        return byPkg.entries
            .filter { it.key != context.packageName }
            .sortedByDescending { it.value }
            .take(limit)
            .map { (pkg, fg) ->
                ScreenApp(
                    pkg = pkg,
                    label = try {
                        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                    } catch (_: Exception) {
                        pkg
                    },
                    foregroundMs = fg,
                )
            }
    }

    fun formatDuration(ms: Long): String {
        val totalMinutes = ms / 60000
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return when {
            hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
            hours > 0 -> "${hours}h"
            minutes > 0 -> "${minutes}m"
            else -> "<1m"
        }
    }

    // ------------------------------------------------------------------ animation scales

    fun animationScales(context: Context): AnimationScales {
        fun get(name: String): Float = runCatching {
            Settings.Global.getFloat(context.contentResolver, name, 1f)
        }.getOrDefault(1f)
        return AnimationScales(
            window = get(Settings.Global.WINDOW_ANIMATION_SCALE),
            transition = get(Settings.Global.TRANSITION_ANIMATION_SCALE),
            animator = get(Settings.Global.ANIMATOR_DURATION_SCALE),
        )
    }

    fun hasWriteSecureSettings(context: Context): Boolean {
        return context.checkSelfPermission(
            "android.permission.WRITE_SECURE_SETTINGS",
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    /**
     * Returns true only if Android actually let us write the setting
     * (i.e. WRITE_SECURE_SETTINGS was granted, normally via ADB).
     */
    fun setAnimationScales(context: Context, scale: Float): Boolean {
        return runCatching {
            val cr = context.contentResolver
            Settings.Global.putFloat(cr, Settings.Global.WINDOW_ANIMATION_SCALE, scale)
            Settings.Global.putFloat(cr, Settings.Global.TRANSITION_ANIMATION_SCALE, scale)
            Settings.Global.putFloat(cr, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
            true
        }.getOrDefault(false)
    }

    fun openDeveloperSettings(context: Context) {
        val intents = listOf(
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (intent in intents) {
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }
    }

    // ------------------------------------------------------------------ large files (MediaStore)

    /**
     * Largest files visible through MediaStore, biggest first.
     * Needs media access (READ_MEDIA_* on Android 13+, granted at runtime);
     * returns whatever is visible without it and never throws.
     */
    fun largeFiles(
        context: Context,
        limit: Int = 20,
        minBytes: Long = 50L * 1024 * 1024,
    ): List<LargeFile> {
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.RELATIVE_PATH,
        )
        val selection = "${MediaStore.MediaColumns.SIZE} > ?"
        val selectionArgs = arrayOf(minBytes.toString())
        val sortOrder = "${MediaStore.MediaColumns.SIZE} DESC"
        val results = mutableListOf<LargeFile>()
        runCatching {
            context.contentResolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                sortOrder,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val pathCol = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                while (cursor.moveToNext() && results.size < limit) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "file"
                    val size = cursor.getLong(sizeCol)
                    val folder = if (pathCol >= 0) {
                        cursor.getString(pathCol)?.trimEnd('/') ?: ""
                    } else {
                        ""
                    }
                    results.add(
                        LargeFile(
                            uri = ContentUris.withAppendedId(collection, id),
                            name = name,
                            sizeBytes = size,
                            folder = folder,
                        ),
                    )
                }
            }
        }
        return results
    }

    // ------------------------------------------------------------------ daily auto-boost job

    private const val AUTO_BOOST_JOB_ID = 4201

    fun scheduleAutoBoost(context: Context): Boolean {
        return runCatching {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE)
                as? JobScheduler ?: return false
            val info = JobInfo.Builder(
                AUTO_BOOST_JOB_ID,
                ComponentName(context, AutoBoostJobService::class.java),
            )
                .setPeriodic(24L * 60 * 60 * 1000)
                .setRequiresBatteryNotLow(true)
                .setPersisted(true)
                .build()
            scheduler.schedule(info) == JobScheduler.RESULT_SUCCESS
        }.getOrDefault(false)
    }

    fun cancelAutoBoost(context: Context) {
        runCatching {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE)
                as? JobScheduler
            scheduler?.cancel(AUTO_BOOST_JOB_ID)
        }
    }

    fun isAutoBoostScheduled(context: Context): Boolean {
        return runCatching {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE)
                as? JobScheduler ?: return false
            scheduler.allPendingJobs.any { it.id == AUTO_BOOST_JOB_ID }
        }.getOrDefault(false)
    }

    fun formatJobStatus(scheduled: Boolean): String {
        return if (scheduled) {
            "Auto-boost: ON — Android runs a boost about once a day " +
                "(periodic jobs are flexible, not at an exact time)."
        } else {
            "Auto-boost: OFF — tap below to schedule a daily boost."
        }
    }
}

/** Runs the same boost as the button, in the background, about once a day. */
class AutoBoostJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        Thread {
            runCatching { Optimizer.boost(applicationContext) }
            params?.let { jobFinished(it, false) }
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}
