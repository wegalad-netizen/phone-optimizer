package com.blacksite.phoneoptimizer

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.provider.MediaStore
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private val bg = Color.rgb(9, 14, 22)
    private val cardBg = Color.rgb(16, 24, 38)
    private val cardStroke = Color.rgb(31, 45, 68)
    private val textMain = Color.rgb(240, 244, 248)
    private val textMuted = Color.rgb(148, 163, 184)
    private val accent = Color.rgb(52, 211, 153)
    private val amber = Color.rgb(251, 191, 36)
    private val red = Color.rgb(248, 113, 113)

    private val handler = Handler(Looper.getMainLooper())
    private var periodic: Runnable? = null

    private lateinit var scoreText: TextView
    private lateinit var scoreLabel: TextView
    private lateinit var ramBar: ProgressBar
    private lateinit var ramText: TextView
    private lateinit var storageBar: ProgressBar
    private lateinit var storageText: TextView
    private lateinit var junkText: TextView
    private lateinit var usageStatusText: TextView
    private lateinit var boostButton: Button
    private lateinit var boostResultText: TextView
    private lateinit var cacheList: LinearLayout
    private lateinit var runningList: LinearLayout
    private lateinit var recentList: LinearLayout
    private lateinit var batteryText: TextView
    private lateinit var exemptList: LinearLayout
    private lateinit var autoBoostText: TextView
    private lateinit var animationText: TextView
    private lateinit var largestAppsList: LinearLayout
    private lateinit var screenTimeList: LinearLayout
    private lateinit var largeFilesList: LinearLayout
    private lateinit var mediaPermButton: Button

    private var lastJunkBytes: Long = 0
    private var largeFilesCache: List<LargeFile> = emptyList()

    private val requestMediaPermissions = 1001
    private val requestDeleteFile = 1002

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg

        scoreText = textView("", 44f, bold = true, color = accent)
        scoreLabel = textView("", 14f, color = textMain)
        ramBar = bar(accent)
        ramText = textView("", 13f, color = textMuted)
        storageBar = bar(Color.rgb(96, 165, 250))
        storageText = textView("", 13f, color = textMuted)
        junkText = textView("Scanning junk…", 15f, color = textMain)
        usageStatusText = textView("", 14f, color = textMain)
        boostResultText = textView("", 13f, color = textMuted)
        boostResultText.visibility = View.GONE
        cacheList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        runningList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        recentList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        batteryText = textView("", 14f, color = textMain)
        exemptList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        autoBoostText = textView("", 14f, color = textMain)
        animationText = textView("", 14f, color = textMain)
        largestAppsList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        screenTimeList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        largeFilesList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mediaPermButton = primaryButton("Find large files") { requestMediaAccess() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(32))
            setBackgroundColor(bg)
        }

        root.addView(textView("Phone Optimizer", 28f, bold = true, color = textMain))
        root.addView(
            textView(
                "${Build.MODEL} · Android ${Build.VERSION.RELEASE}",
                13f,
                color = textMuted,
            ),
        )
        root.addView(spacer(16))

        // ---- Health card
        val health = card()
        health.addView(textView("HEALTH SCORE", 12f, bold = true, color = textMuted))
        health.addView(scoreText)
        health.addView(scoreLabel)
        health.addView(spacer(12))
        health.addView(textView("RAM", 13f, bold = true, color = textMain))
        health.addView(ramBar)
        health.addView(ramText)
        health.addView(spacer(10))
        health.addView(textView("STORAGE", 13f, bold = true, color = textMain))
        health.addView(storageBar)
        health.addView(storageText)
        root.addView(health)
        root.addView(spacer(14))

        // ---- Boost
        boostButton = primaryButton("⚡  ONE-TAP BOOST") { boost() }
        root.addView(boostButton)
        root.addView(boostResultText)
        root.addView(spacer(14))

        // ---- Daily auto-boost
        val autoCard = card()
        autoCard.addView(textView("DAILY AUTO-BOOST", 12f, bold = true, color = textMuted))
        autoCard.addView(autoBoostText)
        autoCard.addView(spacer(8))
        val autoButtons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        autoButtons.addView(
            secondaryButton("Schedule daily", weight = 1f) {
                val ok = PhoneFeatures.scheduleAutoBoost(this)
                Toast.makeText(
                    this,
                    if (ok) "Daily auto-boost scheduled" else "Could not schedule auto-boost",
                    Toast.LENGTH_SHORT,
                ).show()
                refreshAll()
            },
        )
        autoButtons.addView(spaceW(10))
        autoButtons.addView(
            secondaryButton("Turn off", weight = 1f) {
                PhoneFeatures.cancelAutoBoost(this)
                Toast.makeText(this, "Daily auto-boost off", Toast.LENGTH_SHORT).show()
                refreshAll()
            },
        )
        autoCard.addView(autoButtons)
        root.addView(autoCard)
        root.addView(spacer(14))

        // ---- Battery
        val batteryCard = card()
        batteryCard.addView(textView("BATTERY", 12f, bold = true, color = textMuted))
        batteryCard.addView(batteryText)
        batteryCard.addView(spacer(10))
        batteryCard.addView(
            textView(
                "Apps exempt from battery optimization can run freely in the background. " +
                    "Tap one, then set its battery use to Optimized.",
                12f,
                color = textMuted,
            ),
        )
        batteryCard.addView(spacer(6))
        batteryCard.addView(exemptList)
        batteryCard.addView(spacer(8))
        batteryCard.addView(
            secondaryButton("Open battery settings", weight = 0f) {
                PhoneFeatures.openBatterySettings(this)
            },
        )
        root.addView(batteryCard)
        root.addView(spacer(14))

        // ---- Animation speed
        val speedCard = card()
        speedCard.addView(textView("ANIMATION SPEED", 12f, bold = true, color = textMuted))
        speedCard.addView(animationText)
        speedCard.addView(
            textView(
                "Shorter animations make the whole phone feel snappier. 0.5x is a good middle ground.",
                12f,
                color = textMuted,
            ),
        )
        speedCard.addView(spacer(8))
        val speedButtons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        speedButtons.addView(
            secondaryButton("0.5x", weight = 1f) { setAnimationSpeed(0.5f, "0.5x") },
        )
        speedButtons.addView(spaceW(8))
        speedButtons.addView(
            secondaryButton("Off", weight = 1f) { setAnimationSpeed(0f, "Off") },
        )
        speedButtons.addView(spaceW(8))
        speedButtons.addView(
            secondaryButton("1x", weight = 1f) { setAnimationSpeed(1f, "1x") },
        )
        speedCard.addView(speedButtons)
        speedCard.addView(spacer(8))
        speedCard.addView(
            textView(
                "If the buttons above do nothing, Android blocked the change. " +
                    "Either set the scales yourself in Developer options, or grant once from a computer:\n" +
                    "adb shell pm grant com.blacksite.phoneoptimizer android.permission.WRITE_SECURE_SETTINGS",
                12f,
                color = textMuted,
            ),
        )
        speedCard.addView(
            secondaryButton("Open Developer options", weight = 0f) {
                PhoneFeatures.openDeveloperSettings(this)
            },
        )
        root.addView(speedCard)
        root.addView(spacer(14))

        // ---- Junk
        val junkCard = card()
        junkCard.addView(textView("JUNK FILES", 12f, bold = true, color = textMuted))
        junkCard.addView(junkText)
        junkCard.addView(
            textView(
                "Temporary cache files created by apps. Safe to delete — apps recreate what they need.",
                12f,
                color = textMuted,
            ),
        )
        junkCard.addView(spacer(8))
        val junkButtons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val clearJunk = secondaryButton("Clear junk", weight = 1f) { clearJunk() }
        val rescan = secondaryButton("Rescan", weight = 1f) { refreshAll() }
        junkButtons.addView(clearJunk)
        junkButtons.addView(spaceW(10))
        junkButtons.addView(rescan)
        junkCard.addView(junkButtons)
        root.addView(junkCard)
        root.addView(spacer(14))

        // ---- Usage access permission
        val permCard = card()
        permCard.addView(textView("APP CACHE RANKING", 12f, bold = true, color = textMuted))
        permCard.addView(usageStatusText)
        permCard.addView(spacer(8))
        permCard.addView(
            primaryButton("Grant Usage Access") {
                Optimizer.openUsageAccess(this)
            },
        )
        root.addView(permCard)
        root.addView(spacer(14))

        // ---- Largest cache apps
        val cacheCard = card()
        cacheCard.addView(textView("LARGEST APP CACHES", 12f, bold = true, color = textMuted))
        cacheCard.addView(
            textView(
                "Tap an app to open its Settings, then tap \"Clear cache\" there. " +
                    "Android does not let a normal app clear another app's cache directly.",
                12f,
                color = textMuted,
            ),
        )
        cacheCard.addView(spacer(6))
        cacheCard.addView(cacheList)
        root.addView(cacheCard)
        root.addView(spacer(14))

        // ---- Largest apps (total footprint)
        val largestCard = card()
        largestCard.addView(
            textView("LARGEST APPS (TOTAL SIZE)", 12f, bold = true, color = textMuted),
        )
        largestCard.addView(
            textView(
                "App + data + cache combined. Uninstalling a big, rarely used app frees the most space. Tap to open its Settings.",
                12f,
                color = textMuted,
            ),
        )
        largestCard.addView(spacer(6))
        largestCard.addView(largestAppsList)
        root.addView(largestCard)
        root.addView(spacer(14))

        // ---- Large files cleaner
        val largeFilesCard = card()
        largeFilesCard.addView(
            textView("LARGE FILES (50 MB+)", 12f, bold = true, color = textMuted),
        )
        largeFilesCard.addView(
            textView(
                "Biggest videos, downloads and other files Android lets this app see. " +
                    "Delete always asks you to confirm in Android's own dialog.",
                12f,
                color = textMuted,
            ),
        )
        largeFilesCard.addView(spacer(8))
        largeFilesCard.addView(mediaPermButton)
        largeFilesCard.addView(spacer(6))
        largeFilesCard.addView(largeFilesList)
        root.addView(largeFilesCard)
        root.addView(spacer(14))

        // ---- Running processes
        val runningCard = card()
        runningCard.addView(textView("RUNNING RIGHT NOW", 12f, bold = true, color = textMuted))
        runningCard.addView(runningList)
        root.addView(runningCard)
        root.addView(spacer(14))

        // ---- Recently used
        val recentCard = card()
        recentCard.addView(textView("RECENTLY USED", 12f, bold = true, color = textMuted))
        recentCard.addView(
            textView(
                "Apps you opened recently. Rarely used, heavy apps are the best candidates to clear or uninstall.",
                12f,
                color = textMuted,
            ),
        )
        recentCard.addView(spacer(6))
        recentCard.addView(recentList)
        root.addView(recentCard)
        root.addView(spacer(14))

        // ---- Screen time today
        val screenCard = card()
        screenCard.addView(
            textView("SCREEN TIME TODAY", 12f, bold = true, color = textMuted),
        )
        screenCard.addView(
            textView(
                "Where your foreground time went today — heavy screen-time apps also tend to hold the most RAM and cache.",
                12f,
                color = textMuted,
            ),
        )
        screenCard.addView(spacer(6))
        screenCard.addView(screenTimeList)
        root.addView(screenCard)
        root.addView(spacer(14))

        // ---- Tips
        val tips = card()
        tips.addView(textView("TIPS FOR A SMOOTHER PHONE", 12f, bold = true, color = textMuted))
        tips.addView(
            textView(
                "1. Run One-Tap Boost after gaming or using many apps.\n" +
                    "2. Clear the cache of the top apps above every week or two.\n" +
                    "3. Keep at least 15-20% of storage free — a nearly full phone slows down.\n" +
                    "4. Reduce animations: Settings > Developer options > Window/Transition " +
                    "animation scale to 0.5x (enable Developer options in About phone).\n" +
                    "5. Uninstall apps you have not opened in months.\n" +
                    "6. Turn on Daily auto-boost so cleanup happens without you remembering.\n\n" +
                    "Note: free RAM numbers jump around because Android reuses " +
                    "cached memory instead of wasting it. Judge smoothness by feel, not one number.",
                13f,
                color = textMain,
            ),
        )
        root.addView(tips)
        root.addView(spacer(16))
        root.addView(secondaryButton("↻  Refresh all", weight = 0f) { refreshAll() })

        val scroll = ScrollView(this).apply {
            setBackgroundColor(bg)
            addView(root)
        }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
        stopPeriodic()
        val task = object : Runnable {
            override fun run() {
                if (!isFinishing && !isDestroyed) {
                    updateHealth()
                    handler.postDelayed(this, 4000)
                }
            }
        }
        periodic = task
        handler.postDelayed(task, 4000)
    }

    override fun onPause() {
        stopPeriodic()
        super.onPause()
    }

    private fun stopPeriodic() {
        periodic?.let { handler.removeCallbacks(it) }
        periodic = null
    }

    // ------------------------------------------------------------------ actions

    private fun boost() {
        boostButton.isEnabled = false
        boostButton.text = "Boosting…"
        boostResultText.visibility = View.GONE
        Thread {
            val result = Optimizer.boost(this)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                boostButton.isEnabled = true
                boostButton.text = "⚡  ONE-TAP BOOST"
                val deltaKb = result.ramAfterAvailKb - result.ramBeforeAvailKb
                val deltaText = when {
                    deltaKb > 0 -> "+${Optimizer.formatKb(deltaKb)} free RAM"
                    deltaKb < 0 -> "${Optimizer.formatKb(deltaKb)} free RAM (Android reused it right away)"
                    else -> "free RAM unchanged"
                }
                boostResultText.text =
                    "Boost complete\n" +
                        "• Asked Android to stop ${result.killedPackages} background app(s)\n" +
                        "• Cleared ${Optimizer.formatBytes(result.junkFreedBytes)} of junk\n" +
                        "• Free RAM: ${Optimizer.formatKb(result.ramBeforeAvailKb)} → " +
                        "${Optimizer.formatKb(result.ramAfterAvailKb)} ($deltaText)"
                boostResultText.visibility = View.VISIBLE
                refreshAll()
            }
        }.start()
    }

    private fun clearJunk() {
        Thread {
            val freed = Optimizer.clearOwnCaches(this)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                Toast.makeText(
                    this,
                    "Cleared ${Optimizer.formatBytes(freed)} of junk",
                    Toast.LENGTH_SHORT,
                ).show()
                refreshAll()
            }
        }.start()
    }

    // ------------------------------------------------------------------ v2 actions

    private fun setAnimationSpeed(scale: Float, label: String) {
        if (PhoneFeatures.setAnimationScales(this, scale)) {
            Toast.makeText(this, "Animation speed set to $label", Toast.LENGTH_SHORT).show()
            refreshAll()
        } else {
            Toast.makeText(
                this,
                "Android blocked the direct change. Set it in Developer options, " +
                    "or grant WRITE_SECURE_SETTINGS via ADB (see card).",
                Toast.LENGTH_LONG,
            ).show()
            PhoneFeatures.openDeveloperSettings(this)
        }
    }

    private fun hasMediaPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) ==
            PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) ==
            PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun requestMediaAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(
                arrayOf(
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.READ_MEDIA_AUDIO,
                ),
                requestMediaPermissions,
            )
        } else {
            refreshAll()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == requestMediaPermissions) refreshAll()
    }

    private fun deleteLargeFile(file: LargeFile) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            Toast.makeText(
                this,
                "Deleting files from here needs Android 11 or newer.",
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        runCatching {
            // SDK 35: createDeleteRequest returns a PendingIntent whose send()
            // launches Android's own delete-confirmation dialog.
            val pending = MediaStore.createDeleteRequest(contentResolver, listOf(file.uri))
            pending.send()
        }.onFailure {
            Toast.makeText(
                this,
                "Could not open Android's delete dialog for ${file.name}",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == requestDeleteFile) refreshAll()
    }

    // ------------------------------------------------------------------ refresh

    private fun refreshAll() {
        if (isFinishing || isDestroyed) return
        updateHealth()
        Thread {
            val junk = Optimizer.junkSize(this)
            val hasUsage = Optimizer.hasUsageAccess(this)
            val cacheApps = Optimizer.largestCacheApps(this)
            val running = Optimizer.runningApps(this)
            val recent = Optimizer.recentApps(this)
            val battery = PhoneFeatures.batteryInfo(this)
            val exempt = PhoneFeatures.batteryExemptApps(this)
            val largest = PhoneFeatures.largestApps(this)
            val screenToday = PhoneFeatures.screenTimeToday(this)
            val animation = PhoneFeatures.animationScales(this)
            val hasMedia = hasMediaPermission()
            val largeFiles = if (hasMedia) PhoneFeatures.largeFiles(this) else emptyList()
            val autoScheduled = PhoneFeatures.isAutoBoostScheduled(this)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                lastJunkBytes = junk.totalBytes
                junkText.text = "${Optimizer.formatBytes(junk.totalBytes)} of junk found"
                usageStatusText.text = if (hasUsage) {
                    "Usage Access: granted ✓ — cache ranking is on."
                } else {
                    "Usage Access: not granted. Tap below, allow \"Phone Optimizer\", then come back."
                }
                updateHealth()
                showCacheApps(cacheApps, hasUsage)
                showRunning(running)
                showRecent(recent, hasUsage)
                batteryText.text =
                    "${if (battery.levelPct >= 0) battery.levelPct.toString() + "%" else "Battery ?"} · " +
                        "${battery.status}\n" +
                        "Battery saver: ${if (battery.saverOn) "ON (apps slowed to save battery)" else "off"}\n" +
                        "Health: ${battery.health} · ${battery.tempC}°C · ${battery.voltageMv} mV"
                showExemptApps(exempt)
                autoBoostText.text = PhoneFeatures.formatJobStatus(autoScheduled)
                animationText.text = animation.summary + if (PhoneFeatures.hasWriteSecureSettings(this)) {
                    "\nDirect control: granted ✓"
                } else {
                    "\nDirect control needs the one-time ADB grant below."
                }
                showLargestApps(largest, hasUsage)
                showScreenTime(screenToday, hasUsage)
                showLargeFiles(largeFiles, hasMedia)
                mediaPermButton.visibility =
                    if (hasMedia) View.GONE else View.VISIBLE
            }
        }.start()
    }

    private fun updateHealth() {
        if (isFinishing || isDestroyed) return
        val ram = Optimizer.ramInfo(this)
        val storage = Optimizer.storageInfo()
        val score = Optimizer.healthScore(ram, storage, lastJunkBytes)
        scoreText.text = score.toString()
        scoreText.setTextColor(
            when {
                score >= 60 -> accent
                score >= 40 -> amber
                else -> red
            },
        )
        scoreLabel.text = Optimizer.scoreLabel(score)
        val ramFreePct = if (ram.totalKb > 0) (ram.availKb * 100 / ram.totalKb).toInt() else 0
        ramBar.progress = ramFreePct.coerceIn(0, 100)
        ramText.text =
            "${Optimizer.formatKb(ram.availKb)} free of ${Optimizer.formatKb(ram.totalKb)} " +
                "($ramFreePct% free)"
        val storageFreePct =
            if (storage.totalBytes > 0) {
                (storage.availBytes * 100 / storage.totalBytes).toInt()
            } else {
                0
            }
        storageBar.progress = storageFreePct.coerceIn(0, 100)
        storageText.text =
            "${Optimizer.formatBytes(storage.availBytes)} free of " +
                "${Optimizer.formatBytes(storage.totalBytes)} ($storageFreePct% free)"
    }

    // ------------------------------------------------------------------ lists

    private fun showCacheApps(apps: List<CacheApp>, hasUsage: Boolean) {
        cacheList.removeAllViews()
        if (!hasUsage) {
            cacheList.addView(
                textView(
                    "Grant Usage Access above to see which apps are storing the most cache.",
                    13f,
                    color = textMuted,
                ),
            )
            return
        }
        if (apps.isEmpty()) {
            cacheList.addView(
                textView("No notable app caches found. Nice and clean ✓", 13f, color = textMuted),
            )
            return
        }
        apps.forEachIndexed { index, app ->
            cacheList.addView(cacheRow(app))
            if (index < apps.lastIndex) cacheList.addView(dividerView())
        }
    }

    private fun cacheRow(app: CacheApp): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(10), dp(4), dp(10))
            isClickable = true
            setOnClickListener { Optimizer.openAppDetails(this@MainActivity, app.pkg) }
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(textView(app.label, 15f, bold = true, color = textMain))
        texts.addView(textView(app.pkg, 11f, color = textMuted))
        texts.addView(
            textView(
                "App ${Optimizer.formatBytes(app.appBytes)} · Data ${Optimizer.formatBytes(app.dataBytes)}",
                11f,
                color = textMuted,
            ),
        )
        row.addView(
            texts,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        row.addView(
            textView(
                Optimizer.formatBytes(app.cacheBytes),
                15f,
                bold = true,
                color = amber,
            ),
        )
        row.addView(spaceW(8))
        val kill = smallButton("Kill") {
            Optimizer.killPackage(this, app.pkg)
            Toast.makeText(
                this,
                "Asked Android to stop ${app.label}",
                Toast.LENGTH_SHORT,
            ).show()
            refreshAll()
        }
        row.addView(kill)
        return row
    }

    private fun showRunning(apps: List<RunningApp>) {
        runningList.removeAllViews()
        if (apps.isEmpty()) {
            runningList.addView(
                textView(
                    "Android is not reporting other apps' processes to this app " +
                        "(normal on modern Android without root). " +
                        "Use Recently Used + the cache ranking below instead.",
                    13f,
                    color = textMuted,
                ),
            )
            return
        }
        apps.take(12).forEachIndexed { index, app ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(10), dp(4), dp(10))
            }
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(textView(app.label, 15f, bold = true, color = textMain))
            texts.addView(
                textView(
                    "${Optimizer.importanceLabel(app.importance)} · ${app.pkg}",
                    11f,
                    color = textMuted,
                ),
            )
            row.addView(
                texts,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            if (app.pssKb > 0) {
                row.addView(
                    textView(Optimizer.formatKb(app.pssKb), 14f, bold = true, color = textMain),
                )
            }
            runningList.addView(row)
            if (index < minOf(apps.size, 12) - 1) runningList.addView(dividerView())
        }
    }

    private fun showRecent(apps: List<RecentApp>, hasUsage: Boolean) {
        recentList.removeAllViews()
        if (!hasUsage) {
            recentList.addView(
                textView(
                    "Grant Usage Access above to see recently used apps.",
                    13f,
                    color = textMuted,
                ),
            )
            return
        }
        if (apps.isEmpty()) {
            recentList.addView(
                textView("No recent usage reported yet.", 13f, color = textMuted),
            )
            return
        }
        val fmt = SimpleDateFormat("MMM d, HH:mm", Locale.US)
        apps.forEachIndexed { index, app ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(10), dp(4), dp(10))
                isClickable = true
                setOnClickListener { Optimizer.openAppDetails(this@MainActivity, app.pkg) }
            }
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(textView(app.label, 15f, bold = true, color = textMain))
            texts.addView(textView(app.pkg, 11f, color = textMuted))
            row.addView(
                texts,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            row.addView(
                textView(fmt.format(Date(app.lastUsedMs)), 12f, color = textMuted),
            )
            recentList.addView(row)
            if (index < apps.lastIndex) recentList.addView(dividerView())
        }
    }

    private fun showExemptApps(apps: List<ExemptApp>) {
        exemptList.removeAllViews()
        if (apps.isEmpty()) {
            exemptList.addView(
                textView(
                    "No user apps are exempt — battery optimization is on for everything ✓",
                    13f,
                    color = textMuted,
                ),
            )
            return
        }
        apps.forEachIndexed { index, app ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(10), dp(4), dp(10))
                isClickable = true
                setOnClickListener { Optimizer.openAppDetails(this@MainActivity, app.pkg) }
            }
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(textView(app.label, 15f, bold = true, color = textMain))
            texts.addView(textView(app.pkg, 11f, color = textMuted))
            row.addView(
                texts,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            row.addView(textView("Unrestricted", 12f, bold = true, color = amber))
            exemptList.addView(row)
            if (index < apps.lastIndex) exemptList.addView(dividerView())
        }
    }

    private fun showLargestApps(apps: List<TotalApp>, hasUsage: Boolean) {
        largestAppsList.removeAllViews()
        if (!hasUsage) {
            largestAppsList.addView(
                textView(
                    "Grant Usage Access above to see each app's total size.",
                    13f,
                    color = textMuted,
                ),
            )
            return
        }
        if (apps.isEmpty()) {
            largestAppsList.addView(
                textView("No app size stats reported.", 13f, color = textMuted),
            )
            return
        }
        apps.forEachIndexed { index, app ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(10), dp(4), dp(10))
                isClickable = true
                setOnClickListener { Optimizer.openAppDetails(this@MainActivity, app.pkg) }
            }
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(textView(app.label, 15f, bold = true, color = textMain))
            texts.addView(textView(app.pkg, 11f, color = textMuted))
            texts.addView(
                textView(
                    "App ${Optimizer.formatBytes(app.appBytes)} · Data ${Optimizer.formatBytes(app.dataBytes)} · " +
                        "Cache ${Optimizer.formatBytes(app.cacheBytes)}",
                    11f,
                    color = textMuted,
                ),
            )
            row.addView(
                texts,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            row.addView(
                textView(Optimizer.formatBytes(app.totalBytes), 15f, bold = true, color = accent),
            )
            largestAppsList.addView(row)
            if (index < apps.lastIndex) largestAppsList.addView(dividerView())
        }
    }

    private fun showScreenTime(apps: List<ScreenApp>, hasUsage: Boolean) {
        screenTimeList.removeAllViews()
        if (!hasUsage) {
            screenTimeList.addView(
                textView(
                    "Grant Usage Access above to see today's screen time per app.",
                    13f,
                    color = textMuted,
                ),
            )
            return
        }
        if (apps.isEmpty()) {
            screenTimeList.addView(
                textView("No screen time recorded today yet.", 13f, color = textMuted),
            )
            return
        }
        apps.forEachIndexed { index, app ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(10), dp(4), dp(10))
                isClickable = true
                setOnClickListener { Optimizer.openAppDetails(this@MainActivity, app.pkg) }
            }
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(textView(app.label, 15f, bold = true, color = textMain))
            texts.addView(textView(app.pkg, 11f, color = textMuted))
            row.addView(
                texts,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            row.addView(
                textView(
                    PhoneFeatures.formatDuration(app.foregroundMs),
                    15f,
                    bold = true,
                    color = textMain,
                ),
            )
            screenTimeList.addView(row)
            if (index < apps.lastIndex) screenTimeList.addView(dividerView())
        }
    }

    private fun showLargeFiles(files: List<LargeFile>, hasMedia: Boolean) {
        largeFilesCache = files
        largeFilesList.removeAllViews()
        if (!hasMedia) {
            largeFilesList.addView(
                textView(
                    "Tap \"Find large files\" above and allow media access, then the biggest files will appear here.",
                    13f,
                    color = textMuted,
                ),
            )
            return
        }
        if (files.isEmpty()) {
            largeFilesList.addView(
                textView("No files over 50 MB found ✓", 13f, color = textMuted),
            )
            return
        }
        files.forEachIndexed { index, file ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(10), dp(4), dp(10))
            }
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(textView(file.name, 14f, bold = true, color = textMain))
            if (file.folder.isNotBlank()) {
                texts.addView(textView(file.folder, 11f, color = textMuted))
            }
            row.addView(
                texts,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            row.addView(
                textView(Optimizer.formatBytes(file.sizeBytes), 14f, bold = true, color = amber),
            )
            row.addView(spaceW(8))
            row.addView(
                smallButton("Delete") { deleteLargeFile(file) },
            )
            largeFilesList.addView(row)
            if (index < files.lastIndex) largeFilesList.addView(dividerView())
        }
    }

    // ------------------------------------------------------------------ UI helpers

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun rounded(color: Int, strokeColor: Int? = null, radiusDp: Int = 16): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }
    }

    private fun dividerView(): View {
        val v = View(this)
        v.setBackgroundColor(cardStroke)
        v.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(1),
        )
        return v
    }

    private fun card(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(cardBg, cardStroke, 20)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
    }

    private fun textView(
        text: String,
        sizeSp: Float,
        bold: Boolean = false,
        color: Int = textMain,
    ): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }
    }

    private fun bar(color: Int): ProgressBar {
        return ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressTintList = ColorStateList.valueOf(color)
            progressBackgroundTintList = ColorStateList.valueOf(cardStroke)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(10),
            ).apply { topMargin = dp(6); bottomMargin = dp(4) }
        }
    }

    private fun primaryButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.rgb(4, 26, 18))
            background = rounded(accent, null, 14)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(54),
            )
            setOnClickListener { onClick() }
        }
    }

    private fun secondaryButton(label: String, weight: Float, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 14f
            setTextColor(accent)
            background = rounded(cardBg, accent, 12)
            layoutParams = if (weight > 0f) {
                LinearLayout.LayoutParams(0, dp(48), weight)
            } else {
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(48),
                )
            }
            setOnClickListener { onClick() }
        }
    }

    private fun smallButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 12f
            setTextColor(accent)
            background = rounded(cardBg, accent, 10)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(38),
            )
            setOnClickListener { onClick() }
        }
    }

    private fun spacer(hDp: Int): View {
        val v = View(this)
        v.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(hDp),
        )
        return v
    }

    private fun spaceW(wDp: Int): View {
        val v = View(this)
        v.layoutParams = LinearLayout.LayoutParams(dp(wDp), ViewGroup.LayoutParams.WRAP_CONTENT)
        return v
    }
}
