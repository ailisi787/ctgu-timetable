package cn.ctgu.timetable

import cn.ctgu.timetable.school.SchoolCourse
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class CourseReminderTest {
    private val today = LocalDate.of(2026, 12, 3)

    private fun event(start: String, remind: Boolean = true, manual: Boolean = true,
                      date: LocalDate = today, remindMinutes: Int = 15) =
        SchoolCourse(
            "e1", "取快递", date, LocalTime.parse(start), LocalTime.parse(start).plusMinutes(45),
            emptyList(), emptyList(), "local", "", manual, remind, remindMinutes,
        )

    @Test
    fun firesWithinFifteenMinutesBeforeStart() {
        val course = event("13:00")
        assertFalse(CourseReminders.shouldNotify(course, today, LocalTime.parse("12:44")))
        assertTrue(CourseReminders.shouldNotify(course, today, LocalTime.parse("12:45")))
        assertTrue(CourseReminders.shouldNotify(course, today, LocalTime.parse("12:59")))
        assertFalse(CourseReminders.shouldNotify(course, today, LocalTime.parse("13:00")))
    }

    @Test
    fun respectsCustomLeadMinutes() {
        val course = event("13:00", remindMinutes = 30)
        assertFalse(CourseReminders.shouldNotify(course, today, LocalTime.parse("12:29")))
        assertTrue(CourseReminders.shouldNotify(course, today, LocalTime.parse("12:30")))
        assertTrue(CourseReminders.shouldNotify(course, today, LocalTime.parse("12:59")))
    }

    @Test
    fun ignoresOtherDaysAndNonReminderEvents() {
        assertFalse(CourseReminders.shouldNotify(event("13:00"), today.plusDays(1), LocalTime.parse("12:50")))
        assertFalse(CourseReminders.shouldNotify(event("13:00", remind = false), today, LocalTime.parse("12:50")))
        assertFalse(CourseReminders.shouldNotify(event("13:00", manual = false), today, LocalTime.parse("12:50")))
    }
}
