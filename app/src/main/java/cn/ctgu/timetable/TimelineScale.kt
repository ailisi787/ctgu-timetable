package cn.ctgu.timetable

import cn.ctgu.timetable.school.CtguProtocol
import cn.ctgu.timetable.school.SchoolCourse
import java.time.LocalTime

// 把真实时间映射成课表的纵向位置：每一节课都占同样高度，
// 课间只留很窄的固定间隙（午休稍宽），这样 12 个小格大小一致。
private const val DAY_START_MINUTES = 8 * 60
private const val NORMAL_GAP_DISPLAY = 3.5f
private const val LONG_GAP_DISPLAY = 16f

private data class TimelineSegment(
    val realStart: Int,
    val realEnd: Int,
    val displayStart: Float,
    val displayLength: Float,
)

private data class TimelineMap(val segments: List<TimelineSegment>, val total: Float)

private val timelineMap: TimelineMap by lazy {
    val segments = mutableListOf<TimelineSegment>()
    var display = 0f
    var previousEnd: Int? = null
    for (section in 1..CtguProtocol.PERIOD_COUNT) {
        val start = CtguProtocol.periodStart(section).toSecondOfDay() / 60 - DAY_START_MINUTES
        val end = CtguProtocol.periodEnd(section).toSecondOfDay() / 60 - DAY_START_MINUTES
        val prev = previousEnd
        if (prev != null && start > prev) {
            val gap = (start - prev).toFloat()
            val gapDisplay = if (gap >= 60f) LONG_GAP_DISPLAY else NORMAL_GAP_DISPLAY
            segments.add(TimelineSegment(prev, start, display, gapDisplay))
            display += gapDisplay
        }
        val length = (end - start).toFloat()
        segments.add(TimelineSegment(start, end, display, length))
        display += length
        previousEnd = end
    }
    val lastEnd = previousEnd ?: 0
    if (lastEnd < 840) {
        segments.add(TimelineSegment(lastEnd, 840, display, NORMAL_GAP_DISPLAY))
        display += NORMAL_GAP_DISPLAY
    }
    TimelineMap(segments, display)
}

internal fun timelineFraction(minutes: Int): Float {
    val map = timelineMap
    val clamped = minutes.coerceIn(0, 840)
    for (segment in map.segments) {
        if (clamped <= segment.realEnd) {
            val realLength = (segment.realEnd - segment.realStart).toFloat().coerceAtLeast(1f)
            val within = ((clamped - segment.realStart) / realLength).coerceIn(0f, 1f)
            return ((segment.displayStart + within * segment.displayLength) / map.total).coerceIn(0f, 1f)
        }
    }
    return 1f
}

internal fun minutesForTimelineFraction(fraction: Float): Int {
    val map = timelineMap
    val display = fraction.coerceIn(0f, 1f) * map.total
    for (segment in map.segments) {
        if (display <= segment.displayStart + segment.displayLength) {
            val within = ((display - segment.displayStart) / segment.displayLength).coerceIn(0f, 1f)
            return (segment.realStart + within * (segment.realEnd - segment.realStart)).toInt().coerceIn(0, 840)
        }
    }
    return 840
}

internal data class PlacedCourse(
    val course: SchoolCourse,
    val column: Int,
    val columnCount: Int,
)

/**
 * Assigns side-by-side columns for overlapping courses on the same day.
 * Non-overlapping courses always receive `column = 0, columnCount = 1` (full column width).
 */
internal fun layoutDayCourses(dayCourses: List<SchoolCourse>): List<PlacedCourse> {
    if (dayCourses.isEmpty()) return emptyList()
    if (dayCourses.size == 1) return listOf(PlacedCourse(dayCourses[0], 0, 1))

    val sorted = dayCourses.sortedWith(
        compareBy<SchoolCourse> { it.start }
            .thenByDescending { it.end }
            .thenBy { it.lessonId }
            .thenBy { it.name },
    )

    val result = ArrayList<PlacedCourse>(sorted.size)
    val cluster = mutableListOf<SchoolCourse>()
    var clusterEnd: LocalTime? = null

    fun flushCluster() {
        if (cluster.isEmpty()) return
        if (cluster.size == 1) {
            result.add(PlacedCourse(cluster[0], 0, 1))
        } else {
            val laneEnds = mutableListOf<LocalTime>()
            val assigned = ArrayList<Pair<SchoolCourse, Int>>(cluster.size)
            for (item in cluster) {
                val lane = laneEnds.indexOfFirst { !it.isAfter(item.start) }
                if (lane >= 0) {
                    laneEnds[lane] = item.end
                    assigned.add(item to lane)
                } else {
                    assigned.add(item to laneEnds.size)
                    laneEnds.add(item.end)
                }
            }
            val totalCols = laneEnds.size
            for ((item, col) in assigned) {
                result.add(PlacedCourse(item, col, totalCols))
            }
        }
        cluster.clear()
        clusterEnd = null
    }

    for (course in sorted) {
        val currentEnd = clusterEnd
        if (currentEnd != null && !course.start.isBefore(currentEnd)) {
            flushCluster()
        }
        cluster.add(course)
        if (clusterEnd == null || course.end.isAfter(clusterEnd)) {
            clusterEnd = course.end
        }
    }
    flushCluster()
    return result
}
