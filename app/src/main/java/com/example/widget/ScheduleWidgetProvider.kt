package com.example.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R
import com.example.domain.calendar.PersianCalendarHelper as Dates
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Calendar

class ScheduleWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            CHANGED, ALARM, PREV, NEXT, TODAY, REFRESH, Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> redraw(context, intent)
            else -> super.onReceive(context, intent)
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = redraw(context)

    override fun onAppWidgetOptionsChanged(
        context: Context, manager: AppWidgetManager, id: Int, options: Bundle
    ) = redraw(context)

    override fun onDeleted(context: Context, ids: IntArray) {
        val edit = context.widgetPrefs().edit()
        ids.forEach { edit.remove("base$it").remove("date$it") }
        edit.apply()
    }

    override fun onDisabled(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(action(context, ALARM))
    }

    private fun redraw(context: Context, intent: Intent? = null) {
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                updates.withLock {
                    val manager = AppWidgetManager.getInstance(app)
                    val ids = manager.getAppWidgetIds(ComponentName(app, ScheduleWidgetProvider::class.java))
                    if (ids.isEmpty()) return@withLock
                    val now = Calendar.getInstance()
                    val today = Dates.getTodayJdn()
                    val id = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1) ?: -1
                    if (id in ids) {
                        val selected = app.selectedDate(id, today)
                        val date = when (intent?.action) {
                            PREV -> selected - 1
                            NEXT -> selected + 1
                            TODAY -> today
                            else -> selected
                        }
                        app.widgetPrefs().edit().putLong("base$id", today).putLong("date$id", date).apply()
                        if (intent?.action == REFRESH) WidgetRefreshJob.request(app)
                    }
                    val days = mutableMapOf<Long, WidgetDay>()
                    val status = WidgetRefreshJob.status(app)
                    for (widgetId in ids) {
                        val date = app.selectedDate(widgetId, today)
                        val day = days.getOrPut(date) { loadDay(app, date, today, now) }
                        render(app, manager, widgetId, day, status)
                    }
                    scheduleTransition(app, now, days[today], status != null)
                }
            } catch (e: Exception) {
                Log.e("ScheduleWidget", "Could not update daily schedule", e)
            } finally {
                pending?.finish()
            }
        }
    }

    // An inexact, non-waking alarm keeps the widget current without a minute timer.
    private fun scheduleTransition(context: Context, now: Calendar, today: WidgetDay?, transient: Boolean) {
        val midnight = (now.clone() as Calendar).apply {
            add(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        var at = midnight.timeInMillis
        if (transient) at = minOf(at, now.timeInMillis + 121000L)
        for (row in today?.rows.orEmpty()) {
            for (time in listOf(row.course.startTime, row.course.endTime)) {
                val hour = time.substringBefore(':').toIntOrNull() ?: continue
                val minute = time.substringAfter(':').toIntOrNull() ?: continue
                val change = (now.clone() as Calendar).apply {
                    set(Calendar.HOUR_OF_DAY, hour)
                    set(Calendar.MINUTE, minute)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                if (change.after(now)) at = minOf(at, change.timeInMillis)
            }
        }
        context.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, at, action(context, ALARM))
    }

    @Suppress("DEPRECATION")
    private fun render(context: Context, manager: AppWidgetManager, id: Int, day: WidgetDay, status: String?) {
        val theme = day.theme
        val today = day.date == day.today
        val options = manager.getAppWidgetOptions(id)
        val height = options.getInt(if (context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
            AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        val compact = height in 1..145
        val name = Dates.getDayOfWeekName(Dates.getDayOfWeekIndex(day.date))
        val parity = Dates.getWeekParityString(day.week)
        val date = Dates.jdnToJalali(day.date).formatted
        val count = day.rows.size
        val summary = when {
            count == 0 -> "مشاهدهٔ برنامه"
            today && day.rows.all { it.phase == Phase.PAST } -> "کلاس‌های امروز تمام شد"
            today -> "$count کلاس  ·  ${day.rows.count { it.phase != Phase.PAST }} باقی‌مانده"
            else -> "$count کلاس"
        }
        val open = Intent(context, MainActivity::class.java).apply {
            this.action = OPEN
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            putExtra(DATE, day.date)
        }
        val launch = PendingIntent.getActivity(context, id, open, FLAGS)
        val views = RemoteViews(context.packageName, R.layout.widget_next_class).apply {
            setInt(R.id.widget_root, "setBackgroundResource", theme.background)
            setInt(R.id.widget_refresh, "setBackgroundResource", theme.panel)
            setInt(R.id.widget_empty, "setBackgroundResource", theme.panel)
            for (icon in listOf(R.id.widget_refresh, R.id.widget_next, R.id.widget_prev))
                setInt(icon, "setColorFilter", theme.ink)
            setTextColor(R.id.widget_day_text, theme.ink)
            setTextColor(R.id.widget_week, theme.muted)
            setTextColor(R.id.widget_empty, theme.ink)
            setTextColor(R.id.widget_today, theme.ink)
            setTextColor(R.id.widget_footer, theme.muted)
            setTextViewText(R.id.widget_day_text, "$name، $date")
            setContentDescription(R.id.widget_date, "$name، $date، " +
                if (today) "مشاهدهٔ برنامه" else "بازگشت به امروز")
            val subtitle = if (day.configured) "هفتهٔ ${day.week}  ·  $parity" else "تنظیم هفته در برنامه"
            setTextViewText(R.id.widget_week, fa(if (compact && status != null) status else subtitle))
            setTextViewText(R.id.widget_footer, fa(status ?: summary))
            setTextViewText(R.id.widget_today, if (today) "امروز" else "بازگشت به امروز")
            setViewVisibility(R.id.widget_bottom, if (compact) View.GONE else View.VISIBLE)
            setOnClickPendingIntent(R.id.widget_root, launch)
            setOnClickPendingIntent(R.id.widget_prev, action(context, PREV, id))
            setOnClickPendingIntent(R.id.widget_next, action(context, NEXT, id))
            setOnClickPendingIntent(R.id.widget_refresh, action(context, REFRESH, id))
            setOnClickPendingIntent(R.id.widget_today, if (today) launch else action(context, TODAY, id))
            setOnClickPendingIntent(R.id.widget_date, if (today) launch else action(context, TODAY, id))
            setOnClickPendingIntent(R.id.widget_empty, launch)
            setOnClickPendingIntent(R.id.widget_footer, launch)
            setViewVisibility(R.id.widget_empty, if (count == 0) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.widget_classes, if (count == 0) View.GONE else View.VISIBLE)
            setTextViewText(R.id.widget_empty, when {
                !day.hasSchedule -> "برای افزودن درس‌ها لمس کن"
                today -> "امروز کلاس نداری"
                else -> "این روز کلاس نداری"
            })
            setPendingIntentTemplate(R.id.widget_classes, launch)
            if (Build.VERSION.SDK_INT >= 31) {
                val items = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1)
                day.rows.indices.forEach { items.addItem(it.toLong(), day.rowView(context, it)) }
                setRemoteAdapter(R.id.widget_classes, items.build())
            } else {
                val service = Intent(context, WidgetListService::class.java).apply {
                    data = Uri.parse("classify://widget/$id")
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                }
                setRemoteAdapter(R.id.widget_classes, service)
            }
            val current = day.rows.indexOfFirst { it.phase == Phase.LIVE || it.phase == Phase.NEXT }
            setScrollPosition(R.id.widget_classes, current.coerceAtLeast(0))
        }
        manager.updateAppWidget(id, views)
        if (Build.VERSION.SDK_INT < 31) manager.notifyAppWidgetViewDataChanged(id, R.id.widget_classes)
    }

    companion object {
        const val OPEN = "com.example.widget.OPEN"
        const val DATE = "widget_date"
        private const val CHANGED = "com.example.ACTION_SCHEDULE_CHANGED"
        private const val PREV = "com.example.widget.PREV"
        private const val NEXT = "com.example.widget.NEXT"
        private const val TODAY = "com.example.widget.TODAY"
        private const val REFRESH = "com.example.widget.REFRESH"
        private const val ALARM = "com.example.widget.ALARM"
        private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        private val updates = Mutex()

        private fun action(context: Context, name: String, id: Int = 0): PendingIntent {
            val intent = Intent(context, ScheduleWidgetProvider::class.java).setAction(name)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            return PendingIntent.getBroadcast(context, id, intent, FLAGS)
        }

        fun updateAllWidgets(context: Context) {
            context.sendBroadcast(Intent(context, ScheduleWidgetProvider::class.java).setAction(CHANGED))
        }

        fun getPersianDayIndex(calendarDayOfWeek: Int) = calendarDayOfWeek % 7
        fun getDayNameFa(dayIndex: Int) = Dates.getDayOfWeekName(dayIndex)
    }
}
