package com.example.widget

import android.content.Context
import android.graphics.Color
import android.widget.RemoteViews
import com.example.R
import com.example.data.local.database.AppDatabase
import com.example.data.repository.UniversityScheduleRepository as Repo
import com.example.domain.calendar.EducationalWeekConfig
import com.example.domain.calendar.PersianCalendarHelper as Dates
import com.example.domain.model.ScheduleClass
import com.example.domain.model.ScheduleOfferingIdentity
import com.example.domain.normalizer.PersianTextNormalizer
import com.example.domain.parser.JsonScheduleParser
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

internal fun fa(value: String) = PersianTextNormalizer.toPersianDigits(value)

internal data class WidgetTheme(val mode: String?) {
    val light = mode == "LIGHT"
    val background = when (mode) {
        "LIGHT" -> R.drawable.widget_light
        "BLACK" -> R.drawable.widget_black
        else -> R.drawable.widget_background
    }
    val panel = if (light) R.drawable.widget_row_light else R.drawable.widget_row
    val focus = if (light) R.drawable.widget_badge_dark else R.drawable.widget_badge_background
    val ink = Color.parseColor(if (light) "#0C0E11" else "#F3F5F7")
    val muted = Color.parseColor(if (light) "#525B66" else "#B4BCC6")
}

internal enum class Phase(val title: String) {
    LIVE("در حال برگزاری"), NEXT("کلاس بعدی"), PAST("پایان یافته"), OTHER("")
}

internal data class WidgetSession(val course: ScheduleClass, val phase: Phase)

internal fun sessionsForDay(
    courses: List<ScheduleClass>, jdn: Long, week: Int, today: Long, time: String
): List<WidgetSession> {
    val index = Dates.getDayOfWeekIndex(jdn)
    val ordered = courses.filter { it.dayIndex == index && it.isValidForWeek(week) }
        .sortedBy { it.startTime }
    val next = ordered.firstOrNull { it.startTime > time }
    return ordered.map {
        val phase = when {
            jdn != today -> Phase.OTHER
            it.endTime <= time -> Phase.PAST
            it.startTime <= time -> Phase.LIVE
            it === next -> Phase.NEXT
            else -> Phase.OTHER
        }
        WidgetSession(it, phase)
    }
}

internal data class WidgetDay(
    val date: Long,
    val today: Long,
    val week: Int,
    val configured: Boolean,
    val theme: WidgetTheme,
    val hasSchedule: Boolean,
    val rows: List<WidgetSession>
)

internal fun Context.widgetPrefs() = getSharedPreferences("daily_widget", Context.MODE_PRIVATE)

// A browsed date belongs to one widget and expires when the local date changes.
internal fun Context.selectedDate(id: Int, today: Long): Long {
    val prefs = widgetPrefs()
    return if (prefs.getLong("base$id", 0) == today) prefs.getLong("date$id", today) else today
}

internal suspend fun loadDay(context: Context, date: Long, today: Long, now: Calendar): WidgetDay {
    val db = AppDatabase.getDatabase(context)
    val settings = db.settingsDao()
    val ref = settings.getSettingDirect(Repo.KEY_EDU_WEEK_REF_JDN)?.toLongOrNull()
    val number = settings.getSettingDirect(Repo.KEY_EDU_WEEK_REF_NUM)?.toIntOrNull()
    val config = EducationalWeekConfig(ref ?: today, number ?: 1, ref != null && number != null)
    val week = config.getWeekForDate(date)
    val theme = WidgetTheme(settings.getSettingDirect(Repo.KEY_THEME_MODE))
    val json = settings.getSettingDirect(Repo.KEY_INPUT_JSON).orEmpty()
    val courses = JsonScheduleParser.parse(json, Repo.SCHEDULE_ID_INPUT).getOrNull()?.classes.orEmpty()
    val day = Dates.getDayOfWeekIndex(date)
    val candidates = courses.filter { it.dayIndex == day && it.isValidForWeek(week) }
    val catalog = if (candidates.isEmpty()) emptyList() else {
        db.scheduleDao().getClassesForDay(Repo.SCHEDULE_ID_UNIVERSITY, day)
            .map { it.toDomain() }.filter { it.isValidForWeek(week) }
    }
    val matched = candidates.map { ScheduleOfferingIdentity.enrichFromCatalog(it, catalog) }
    val time = SimpleDateFormat("HH:mm", Locale.US).format(now.time)
    return WidgetDay(date, today, week, config.configured, theme, courses.isNotEmpty(),
        sessionsForDay(matched, date, week, today, time))
}

internal fun WidgetDay.rowView(context: Context, index: Int): RemoteViews {
    val (course, phase) = rows[index]
    val highlighted = phase == Phase.LIVE || (phase == Phase.NEXT && rows.none { it.phase == Phase.LIVE })
    val ink = when {
        highlighted -> if (theme.light) Color.WHITE else Color.BLACK
        phase == Phase.PAST -> theme.muted
        else -> theme.ink
    }
    val secondary = if (highlighted) ink else theme.muted
    return RemoteViews(context.packageName, R.layout.widget_session).apply {
        setInt(R.id.widget_card, "setBackgroundResource", if (highlighted) theme.focus else theme.panel)
        setTextViewText(R.id.widget_course_title, fa(course.courseName))
        setTextViewText(R.id.widget_time, fa("${course.startTime} – ${course.endTime}"))
        setTextViewText(R.id.widget_classroom, fa(course.classroom.ifBlank { "مکان نامشخص" }))
        setTextViewText(R.id.widget_badge, phase.title.ifBlank { course.sessionTypeLabel })
        setTextColor(R.id.widget_course_title, ink)
        setTextColor(R.id.widget_time, ink)
        setTextColor(R.id.widget_classroom, secondary)
        setTextColor(R.id.widget_badge, secondary)
        setInt(R.id.widget_pin, "setColorFilter", secondary)
        setOnClickFillInIntent(R.id.widget_item, android.content.Intent())
    }
}
