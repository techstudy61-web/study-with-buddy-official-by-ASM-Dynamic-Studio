package com.asmdynamic.studywithbuddy

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

class SwbOverlayManager(private val context: Context) {

    var onOverlayClosed: (() -> Unit)? = null
    var onOverlayCommand: ((String) -> Unit)? = null

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var timerRootView: LinearLayout? = null
    private var timerParams: WindowManager.LayoutParams? = null
    private var timerTitleView: TextView? = null
    private var timerBadgeView: TextView? = null
    private var flipClockRow: LinearLayout? = null
    private var flipTileLeft: FrameLayout? = null
    private var flipColonView: TextView? = null
    private var flipTileRight: FrameLayout? = null
    private var flipTileHours: FrameLayout? = null
    private var flipColonHours: TextView? = null
    private var timerTextView: TextView? = null
    private var timerSubView: TextView? = null
    private var timerDotView: View? = null
    private var progressFillView: View? = null
    private var progressTrackView: FrameLayout? = null
    private var controlsRowView: LinearLayout? = null
    private var pauseBtnView: TextView? = null

    private var rootBgDrawable: GradientDrawable? = null
    private var dotBgDrawable: GradientDrawable? = null
    private var badgeBgDrawable: GradientDrawable? = null
    private var fillBgDrawable: GradientDrawable? = null
    private var pauseBtnBgDrawable: GradientDrawable? = null
    private var lastAppliedAccent: Int = Int.MIN_VALUE
    private var lastAppliedDotColor: Int = Int.MIN_VALUE

    private var snapAnimator: ValueAnimator? = null
    private var pulseAnimator: ValueAnimator? = null
    private var controlsExpanded: Boolean = false

    // Live OS-level widget state (keeps ticking even when WebView is backgrounded)
    private var widgetKind: String = "timer"
    private var widgetSubject: String = "Deep Focus"
    private var widgetAccentHex: String = "#10B981"
    private var widgetIsRunning: Boolean = true
    private var widgetStrictMode: Boolean = false
    private var widgetXpMultiplier: Int = 1
    private var widgetMode: String = "focus"
    private var widgetEndsAtMs: Long? = null
    private var widgetRemainingSec: Long = 1500L
    private var widgetTotalSec: Long = 1500L
    private var widgetNoteText: String = ""
    private var widgetSecondaryText: String = ""
    private var widgetStreakDays: Int = 1
    private var staticTimeOverride: String? = null

    private var roastRootView: LinearLayout? = null

    fun isRoastOverlayVisible(): Boolean = roastRootView != null

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (timerRootView == null) return
            renderCurrentWidgetState()
            if (widgetIsRunning && widgetEndsAtMs != null && (widgetKind == "timer" || widgetKind == "countdown")) {
                mainHandler.postDelayed(this, 1000L)
            }
        }
    }

    private fun dp(value: Int): Int {
        return (value * context.resources.displayMetrics.density).toInt()
    }

    private fun safeTopInsetPx(): Int {
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBarH = if (resId > 0) context.resources.getDimensionPixelSize(resId) else dp(32)
        return statusBarH + dp(8)
    }

    private fun parseColorSafe(hex: String, fallback: Int): Int {
        return try {
            Color.parseColor(hex)
        } catch (_: Exception) {
            fallback
        }
    }

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun formatClock(seconds: Long): String {
        val safe = max(0L, seconds)
        val days = safe / 86400L
        val hrs = (safe % 86400L) / 3600L
        val mins = (safe % 3600L) / 60L
        val secs = safe % 60L
        return when {
            days > 0L -> String.format(Locale.US, "%dd %02dh %02dm", days, hrs, mins)
            hrs > 0L -> String.format(Locale.US, "%02d:%02d:%02d", hrs, mins, secs)
            else -> String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    private fun computeLiveRemainingSec(): Long {
        val endMs = widgetEndsAtMs
        return if (widgetIsRunning && endMs != null) {
            max(0L, ceil((endMs - System.currentTimeMillis()) / 1000.0).toLong())
        } else {
            max(0L, widgetRemainingSec)
        }
    }

    private fun triggerHapticAlert() {
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                vibrator.vibrate(
                    VibrationEffect.createWaveform(longArrayOf(0L, 120L, 80L, 160L), -1)
                )
            }
        } catch (_: Exception) {
        }
    }

    private fun triggerAlertTone() {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 220)
            mainHandler.postDelayed({
                try {
                    tg.release()
                } catch (_: Exception) {
                }
            }, 350L)
        } catch (_: Exception) {
        }
    }

    fun showOrUpdateCustomWidget(payloadJson: String) {
        mainHandler.post {
            if (!Settings.canDrawOverlays(context)) return@post
            try {
                val obj = JSONObject(payloadJson)
                staticTimeOverride = null
                widgetKind = obj.optString("widgetKind", "timer").ifBlank { "timer" }
                widgetSubject = obj.optString("subject", obj.optString("label", "Deep Focus")).ifBlank { "Deep Focus" }
                widgetMode = obj.optString("mode", "focus").ifBlank { "focus" }
                widgetStrictMode = obj.optBoolean("strictMode", false)
                widgetXpMultiplier = obj.optInt("xpMultiplier", if (widgetStrictMode) 2 else 1)
                widgetIsRunning = obj.optBoolean("isRunning", true)
                widgetRemainingSec = max(0L, obj.optLong("remainingSec", 1500L))
                widgetTotalSec = max(1L, obj.optLong("totalSec", max(1L, widgetRemainingSec)))
                widgetEndsAtMs = if (!obj.isNull("endsAtMs")) {
                    val raw = obj.optLong("endsAtMs", -1L)
                    if (raw > 0L) raw else null
                } else {
                    null
                }
                widgetNoteText = obj.optString("noteText", "")
                widgetSecondaryText = obj.optString("secondaryText", "")
                widgetStreakDays = max(0, obj.optInt("streakDays", 1))

                val fallbackAccent = when {
                    widgetMode == "break" -> "#F59E0B"
                    widgetMode == "gym_rest" -> "#A3E635"
                    widgetStrictMode -> "#10B981"
                    widgetKind == "countdown" -> "#22D3EE"
                    widgetKind == "note" -> "#A78BFA"
                    else -> "#10B981"
                }
                val incomingAccent = obj.optString("accentHex", obj.optString("accent", fallbackAccent))
                    .ifBlank { fallbackAccent }
                // Avoid harsh neon yellow outline when strict mode passes raw gold
                widgetAccentHex = if (incomingAccent.equals("#D4AF37", ignoreCase = true) ||
                    incomingAccent.equals("#EAB308", ignoreCase = true)
                ) {
                    "#10B981"
                } else {
                    incomingAccent
                }
            } catch (_: Exception) {
            }

            ensureFloatingWidgetView()
            renderCurrentWidgetState()
            restartTickerIfNeeded()
        }
    }

    fun showOrUpdateFloatingTimer(
        timeText: String,
        label: String,
        accentHex: String,
        isRunning: Boolean
    ) {
        mainHandler.post {
            if (!Settings.canDrawOverlays(context)) return@post
            widgetKind = "timer"
            widgetSubject = label.ifBlank { "Deep Focus" }
            widgetAccentHex = accentHex.ifBlank { "#10B981" }
            widgetIsRunning = isRunning
            widgetEndsAtMs = null
            staticTimeOverride = timeText.ifBlank { "25:00" }

            ensureFloatingWidgetView()
            renderCurrentWidgetState()
            mainHandler.removeCallbacks(tickRunnable)
        }
    }

    private fun restartTickerIfNeeded() {
        mainHandler.removeCallbacks(tickRunnable)
        if (timerRootView != null && widgetIsRunning && widgetEndsAtMs != null && (widgetKind == "timer" || widgetKind == "countdown")) {
            mainHandler.postDelayed(tickRunnable, 1000L)
        }
    }

    private fun createFlipDigitTile(initialText: String): FrameLayout {
        val container = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(50), dp(46))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#24324A"),
                    Color.parseColor("#182236"),
                    Color.parseColor("#0B111F"),
                    Color.parseColor("#070C17")
                )
            ).apply {
                cornerRadius = dp(11).toFloat()
                setStroke(dp(1), Color.parseColor("#33FFFFFF"))
            }
            elevation = dp(4).toFloat()
            cameraDistance = 6000f * context.resources.displayMetrics.density
        }

        val digitTv = TextView(context).apply {
            tag = "digit"
            text = initialText
            textSize = 22f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#F8FAFC"))
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        // Authentic mechanical flip-clock center hinge crease
        val splitCrease = View(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                dp(2),
                Gravity.CENTER_VERTICAL
            )
            setBackgroundColor(Color.parseColor("#E602050B"))
        }

        val leftHinge = View(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp(3), dp(8), Gravity.CENTER_VERTICAL or Gravity.START)
            background = GradientDrawable().apply {
                cornerRadius = dp(2).toFloat()
                setColor(Color.parseColor("#6694A3B8"))
            }
        }

        val rightHinge = View(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp(3), dp(8), Gravity.CENTER_VERTICAL or Gravity.END)
            background = GradientDrawable().apply {
                cornerRadius = dp(2).toFloat()
                setColor(Color.parseColor("#6694A3B8"))
            }
        }

        container.addView(digitTv)
        container.addView(splitCrease)
        container.addView(leftHinge)
        container.addView(rightHinge)
        return container
    }

    private fun setFlipTileValue(tile: FrameLayout?, newValue: String) {
        if (tile == null) return
        val tv = tile.findViewWithTag<TextView>("digit") ?: return
        val prev = tv.text?.toString() ?: ""
        if (prev == newValue) return

        // 3D mechanical flip-down animation when digit ticks
        tile.animate().cancel()
        tile.animate()
            .rotationX(-75f)
            .setDuration(110L)
            .withEndAction {
                tv.text = newValue
                tile.rotationX = 75f
                tile.animate()
                    .rotationX(0f)
                    .setDuration(140L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
            .start()
    }

    private fun createFlipColon(): TextView {
        return TextView(context).apply {
            text = ":"
            textSize = 18f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#6EE7B7"))
            gravity = Gravity.CENTER
            setPadding(dp(4), 0, dp(4), dp(2))
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureFloatingWidgetView() {
        if (timerRootView != null) return

        val accentColor = parseColorSafe(widgetAccentHex, Color.parseColor("#10B981"))
        lastAppliedAccent = accentColor
        lastAppliedDotColor = accentColor

        val subtleRim = Color.argb(120, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))

        val rootBg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#F20B1322"), Color.parseColor("#F7050912"))
        ).apply {
            cornerRadius = dp(22).toFloat()
            setStroke(dp(1), subtleRim)
        }
        val dotBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(accentColor)
        }
        val badgeBg = GradientDrawable().apply {
            cornerRadius = dp(99).toFloat()
            setColor(Color.argb(38, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
            setStroke(dp(1), Color.argb(80, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
        }
        val fillBg = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(accentColor, Color.parseColor("#22D3EE"))
        ).apply {
            cornerRadius = dp(99).toFloat()
        }
        val pauseBg = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(accentColor)
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(10), dp(13), dp(11))
            background = rootBg
            elevation = dp(18).toFloat()
            alpha = 0f
            scaleX = 0.88f
            scaleY = 0.88f
        }

        // Sleek Header Row: Pulsing Dot + Subject + Glass Badge + Circular Close
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                marginEnd = dp(7)
            }
            background = dotBg
        }

        val titleTv = TextView(context).apply {
            text = widgetSubject
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.04f
            setTextColor(Color.parseColor("#E2E8F0"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }

        val badgeTv = TextView(context).apply {
            text = "LIVE"
            textSize = 8.5f
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.06f
            setTextColor(Color.parseColor("#A7F3D0"))
            setPadding(dp(7), dp(2), dp(7), dp(2))
            background = badgeBg
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(6)
            }
        }

        val closeTv = TextView(context).apply {
            text = "✕"
            textSize = 10.5f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#1AFFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
            setOnClickListener { hideFloatingTimer(notifyClosed = true) }
        }

        headerRow.addView(dot)
        headerRow.addView(titleTv)
        headerRow.addView(badgeTv)
        headerRow.addView(closeTv)

        // Luxury Flip-Clock Digit Tiles Row (for Timer Mode)
        val hoursTile = createFlipDigitTile("00").apply { visibility = View.GONE }
        val hoursColon = createFlipColon().apply { visibility = View.GONE }
        val leftTile = createFlipDigitTile("25")
        val mainColon = createFlipColon()
        val rightTile = createFlipDigitTile("00")

        val flipRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
                bottomMargin = dp(2)
            }
            addView(hoursTile)
            addView(hoursColon)
            addView(leftTile)
            addView(mainColon)
            addView(rightTile)
        }

        // Standard Display (for Note / Streak / Multi-day Countdown)
        val textDisplay = TextView(context).apply {
            text = ""
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(6), 0, dp(2))
            visibility = View.GONE
        }

        val subTv = TextView(context).apply {
            text = ""
            textSize = 9.5f
            setTextColor(Color.parseColor("#94A3B8"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }

        // Sleek Gradient Progress Track
        val track = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(4)
            ).apply {
                topMargin = dp(8)
            }
            background = GradientDrawable().apply {
                cornerRadius = dp(99).toFloat()
                setColor(Color.parseColor("#1FFFFFFF"))
            }
        }

        val fill = View(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp(12), FrameLayout.LayoutParams.MATCH_PARENT)
            background = fillBg
        }
        track.addView(fill)

        // Tap-to-Expand Action Pills
        val controlsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(9)
            }
        }

        val pauseBtn = TextView(context).apply {
            text = "Pause"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#031912"))
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = pauseBg
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener {
                if (widgetStrictMode && widgetIsRunning) {
                    openStudyWithBuddy()
                } else {
                    onOverlayCommand?.invoke("toggle_pause")
                }
            }
        }

        val openBtn = TextView(context).apply {
            text = "Focus Room ↗"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E2E8F0"))
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#1A2639"))
                setStroke(dp(1), Color.parseColor("#2A3B55"))
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                openStudyWithBuddy()
            }
        }

        controlsRow.addView(pauseBtn)
        controlsRow.addView(openBtn)

        root.addView(headerRow)
        root.addView(flipRow)
        root.addView(textDisplay)
        root.addView(subTv)
        root.addView(track)
        root.addView(controlsRow)

        val initialTopY = max(safeTopInsetPx() + dp(12), dp(128))
        val params = WindowManager.LayoutParams(
            dp(208),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = initialTopY
        }

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f

        root.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val metrics = context.resources.displayMetrics
                    val minY = safeTopInsetPx()
                    val viewH = if (root.height > 0) root.height else dp(112)
                    val maxY = max(minY + dp(40), metrics.heightPixels - viewH - dp(56))
                    params.x = startX + (event.rawX - touchX).toInt()
                    params.y = (startY + (event.rawY - touchY).toInt()).coerceIn(minY, maxY)
                    try {
                        if (root.isAttachedToWindow) {
                            windowManager.updateViewLayout(root, params)
                        }
                    } catch (_: Exception) {
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val moved = abs(event.rawX - touchX) + abs(event.rawY - touchY)
                    if (moved < dp(10)) {
                        toggleExpandedControls()
                    } else {
                        snapToNearestEdge(root, params)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    snapToNearestEdge(root, params)
                    true
                }
                else -> false
            }
        }

        try {
            windowManager.addView(root, params)
            timerRootView = root
            timerParams = params
            timerTitleView = titleTv
            timerBadgeView = badgeTv
            flipClockRow = flipRow
            flipTileHours = hoursTile
            flipColonHours = hoursColon
            flipTileLeft = leftTile
            flipColonView = mainColon
            flipTileRight = rightTile
            timerTextView = textDisplay
            timerSubView = subTv
            timerDotView = dot
            progressTrackView = track
            progressFillView = fill
            controlsRowView = controlsRow
            pauseBtnView = pauseBtn
            rootBgDrawable = rootBg
            dotBgDrawable = dotBg
            badgeBgDrawable = badgeBg
            fillBgDrawable = fillBg
            pauseBtnBgDrawable = pauseBg
            controlsExpanded = false

            root.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(240L)
                .setInterpolator(OvershootInterpolator(1.08f))
                .start()

            startDotPulse(dot)
        } catch (_: Exception) {
        }
    }

    private fun startDotPulse(dot: View) {
        pulseAnimator?.cancel()
        pulseAnimator = ValueAnimator.ofFloat(1f, 0.3f, 1f).apply {
            duration = 1400L
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { anim ->
                dot.alpha = if (widgetIsRunning) anim.animatedValue as Float else 0.7f
            }
            start()
        }
    }

    private fun toggleExpandedControls() {
        controlsExpanded = !controlsExpanded
        controlsRowView?.visibility = if (controlsExpanded) View.VISIBLE else View.GONE
        timerRootView?.let { view ->
            timerParams?.let { params ->
                try {
                    if (view.isAttachedToWindow) {
                        windowManager.updateViewLayout(view, params)
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun snapToNearestEdge(view: View, params: WindowManager.LayoutParams) {
        val metrics = context.resources.displayMetrics
        val margin = dp(12)
        val viewWidth = if (view.width > 0) view.width else dp(208)
        val centerX = params.x + viewWidth / 2
        val targetX = if (centerX < metrics.widthPixels / 2) {
            margin
        } else {
            max(margin, metrics.widthPixels - viewWidth - margin)
        }

        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                params.x = anim.animatedValue as Int
                try {
                    if (timerRootView === view && view.isAttachedToWindow) {
                        windowManager.updateViewLayout(view, params)
                    }
                } catch (_: Exception) {
                }
            }
            start()
        }
    }

    private fun updateFlipTilesFromClock(clockStr: String) {
        val parts = clockStr.split(":")
        if (parts.size == 3) {
            flipTileHours?.visibility = View.VISIBLE
            flipColonHours?.visibility = View.VISIBLE
            setFlipTileValue(flipTileHours, parts[0])
            setFlipTileValue(flipTileLeft, parts[1])
            setFlipTileValue(flipTileRight, parts[2])
        } else if (parts.size == 2) {
            flipTileHours?.visibility = View.GONE
            flipColonHours?.visibility = View.GONE
            setFlipTileValue(flipTileLeft, parts[0])
            setFlipTileValue(flipTileRight, parts[1])
        } else {
            flipTileHours?.visibility = View.GONE
            flipColonHours?.visibility = View.GONE
            setFlipTileValue(flipTileLeft, clockStr)
            setFlipTileValue(flipTileRight, "--")
        }
    }

    private fun renderCurrentWidgetState() {
        if (timerRootView == null) return
        val accentColor = parseColorSafe(widgetAccentHex, Color.parseColor("#10B981"))
        val dotColor = when {
            widgetKind == "note" -> accentColor
            widgetIsRunning -> accentColor
            else -> Color.parseColor("#F59E0B")
        }

        if (accentColor != lastAppliedAccent) {
            lastAppliedAccent = accentColor
            val subtleRim = Color.argb(120, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            rootBgDrawable?.setStroke(dp(1), subtleRim)
            badgeBgDrawable?.setColor(
                Color.argb(38, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            )
            badgeBgDrawable?.setStroke(
                dp(1),
                Color.argb(80, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            )
            fillBgDrawable?.colors = intArrayOf(accentColor, Color.parseColor("#22D3EE"))
            pauseBtnBgDrawable?.setColor(accentColor)
            flipColonView?.setTextColor(accentColor)
            flipColonHours?.setTextColor(accentColor)
        }

        if (dotColor != lastAppliedDotColor) {
            lastAppliedDotColor = dotColor
            dotBgDrawable?.setColor(dotColor)
        }

        timerTitleView?.text = widgetSubject.ifBlank { "Deep Focus" }

        val badgeLabel = when {
            widgetKind == "note" -> "NOTE"
            widgetKind == "streak" -> "STREAK"
            widgetKind == "countdown" -> "EXAM"
            widgetStrictMode && widgetMode == "focus" && widgetXpMultiplier >= 2 -> "SHIELD 2×"
            widgetMode == "break" -> "BREAK"
            widgetMode == "gym_rest" -> "REST"
            widgetIsRunning -> "FOCUS"
            else -> "PAUSED"
        }
        timerBadgeView?.text = badgeLabel

        val remSec = computeLiveRemainingSec()
        val pct = if (widgetTotalSec > 0L) {
            ((widgetTotalSec - remSec).toFloat() / widgetTotalSec.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

        when (widgetKind) {
            "note" -> {
                flipClockRow?.visibility = View.GONE
                timerTextView?.visibility = View.VISIBLE
                timerTextView?.textSize = 13f
                timerTextView?.setTextColor(Color.parseColor("#F8FAFC"))
                timerTextView?.text = widgetNoteText.ifBlank { "Stay focused!" }
                timerSubView?.visibility = View.GONE
                progressTrackView?.visibility = View.GONE
                pauseBtnView?.visibility = View.GONE
            }
            "streak" -> {
                flipClockRow?.visibility = View.GONE
                timerTextView?.visibility = View.VISIBLE
                timerTextView?.textSize = 17f
                timerTextView?.setTextColor(accentColor)
                timerTextView?.text = "${widgetStreakDays}d Streak 🔥"
                if (widgetSecondaryText.isNotBlank()) {
                    timerSubView?.text = widgetSecondaryText
                    timerSubView?.visibility = View.VISIBLE
                } else {
                    timerSubView?.visibility = View.GONE
                }
                progressTrackView?.visibility = View.VISIBLE
                pauseBtnView?.visibility = View.GONE
            }
            "countdown" -> {
                val formatted = formatClock(remSec)
                if (formatted.contains(":")) {
                    flipClockRow?.visibility = View.VISIBLE
                    timerTextView?.visibility = View.GONE
                    updateFlipTilesFromClock(formatted)
                } else {
                    flipClockRow?.visibility = View.GONE
                    timerTextView?.visibility = View.VISIBLE
                    timerTextView?.textSize = 17f
                    timerTextView?.setTextColor(accentColor)
                    timerTextView?.text = formatted
                }
                if (widgetSecondaryText.isNotBlank()) {
                    timerSubView?.text = widgetSecondaryText
                    timerSubView?.visibility = View.VISIBLE
                } else {
                    timerSubView?.visibility = View.GONE
                }
                progressTrackView?.visibility = View.VISIBLE
                pauseBtnView?.visibility = View.GONE
            }
            else -> {
                val clockText = staticTimeOverride ?: formatClock(remSec)
                flipClockRow?.visibility = View.VISIBLE
                timerTextView?.visibility = View.GONE
                updateFlipTilesFromClock(clockText)
                timerSubView?.visibility = View.GONE
                progressTrackView?.visibility = View.VISIBLE
                pauseBtnView?.visibility = View.VISIBLE
                pauseBtnView?.text = when {
                    widgetStrictMode && widgetIsRunning -> "Shield Locked"
                    widgetIsRunning -> "Pause"
                    else -> "Resume"
                }
            }
        }

        val trackW = dp(182)
        val fillW = max(dp(10), (trackW * pct).toInt())
        progressFillView?.let { fill ->
            val lp = fill.layoutParams
            if (lp != null && lp.width != fillW) {
                lp.width = fillW
                fill.layoutParams = lp
            }
        }
    }

    fun hideFloatingTimer(notifyClosed: Boolean = true) {
        mainHandler.post {
            mainHandler.removeCallbacks(tickRunnable)
            snapAnimator?.cancel()
            snapAnimator = null
            pulseAnimator?.cancel()
            pulseAnimator = null
            val wasVisible = timerRootView != null
            timerRootView?.let { view ->
                try {
                    if (view.isAttachedToWindow) {
                        windowManager.removeView(view)
                    }
                } catch (_: Exception) {
                }
            }
            timerRootView = null
            timerParams = null
            timerTitleView = null
            timerBadgeView = null
            flipClockRow = null
            flipTileHours = null
            flipColonHours = null
            flipTileLeft = null
            flipColonView = null
            flipTileRight = null
            timerTextView = null
            timerSubView = null
            timerDotView = null
            progressTrackView = null
            progressFillView = null
            controlsRowView = null
            pauseBtnView = null
            rootBgDrawable = null
            dotBgDrawable = null
            badgeBgDrawable = null
            fillBgDrawable = null
            pauseBtnBgDrawable = null
            lastAppliedAccent = Int.MIN_VALUE
            lastAppliedDotColor = Int.MIN_VALUE
            controlsExpanded = false
            if (notifyClosed && wasVisible) {
                onOverlayClosed?.invoke()
            }
        }
    }

    fun showStrictRoastOverlay(appName: String, roastLevel: String) {
        mainHandler.post {
            if (!Settings.canDrawOverlays(context)) return@post
            if (roastRootView != null) return@post

            triggerHapticAlert()
            triggerAlertTone()

            val roastText = when (roastLevel.lowercase(Locale.US)) {
                "chill" -> "Arre bhai, $appName baad mein dekh lena! Abhi focus session chal raha hai — wapas aaja aur 2× XP pakka kar."
                "savage" -> "Oye champion! $appName khol ke topper nahi banega bhai! Savage Bhai Shield ON hai — turant padhai pe wapas bhaag warna XP aur streak dono khatam!"
                else -> "Pakda gaya! Strict Focus Shield mein $appName allowed nahi hai. Focus mat tod — seedha Study With Buddy pe wapas chal!"
            }

            val badgeText = when (roastLevel.lowercase(Locale.US)) {
                "savage" -> "SAVAGE BHAI SHIELD · 2× XP PROTECTED"
                "chill" -> "CHILL FOCUS SHIELD · STAY LOCKED IN"
                else -> "STRICT FOCUS SHIELD · 2× XP ACTIVE"
            }

            val overlay = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setBackgroundColor(Color.parseColor("#F5030712"))
                setPadding(dp(22), dp(24), dp(22), dp(24))
                alpha = 0f
                isClickable = true
                isFocusable = true
            }

            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(24), dp(26), dp(24), dp(24))
                scaleX = 0.88f
                scaleY = 0.88f
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.parseColor("#11192E"), Color.parseColor("#070D19"))
                ).apply {
                    cornerRadius = dp(26).toFloat()
                    setStroke(dp(1), Color.parseColor("#AAFB7185"))
                }
                elevation = dp(24).toFloat()
            }

            val badge = TextView(context).apply {
                text = badgeText
                textSize = 10.5f
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.08f
                setTextColor(Color.parseColor("#FDA4AF"))
                setPadding(dp(13), dp(6), dp(13), dp(6))
                background = GradientDrawable().apply {
                    cornerRadius = dp(99).toFloat()
                    setColor(Color.parseColor("#2EFB7185"))
                    setStroke(dp(1), Color.parseColor("#66FB7185"))
                }
            }

            val heading = TextView(context).apply {
                text = "$appName Blocked!"
                textSize = 24f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(0, dp(18), 0, dp(10))
            }

            val body = TextView(context).apply {
                text = roastText
                textSize = 14.5f
                setLineSpacing(dp(4).toFloat(), 1f)
                setTextColor(Color.parseColor("#CBD5E1"))
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(24))
            }

            val backBtn = Button(context).apply {
                text = "Wapas Padhai Pe Chalo"
                textSize = 14.5f
                isAllCaps = false
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#031912"))
                setPadding(dp(26), dp(14), dp(26), dp(14))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(Color.parseColor("#10B981"), Color.parseColor("#22D3EE"))
                ).apply {
                    cornerRadius = dp(16).toFloat()
                }
                setOnClickListener {
                    hideStrictRoastOverlay()
                    openStudyWithBuddy()
                }
            }

            card.addView(badge)
            card.addView(heading)
            card.addView(body)
            card.addView(backBtn)
            overlay.addView(card)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )

            try {
                windowManager.addView(overlay, params)
                roastRootView = overlay
                overlay.animate().alpha(1f).setDuration(180L).start()
                card.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(240L)
                    .setInterpolator(OvershootInterpolator(1.08f))
                    .start()
            } catch (_: Exception) {
            }
        }
    }

    fun hideStrictRoastOverlay() {
        mainHandler.post {
            roastRootView?.let { view ->
                try {
                    if (view.isAttachedToWindow) {
                        windowManager.removeView(view)
                    }
                } catch (_: Exception) {
                }
            }
            roastRootView = null
        }
    }

    private fun openStudyWithBuddy() {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun cleanup() {
        hideFloatingTimer(notifyClosed = false)
        hideStrictRoastOverlay()
    }
}
