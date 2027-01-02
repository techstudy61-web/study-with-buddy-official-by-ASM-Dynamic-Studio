package com.asmdynamic.studywithbuddy

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale

object SwbWidgetStore {
    private const val PREFS_NAME = "swb_home_widget_store"

    fun saveFromWidgetPayload(context: Context, payloadJson: String) {
        try {
            val obj = JSONObject(payloadJson)
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val editor = prefs.edit()

            val subject = obj.optString("subject", obj.optString("label", "")).trim()
            if (subject.isNotBlank()) {
                editor.putString("subject", subject)
            }

            if (obj.has("streakDays")) {
                editor.putInt("streak_days", obj.optInt("streakDays", 1).coerceAtLeast(0))
            }

            if (obj.has("todaySteps")) {
                editor.putInt("today_steps", obj.optInt("todaySteps", 0).coerceAtLeast(0))
            }

            val isRunning = obj.optBoolean("isRunning", false)
            val strictMode = obj.optBoolean("strictMode", false)
            val remainingSec = obj.optLong("remainingSec", 0L)
            val mode = obj.optString("mode", "focus")
            val secondary = obj.optString("secondaryText", "").trim()

            val status = when {
                isRunning && strictMode && remainingSec > 0L ->
                    "Strict 2x XP · ${formatShortTime(remainingSec)} left"
                isRunning && remainingSec > 0L ->
                    "Focus Live · ${formatShortTime(remainingSec)} left"
                mode == "break" -> "Break Time · Recharge"
                secondary.isNotBlank() -> secondary
                else -> "Ready for Deep Focus"
            }
            editor.putString("status_text", status)
            editor.putBoolean("strict_active", strictMode && isRunning)
            editor.apply()
        } catch (_: Exception) {
        }
        SwbHomeWidgetProvider.updateAllWidgets(context)
    }

    fun updateRuntimeStats(
        context: Context,
        steps: Int? = null,
        strictActive: Boolean? = null,
        subject: String? = null,
        statusText: String? = null
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        if (steps != null) editor.putInt("today_steps", steps.coerceAtLeast(0))
        if (strictActive != null) editor.putBoolean("strict_active", strictActive)
        if (!subject.isNullOrBlank()) editor.putString("subject", subject)
        if (!statusText.isNullOrBlank()) editor.putString("status_text", statusText)
        editor.apply()
        SwbHomeWidgetProvider.updateAllWidgets(context)
    }

    fun getStreakDays(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt("streak_days", 1).coerceAtLeast(0)
    }

    fun getTodaySteps(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val stored = prefs.getInt("today_steps", 0)
        return maxOf(stored, SwbNativeService.currentTodaySteps)
    }

    fun getSubject(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString("subject", "Deep Focus") ?: "Deep Focus"
    }

    fun getStatusText(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val strict = SwbNativeService.isBlockerRunning || prefs.getBoolean("strict_active", false)
        return if (strict) {
            "Strict Shield ARMED · 2x XP"
        } else {
            prefs.getString("status_text", "Tap to launch Focus Room") ?: "Tap to launch Focus Room"
        }
    }

    fun isStrictActive(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return SwbNativeService.isBlockerRunning || prefs.getBoolean("strict_active", false)
    }

    private fun formatShortTime(seconds: Long): String {
        val safe = seconds.coerceAtLeast(0L)
        val mins = safe / 60L
        val secs = safe % 60L
        return String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}

class SwbHomeWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateMainWidget(context, appWidgetManager, appWidgetId)
        }
    }

    companion object {
        const val EXTRA_WIDGET_ACTION = "swb_widget_action"

        fun updateAllWidgets(context: Context) {
            try {
                val manager = AppWidgetManager.getInstance(context)
                val mainIds = manager.getAppWidgetIds(
                    ComponentName(context, SwbHomeWidgetProvider::class.java)
                )
                for (id in mainIds) {
                    updateMainWidget(context, manager, id)
                }

                val compactIds = manager.getAppWidgetIds(
                    ComponentName(context, SwbCompactWidgetProvider::class.java)
                )
                for (id in compactIds) {
                    SwbCompactWidgetProvider.updateCompactWidget(context, manager, id)
                }

                SwbExtraWidgetsUpdater.updateAll(context, manager)
            } catch (_: Exception) {
            }
        }

        fun buildLaunchPendingIntent(context: Context, actionKey: String, requestCode: Int): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
                putExtra(EXTRA_WIDGET_ACTION, actionKey)
            }
            return PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }

        fun updateMainWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_swb_main)

            val streak = SwbWidgetStore.getStreakDays(context)
            val steps = SwbWidgetStore.getTodaySteps(context)
            val subject = SwbWidgetStore.getSubject(context)
            val status = SwbWidgetStore.getStatusText(context)
            val strict = SwbWidgetStore.isStrictActive(context)
            val formattedSteps = NumberFormat.getIntegerInstance(Locale.US).format(steps)

            views.setTextViewText(R.id.widget_streak_badge, "${streak}d Streak")
            views.setTextViewText(R.id.widget_subject_title, subject)
            views.setTextViewText(R.id.widget_status_subtitle, status)
            views.setTextViewText(R.id.widget_steps_value, formattedSteps)
            views.setTextViewText(
                R.id.widget_shield_value,
                if (strict) "ARMED" else "READY"
            )

            views.setOnClickPendingIntent(
                R.id.widget_root_card,
                buildLaunchPendingIntent(context, "open", 1001)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_focus,
                buildLaunchPendingIntent(context, "focus", 1002)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_gps,
                buildLaunchPendingIntent(context, "gps", 1003)
            )

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}

class SwbCompactWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateCompactWidget(context, appWidgetManager, appWidgetId)
        }
    }

    companion object {
        fun updateCompactWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_swb_compact)

            val streak = SwbWidgetStore.getStreakDays(context)
            val steps = SwbWidgetStore.getTodaySteps(context)
            val strict = SwbWidgetStore.isStrictActive(context)
            val formattedSteps = NumberFormat.getIntegerInstance(Locale.US).format(steps)

            views.setTextViewText(
                R.id.compact_title,
                if (strict) "Strict Shield ON · ${streak}d" else "Study With Buddy · ${streak}d"
            )
            views.setTextViewText(
                R.id.compact_subtitle,
                "$formattedSteps steps today · Tap to Focus"
            )

            views.setOnClickPendingIntent(
                R.id.compact_root,
                SwbHomeWidgetProvider.buildLaunchPendingIntent(context, "open", 2001)
            )
            views.setOnClickPendingIntent(
                R.id.compact_btn_focus,
                SwbHomeWidgetProvider.buildLaunchPendingIntent(context, "focus", 2002)
            )

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
