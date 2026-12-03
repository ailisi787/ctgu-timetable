package cn.ctgu.timetable

import cn.ctgu.timetable.school.CtguProtocol
import cn.ctgu.timetable.school.SchoolCourse
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.*
import org.junit.Test

class TimelineScaleTest {
    @Test fun endpointsAndUniformPeriodCells() {
        assertEquals(0f, timelineFraction(0), 0.00001f)
        assertEquals(1f, timelineFraction(840), 0.00001f)
        val heights = (1..CtguProtocol.PERIOD_COUNT).map { section ->
            val start = CtguProtocol.periodStart(section).toSecondOfDay() / 60 - 480
            val end = CtguProtocol.periodEnd(section).toSecondOfDay() / 60 - 480
            timelineFraction(end) - timelineFraction(start)
        }
        // 每一节课在视觉上一样高
        heights.forEach { assertEquals(heights[0], it, 0.00001f) }
        assertTrue(heights[0] > 0.03f)
    }

    @Test fun everyMinuteRemainsVisibleAndOrdered() {
        for (minute in 0 until 840) assertTrue(timelineFraction(minute + 1) > timelineFraction(minute))
    }

    @Test fun inverseMappingRoundTrips() {
        for (minute in 0..840 step 5) {
            val roundTrip = minutesForTimelineFraction(timelineFraction(minute))
            assertTrue("minute=$minute roundTrip=$roundTrip", kotlin.math.abs(roundTrip - minute) <= 2)
        }
    }

    @Test fun nonOverlappingCoursesStayFullWidthAndOverlappingCoursesSplitSideBySide() {
        val date = LocalDate.parse("2026-10-15")
        val morning = SchoolCourse("c1", "高等数学", date, LocalTime.of(8, 0), LocalTime.of(9, 40), listOf("张"), emptyList())
        val pe = SchoolCourse("c2", "体育保健（3）", date, LocalTime.of(19, 20), LocalTime.of(21, 55), listOf("李"), emptyList())
        val analog = SchoolCourse("c3", "模拟电子技术", date, LocalTime.of(19, 20), LocalTime.of(21, 0), listOf("王"), emptyList())

        val placed = layoutDayCourses(listOf(morning, pe, analog)).associateBy { it.course.lessonId }
        assertEquals(0, placed.getValue("c1").column)
        assertEquals(1, placed.getValue("c1").columnCount)
        assertEquals(2, placed.getValue("c2").columnCount)
        assertEquals(2, placed.getValue("c3").columnCount)
        assertNotEquals(placed.getValue("c2").column, placed.getValue("c3").column)
    }
}
