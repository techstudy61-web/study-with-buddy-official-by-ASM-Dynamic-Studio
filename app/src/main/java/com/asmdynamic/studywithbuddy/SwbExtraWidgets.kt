package com.asmdynamic.studywithbuddy

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object SwbExtraWidgetsUpdater {
    fun updateAll(context: Context, manager: AppWidgetManager) {
        try {
            val waterIds = manager.getAppWidgetIds(
                ComponentName(context, SwbWaterWidgetProvider::class.java)
            )
            for (id in waterIds) {
                SwbWaterWidgetProvider.updateWaterWidget(context, manager, id)
            }

            val walkIds = manager.getAppWidgetIds(
                ComponentName(context, SwbWalkingWidgetProvider::class.java)
            )
            for (id in walkIds) {
                SwbWalkingWidgetProvider.updateWalkingWidget(context, manager, id)
            }

            val gymIds = manager.getAppWidgetIds(
                ComponentName(context, SwbGymWidgetProvider::class.java)
            )
            for (id in gymIds) {
                SwbGymWidgetProvider.updateGymWidget(context, manager, id)
            }
        } catch (_: Exception) {
        }
    }
}

class SwbWaterWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_ADD_WATER = "com.asmdynamic.studywithbuddy.ACTION_ADD_WATER"
        const val ACTION_RESET_WATER = "com.asmdynamic.studywithbuddy.ACTION_RESET_WATER"
        private const val PREFS_WATER = "swb_water_widget_prefs"
        private const val DAILY_GOAL_GLASSES = 8

        private fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

        fun getTodayGlasses(context: Context): Int {
            val prefs = context.getSharedPreferences(PREFS_WATER, Context.MODE_PRIVATE)
            val savedDate = prefs.getString("water_date", "")
            return if (savedDate == todayKey()) {
                prefs.getInt("water_glasses", 0).coerceAtLeast(0)
            } else {
                0
            }
        }

        fun addGlass(context: Context, delta: Int) {
            val prefs = context.getSharedPreferences(PREFS_WATER, Context.MODE_PRIVATE)
            val today = todayKey()
            val current = getTodayGlasses(context)
            val updated = (current + delta).coerceIn(0, 20)
            prefs.edit()
                .putString("water_date", today)
                .putInt("water_glasses", updated)
                .apply()
        }

        fun updateWaterWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_swb_water)
            val glasses = getTodayGlasses(context)
            val ml = glasses * 250
            val goalReached = glasses >= DAILY_GOAL_GLASSES

            views.setTextViewText(R.id.water_count_value, "$glasses / $DAILY_GOAL_GLASSES")
            views.setTextViewText(
                R.id.water_ml_subtitle,
                if (goalReached) "${ml} ml · Daily Goal Done!" else "${ml} ml · Stay Hydrated"
            )

            val addIntent = Intent(context, SwbWaterWidgetProvider::class.java).apply {
                action = ACTION_ADD_WATER
            }
            val addPi = PendingIntent.getBroadcast(
                context,
                3001,
                addIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            views.setOnClickPendingIntent(R.id.water_btn_add, addPi)
            views.setOnClickPendingIntent(
                R.id.water_root,
                SwbHomeWidgetProvider.buildLaunchPendingIntent(context, "fuel", 3002)
            )

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_ADD_WATER -> {
                addGlass(context, 1)
                val mgr = AppWidgetManager.getInstance(context)
                SwbExtraWidgetsUpdater.updateAll(context, mgr)
            }
            ACTION_RESET_WATER -> {
                val prefs = context.getSharedPreferences(PREFS_WATER, Context.MODE_PRIVATE)
                prefs.edit().putString("water_date", todayKey()).putInt("water_glasses", 0).apply()
                val mgr = AppWidgetManager.getInstance(context)
                SwbExtraWidgetsUpdater.updateAll(context, mgr)
            }
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (id in appWidgetIds) {
            updateWaterWidget(context, appWidgetManager, id)
        }
    }
}

class SwbWalkingWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (id in appWidgetIds) {
            updateWalkingWidget(context, appWidgetManager, id)
        }
    }

    companion object {
        fun updateWalkingWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_swb_walking)
            val steps = SwbWidgetStore.getTodaySteps(context)
            val km = steps * 0.00076
            val kcal = (steps * 0.04).toInt()
            val formattedSteps = NumberFormat.getIntegerInstance(Locale.US).format(steps)

            views.setTextViewText(R.id.walk_steps_value, formattedSteps)
            views.setTextViewText(
                R.id.walk_metrics_value,
                String.format(Locale.US, "%.2f km · %d kcal", km, kcal)
            )

            views.setOnClickPendingIntent(
                R.id.walk_root,
                SwbHomeWidgetProvider.buildLaunchPendingIntent(context, "gps", 4001)
            )
            views.setOnClickPendingIntent(
                R.id.walk_btn_gps,
                SwbHomeWidgetProvider.buildLaunchPendingIntent(context, "gps", 4002)
            )

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}

class SwbGymWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (id in appWidgetIds) {
            updateGymWidget(context, appWidgetManager, id)
        }
    }

    companion object {
        fun updateGymWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_swb_gym)
            val streak = SwbWidgetStore.getStreakDays(context)
            val steps = SwbWidgetStore.getTodaySteps(context)
            val formattedSteps = NumberFormat.getIntegerInstance(Locale.US).format(steps)

            views.setTextViewText(R.id.gym_streak_badge, "${streak}d Streak")
            views.setTextViewText(R.id.gym_subtitle, "$formattedSteps steps · Iron Arena Ready")

            views.setOnClickPendingIntent(
                R.id.gym_root,
                SwbHomeWidgetProvider.buildLaunchPendingIntent(context, "gym", 5001)
            )
            views.setOnClickPendingIntent(
                R.id.gym_btn_workouts,
                SwbHomeWidgetProvider.buildLaunchPendingIntent(context, "workouts", 5002)
            )
            views.setOnClickPendingIntent(
                R.id.gym_btn_fuel,
                SwbHomeWidgetProvider.buildLaunchPendingIntent(context, "fuel", 5003)
            )

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
