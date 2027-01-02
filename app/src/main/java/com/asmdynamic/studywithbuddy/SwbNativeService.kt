package com.asmdynamic.studywithbuddy

import android.Manifest
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sqrt

class SwbNativeService : Service(), SensorEventListener {

    companion object {
        const val ACTION_START_SERVICE = "SWB_START_SERVICE"
        const val ACTION_SHOW_TIMER = "SWB_SHOW_TIMER"
        const val ACTION_HIDE_TIMER = "SWB_HIDE_TIMER"
        const val ACTION_ENABLE_BLOCKER = "SWB_ENABLE_BLOCKER"
        const val ACTION_DISABLE_BLOCKER = "SWB_DISABLE_BLOCKER"
        const val ACTION_TEST_ROAST = "SWB_TEST_ROAST"

        const val EXTRA_WIDGET_PAYLOAD_JSON = "widget_payload_json"
        const val EXTRA_TIME_TEXT = "time_text"
        const val EXTRA_LABEL = "label"
        const val EXTRA_ACCENT = "accent"
        const val EXTRA_RUNNING = "running"
        const val EXTRA_ROAST_LEVEL = "roast_level"
        const val EXTRA_BLOCKED_PACKAGES = "blocked_packages"

        private const val CHANNEL_ID = "swb_native_channel"
        private const val NOTIF_ID = 707
        private const val PREFS_NAME = "swb_native_prefs"

        @Volatile
        var currentTodaySteps: Int = 0

        @Volatile
        var isBlockerRunning: Boolean = false

        @Volatile
        var isFloatingOverlayActive: Boolean = false

        var onStepsUpdated: ((Int) -> Unit)? = null
        var onBlockedAppDetected: ((String, String) -> Unit)? = null
        var onOverlayClosed: (() -> Unit)? = null
        var onOverlayCommand: ((String) -> Unit)? = null

        val DEFAULT_BLOCKED_APPS = mapOf(
            "com.google.android.youtube" to "YouTube",
            "app.revanced.android.youtube" to "YouTube",
            "com.google.android.apps.youtube.kids" to "YouTube Kids",
            "com.google.android.apps.youtube.music" to "YouTube Music",
            "com.instagram.android" to "Instagram",
            "com.instagram.lite" to "Instagram",
            "com.facebook.katana" to "Facebook",
            "com.facebook.lite" to "Facebook",
            "com.snapchat.android" to "Snapchat",
            "com.zhiliaoapp.musically" to "TikTok",
            "com.ss.android.ugc.trill" to "TikTok",
            "com.twitter.android" to "X (Twitter)",
            "com.reddit.frontpage" to "Reddit",
            "in.mohalla.sharechat" to "ShareChat",
            "com.whatsapp" to "WhatsApp",
            "com.whatsapp.w4b" to "WhatsApp",
            "com.android.chrome" to "Chrome",
            "org.telegram.messenger" to "Telegram",
            "com.discord" to "Discord",
            "com.netflix.mediaclient" to "Netflix",
            "com.pubg.imobile" to "BGMI",
            "com.dts.freefireth" to "Free Fire",
            "com.dts.freefiremax" to "Free Fire MAX"
        )

        private val DEFAULT_CORE_SET = setOf(
            "com.google.android.youtube",
            "app.revanced.android.youtube",
            "com.instagram.android",
            "com.instagram.lite",
            "com.facebook.katana",
            "com.facebook.lite",
            "com.snapchat.android",
            "com.zhiliaoapp.musically",
            "com.twitter.android",
            "com.reddit.frontpage",
            "in.mohalla.sharechat"
        )

        fun normalizeBlockedPackages(rawList: List<String>?): MutableSet<String> {
            if (rawList.isNullOrEmpty()) return DEFAULT_CORE_SET.toMutableSet()
            val resolved = mutableSetOf<String>()
            for (raw in rawList) {
                val clean = raw.trim()
                if (clean.isBlank()) continue
                val lower = clean.lowercase(Locale.US)
                if (clean.contains(".")) {
                    resolved.add(clean)
                    if (lower == "com.google.android.youtube") {
                        resolved.add("app.revanced.android.youtube")
                    }
                    continue
                }
                when {
                    lower.contains("youtube") || lower == "yt" || lower.contains("shorts") -> {
                        resolved.add("com.google.android.youtube")
                        resolved.add("app.revanced.android.youtube")
                        resolved.add("com.google.android.apps.youtube.kids")
                    }
                    lower.contains("insta") || lower == "ig" || lower.contains("reels") -> {
                        resolved.add("com.instagram.android")
                        resolved.add("com.instagram.lite")
                    }
                    lower.contains("facebook") || lower == "fb" -> {
                        resolved.add("com.facebook.katana")
                        resolved.add("com.facebook.lite")
                    }
                    lower.contains("snap") -> resolved.add("com.snapchat.android")
                    lower.contains("tiktok") -> {
                        resolved.add("com.zhiliaoapp.musically")
                        resolved.add("com.ss.android.ugc.trill")
                    }
                    lower.contains("twitter") || lower == "x" -> resolved.add("com.twitter.android")
                    lower.contains("reddit") -> resolved.add("com.reddit.frontpage")
                    lower.contains("sharechat") -> resolved.add("in.mohalla.sharechat")
                    lower.contains("whatsapp") || lower == "wa" -> {
                        resolved.add("com.whatsapp")
                        resolved.add("com.whatsapp.w4b")
                    }
                    lower.contains("chrome") -> resolved.add("com.android.chrome")
                    lower.contains("telegram") -> resolved.add("org.telegram.messenger")
                    lower.contains("discord") -> resolved.add("com.discord")
                    lower.contains("netflix") -> resolved.add("com.netflix.mediaclient")
                    lower.contains("bgmi") || lower.contains("pubg") -> resolved.add("com.pubg.imobile")
                    lower.contains("freefire") || lower.contains("free fire") -> {
                        resolved.add("com.dts.freefireth")
                        resolved.add("com.dts.freefiremax")
                    }
                }
            }
            return if (resolved.isEmpty()) DEFAULT_CORE_SET.toMutableSet() else resolved
        }
    }

    private lateinit var overlayManager: SwbOverlayManager
    private lateinit var sensorManager: SensorManager
    private var stepSensor: Sensor? = null
    private var isStepRegistered = false
    private var gravityFiltered = 9.81f
    private var lastAccelStepMs = 0L

    private val handler = Handler(Looper.getMainLooper())
    private var blockedPackages = DEFAULT_CORE_SET.toMutableSet()
    private var roastLevel = "strict"
    private var lastTriggerMs = 0L
    private var lastTriggeredPkg: String? = null
    private var lastKnownForegroundPkg: String? = null
    private var lastWidgetStepPush: Int = -1
    private var autoArmedByWidget: Boolean = false

    private val monitorRunnable = object : Runnable {
        override fun run() {
            if (isBlockerRunning) {
                checkForegroundDistraction()
                handler.postDelayed(this, 750L)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        overlayManager = SwbOverlayManager(this).apply {
            onOverlayClosed = {
                isFloatingOverlayActive = false
                updateStatusNotification()
                SwbNativeService.onOverlayClosed?.invoke()
            }
            onOverlayCommand = { cmd ->
                SwbNativeService.onOverlayCommand?.invoke(cmd)
            }
        }
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager

        loadStoredSteps()
        restorePersistedBlockerState()
        registerStepCounter()
        createNotificationChannel()
        startForegroundSafe("Study With Buddy Active · Native Shield Ready")

        if (isBlockerRunning) {
            handler.removeCallbacks(monitorRunnable)
            handler.post(monitorRunnable)
            updateStatusNotification()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        registerStepCounter()

        if (intent == null) {
            restorePersistedBlockerState()
            if (isBlockerRunning) {
                handler.removeCallbacks(monitorRunnable)
                handler.post(monitorRunnable)
                updateStatusNotification()
            }
            return START_STICKY
        }

        when (intent.action) {
            ACTION_START_SERVICE -> {
                onStepsUpdated?.invoke(currentTodaySteps)
                SwbWidgetStore.updateRuntimeStats(this, steps = currentTodaySteps)
            }

            ACTION_SHOW_TIMER -> {
                if (!Settings.canDrawOverlays(this)) {
                    isFloatingOverlayActive = false
                    SwbNativeService.onOverlayClosed?.invoke()
                    return START_STICKY
                }
                val payloadJson = intent.getStringExtra(EXTRA_WIDGET_PAYLOAD_JSON)
                if (!payloadJson.isNullOrBlank()) {
                    isFloatingOverlayActive = true
                    overlayManager.showOrUpdateCustomWidget(payloadJson)
                    SwbWidgetStore.saveFromWidgetPayload(this, payloadJson)
                    try {
                        val obj = JSONObject(payloadJson)
                        val strict = obj.optBoolean("strictMode", false)
                        val running = obj.optBoolean("isRunning", true)
                        val mode = obj.optString("mode", "focus")
                        val incomingRoast = obj.optString("roastLevel", "").trim()
                        if (incomingRoast.isNotBlank()) {
                            roastLevel = incomingRoast
                        }
                        if (strict && running && mode != "break") {
                            if (!isBlockerRunning) {
                                autoArmedByWidget = true
                                isBlockerRunning = true
                                lastKnownForegroundPkg = null
                                lastTriggeredPkg = null
                                lastTriggerMs = 0L
                                persistBlockerState(true)
                                handler.removeCallbacks(monitorRunnable)
                                handler.post(monitorRunnable)
                                SwbWidgetStore.updateRuntimeStats(this, strictActive = true)
                            }
                        } else if (autoArmedByWidget && (!strict || !running)) {
                            autoArmedByWidget = false
                            isBlockerRunning = false
                            persistBlockerState(false)
                            handler.removeCallbacks(monitorRunnable)
                            overlayManager.hideStrictRoastOverlay()
                            SwbWidgetStore.updateRuntimeStats(this, strictActive = false)
                        }
                    } catch (_: Exception) {
                    }
                } else {
                    val time = intent.getStringExtra(EXTRA_TIME_TEXT) ?: "25:00"
                    val label = intent.getStringExtra(EXTRA_LABEL) ?: "Focus"
                    val accent = intent.getStringExtra(EXTRA_ACCENT) ?: "#10B981"
                    val running = intent.getBooleanExtra(EXTRA_RUNNING, true)
                    isFloatingOverlayActive = true
                    overlayManager.showOrUpdateFloatingTimer(time, label, accent, running)
                    SwbWidgetStore.updateRuntimeStats(
                        this,
                        subject = label,
                        statusText = if (running) "Focus Live · $time" else "Paused · $time"
                    )
                }
                updateStatusNotification()
            }

            ACTION_HIDE_TIMER -> {
                isFloatingOverlayActive = false
                overlayManager.hideFloatingTimer(notifyClosed = false)
                updateStatusNotification()
            }

            ACTION_ENABLE_BLOCKER -> {
                roastLevel = intent.getStringExtra(EXTRA_ROAST_LEVEL)?.ifBlank { "strict" } ?: "strict"
                val customList = intent.getStringArrayListExtra(EXTRA_BLOCKED_PACKAGES)
                blockedPackages = normalizeBlockedPackages(customList)
                lastKnownForegroundPkg = null
                lastTriggeredPkg = null
                lastTriggerMs = 0L
                autoArmedByWidget = false
                isBlockerRunning = true
                persistBlockerState(true)
                handler.removeCallbacks(monitorRunnable)
                handler.post(monitorRunnable)
                updateStatusNotification()
                SwbWidgetStore.updateRuntimeStats(this, strictActive = true)
            }

            ACTION_DISABLE_BLOCKER -> {
                autoArmedByWidget = false
                isBlockerRunning = false
                lastKnownForegroundPkg = null
                lastTriggeredPkg = null
                persistBlockerState(false)
                handler.removeCallbacks(monitorRunnable)
                overlayManager.hideStrictRoastOverlay()
                updateStatusNotification()
                SwbWidgetStore.updateRuntimeStats(this, strictActive = false)
            }

            ACTION_TEST_ROAST -> {
                if (Settings.canDrawOverlays(this)) {
                    val lvl = intent.getStringExtra(EXTRA_ROAST_LEVEL) ?: roastLevel
                    overlayManager.showStrictRoastOverlay("YouTube", lvl)
                    onBlockedAppDetected?.invoke("com.google.android.youtube", "YouTube")
                }
            }
        }
        return START_STICKY
    }

    private fun persistBlockerState(active: Boolean) {
        try {
            val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            prefs.edit()
                .putBoolean("blocker_active", active)
                .putString("blocker_roast_level", roastLevel)
                .putStringSet("blocker_packages", blockedPackages.toSet())
                .apply()
        } catch (_: Exception) {
        }
    }

    private fun restorePersistedBlockerState() {
        try {
            val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            val active = prefs.getBoolean("blocker_active", false)
            if (active) {
                roastLevel = prefs.getString("blocker_roast_level", "strict") ?: "strict"
                val savedSet = prefs.getStringSet("blocker_packages", null)
                if (!savedSet.isNullOrEmpty()) {
                    blockedPackages = savedSet.toMutableSet()
                }
                isBlockerRunning = true
            }
        } catch (_: Exception) {
        }
    }

    private fun hasUsageAccessPermission(): Boolean {
        return try {
            val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    private fun checkForegroundDistraction() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (!powerManager.isInteractive || keyguardManager.isKeyguardLocked) {
            return
        }
        if (!hasUsageAccessPermission() || !Settings.canDrawOverlays(this)) {
            return
        }

        val foregroundPkg = detectForegroundPackage() ?: return

        // Reset cooldown immediately when user returns to Study With Buddy or Home
        if (foregroundPkg == packageName || isHomeLauncher(foregroundPkg)) {
            lastTriggeredPkg = null
            lastTriggerMs = 0L
            return
        }
        if (isIgnoredSystemPackage(foregroundPkg)) return

        if (blockedPackages.contains(foregroundPkg)) {
            val now = System.currentTimeMillis()
            if (overlayManager.isRoastOverlayVisible()) return
            if (foregroundPkg == lastTriggeredPkg && (now - lastTriggerMs) < 1800L) return

            lastTriggeredPkg = foregroundPkg
            lastTriggerMs = now

            val appName = DEFAULT_BLOCKED_APPS[foregroundPkg] ?: resolveAppLabel(foregroundPkg)
            overlayManager.showStrictRoastOverlay(appName, roastLevel)
            onBlockedAppDetected?.invoke(foregroundPkg, appName)
        }
    }

    private fun isIgnoredSystemPackage(pkg: String): Boolean {
        return pkg == "com.android.systemui" ||
            pkg == "android" ||
            pkg.contains("inputmethod") ||
            pkg.contains("permissioncontroller")
    }

    /**
     * Dual-engine foreground detector:
     * 1) UsageEvents (ACTIVITY_RESUMED) for instant <1s detection
     * 2) UsageStats fallback for OEMs (OnePlus/OxygenOS/MIUI) where staying inside
     *    an already-open app produces no fresh transition events.
     */
    private fun detectForegroundPackage(): String? {
        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
        val end = System.currentTimeMillis()
        val lookbackMs = if (lastKnownForegroundPkg == null) 120_000L else 30_000L
        val start = end - lookbackMs

        return try {
            val events = usm.queryEvents(start, end)
            val event = UsageEvents.Event()
            var latestResumedPkg: String? = null
            var latestResumedTime = 0L

            val resumedType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                UsageEvents.Event.ACTIVITY_RESUMED
            } else {
                @Suppress("DEPRECATION")
                UsageEvents.Event.MOVE_TO_FOREGROUND
            }

            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val pkg = event.packageName
                if (pkg.isNullOrBlank() || isIgnoredSystemPackage(pkg)) continue
                if (event.eventType == resumedType && event.timeStamp >= latestResumedTime) {
                    latestResumedPkg = pkg
                    latestResumedTime = event.timeStamp
                }
            }

            if (latestResumedPkg != null) {
                lastKnownForegroundPkg = latestResumedPkg
                return latestResumedPkg
            }

            // Fallback: query recent UsageStats if no transition event occurred in window
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, end - 90_000L, end)
            val recent = stats
                ?.filter {
                    !it.packageName.isNullOrBlank() &&
                        !isIgnoredSystemPackage(it.packageName) &&
                        it.lastTimeUsed > (end - 12_000L)
                }
                ?.maxByOrNull { it.lastTimeUsed }

            if (recent != null) {
                lastKnownForegroundPkg = recent.packageName
            }

            lastKnownForegroundPkg
        } catch (_: Exception) {
            lastKnownForegroundPkg
        }
    }

    private fun isHomeLauncher(pkg: String): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolved = packageManager.resolveActivity(intent, 0)
            resolved?.activityInfo?.packageName == pkg
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveAppLabel(pkg: String): String {
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            "Blocked App"
        }
    }

    private fun hasActivityRecognitionPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACTIVITY_RECOGNITION
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun registerStepCounter() {
        if (isStepRegistered) return

        val hwCounter = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        val hwDetector = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)

        if (hwCounter != null || hwDetector != null) {
            if (!hasActivityRecognitionPermission()) return
            val chosen = hwCounter ?: hwDetector
            if (chosen != null) {
                try {
                    val registered = sensorManager.registerListener(
                        this,
                        chosen,
                        SensorManager.SENSOR_DELAY_UI,
                        0
                    )
                    if (registered) {
                        stepSensor = chosen
                        isStepRegistered = true
                    }
                } catch (_: Exception) {
                }
            }
            return
        }

        val accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (accel != null) {
            try {
                val registered = sensorManager.registerListener(
                    this,
                    accel,
                    SensorManager.SENSOR_DELAY_GAME,
                    0
                )
                if (registered) {
                    stepSensor = accel
                    isStepRegistered = true
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun todayDateKey(): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }

    private fun loadStoredSteps() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val savedDate = prefs.getString("step_date", "")
        currentTodaySteps = if (savedDate == todayDateKey()) {
            prefs.getInt("today_steps", 0)
        } else {
            0
        }
    }

    private fun pushStepsToWidgetThrottled(steps: Int) {
        if (lastWidgetStepPush < 0 || kotlin.math.abs(steps - lastWidgetStepPush) >= 15) {
            lastWidgetStepPush = steps
            SwbWidgetStore.updateRuntimeStats(this, steps = steps)
        }
    }

    private fun incrementStepCount(delta: Int) {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val today = todayDateKey()
        val savedDate = prefs.getString("step_date", "")
        if (savedDate != today) {
            currentTodaySteps = 0
            prefs.edit()
                .putString("step_date", today)
                .putInt("today_steps", 0)
                .putInt("step_offset", 0)
                .putFloat("step_baseline", -1f)
                .apply()
        }
        currentTodaySteps += delta.coerceAtLeast(1)
        prefs.edit().putInt("today_steps", currentTodaySteps).apply()
        onStepsUpdated?.invoke(currentTodaySteps)
        pushStepsToWidgetThrottled(currentTodaySteps)
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return

        when (event.sensor.type) {
            Sensor.TYPE_STEP_DETECTOR -> {
                val delta = event.values.firstOrNull()?.toInt() ?: 1
                incrementStepCount(delta)
            }

            Sensor.TYPE_ACCELEROMETER -> {
                if (event.values.size < 3) return
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                val mag = sqrt(x * x + y * y + z * z)
                gravityFiltered = 0.9f * gravityFiltered + 0.1f * mag
                val linearPeak = mag - gravityFiltered
                val now = System.currentTimeMillis()
                if (linearPeak > 2.3f && (now - lastAccelStepMs) > 350L) {
                    lastAccelStepMs = now
                    incrementStepCount(1)
                }
            }

            Sensor.TYPE_STEP_COUNTER -> {
                val totalSinceBoot = event.values.firstOrNull() ?: return
                val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                val today = todayDateKey()
                val savedDate = prefs.getString("step_date", "")
                var baseline = prefs.getFloat("step_baseline", -1f)
                var offset = prefs.getInt("step_offset", 0)

                if (savedDate != today) {
                    baseline = totalSinceBoot
                    offset = 0
                    currentTodaySteps = 0
                    prefs.edit()
                        .putString("step_date", today)
                        .putFloat("step_baseline", baseline)
                        .putInt("step_offset", 0)
                        .putInt("today_steps", 0)
                        .apply()
                } else if (baseline < 0f || totalSinceBoot < baseline) {
                    offset = currentTodaySteps
                    baseline = totalSinceBoot
                    prefs.edit()
                        .putFloat("step_baseline", baseline)
                        .putInt("step_offset", offset)
                        .apply()
                } else {
                    val steps = (offset + (totalSinceBoot - baseline).toInt()).coerceAtLeast(0)
                    if (steps != currentTodaySteps) {
                        currentTodaySteps = steps
                        prefs.edit().putInt("today_steps", steps).apply()
                    }
                }
                onStepsUpdated?.invoke(currentTodaySteps)
                pushStepsToWidgetThrottled(currentTodaySteps)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // No-op
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Study With Buddy Native Engine",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps Floating Widgets, Strict Blocker & Step Counter running smoothly"
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_swb)
            .setContentTitle("Study With Buddy")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun updateStatusNotification() {
        val text = when {
            isBlockerRunning && isFloatingOverlayActive -> "Strict Shield ON · Floating Widget Pinned"
            isBlockerRunning -> "Strict Focus Shield ON · 2x XP Protected"
            isFloatingOverlayActive -> "Floating Study Widget Pinned · Step Tracker ON"
            else -> "Study With Buddy Active · Native Engine Ready"
        }
        updateNotification(text)
    }

    private fun startForegroundSafe(text: String) {
        try {
            val notification = buildNotification(text)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (_: Exception) {
        }
    }

    private fun updateNotification(text: String) {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIF_ID, buildNotification(text))
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        isBlockerRunning = false
        isFloatingOverlayActive = false
        isStepRegistered = false
        lastKnownForegroundPkg = null
        lastTriggeredPkg = null
        handler.removeCallbacks(monitorRunnable)
        sensorManager.unregisterListener(this)
        overlayManager.cleanup()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
