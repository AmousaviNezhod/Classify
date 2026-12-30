package com.example

import com.example.domain.calendar.EducationalWeekConfig
import com.example.domain.calendar.PersianCalendarHelper
import com.example.domain.model.ScheduleClass
import com.example.widget.Phase
import com.example.widget.sessionsForDay
import org.junit.Assert.*
import org.junit.Test

class DailyWidgetTest {
    private val saturday = PersianCalendarHelper.gregorianToJdn(2025, 10, 18)
    private val first = ScheduleClass(courseName = "مدار", dayOfWeek = "شنبه",
        startTime = "08:00", endTime = "10:00", classroom = "۳۰۱")
    private val second = first.copy(courseName = "فیزیک", startTime = "11:30", endTime = "13:00")
    private val classes = listOf(second, first)
    private fun phases(time: String) = sessionsForDay(classes, saturday, 2, saturday, time).map { it.phase }

    @Test fun chronologicalOrderAndExactBoundaries() {
        assertEquals(listOf(Phase.NEXT, Phase.OTHER), phases("07:59"))
        assertEquals(listOf(Phase.LIVE, Phase.NEXT), phases("08:00"))
        assertEquals(listOf(Phase.PAST, Phase.NEXT), phases("10:00"))
        assertEquals(listOf(Phase.PAST, Phase.LIVE), phases("11:30"))
        assertEquals(listOf(Phase.PAST, Phase.PAST), phases("13:00"))
    }

    @Test fun browsingDoesNotReportLiveOrNextForAnotherDate() {
        assertTrue(sessionsForDay(classes, saturday + 1, 2, saturday, "09:00").isEmpty())
        val future = sessionsForDay(classes, saturday + 7, 3, saturday, "09:00")
        assertEquals(listOf(first, second), future.map { it.course })
        assertTrue(future.all { it.phase == Phase.OTHER })
    }

    @Test fun sameCourseCanHaveDifferentRoomsOnAlternatingWeeks() {
        val config = EducationalWeekConfig(saturday, 2)
        val sessions = listOf(first.copy(parity = "زوج"), first.copy(parity = "فرد", classroom = "آزمایشگاه"))
        fun room(date: Long) = sessionsForDay(sessions, date, config.getWeekForDate(date),
            saturday, "08:30").single().course.classroom
        assertEquals("۳۰۱", room(saturday))
        assertEquals("آزمایشگاه", room(saturday + 7))
        assertEquals("۳۰۱", room(saturday + 14))
    }
}
