package cn.ctgu.timetable

import cn.ctgu.timetable.school.SchoolCourse
import java.time.LocalTime

// Minutes since 08:00. Lunch keeps 65% of its usual height; all positions use the same mapping.
internal fun timelineFraction(minutes: Int): Float {
    val compressed = (minutes - 240).coerceIn(0, 120) * 0.35f
    return (minutes - compressed) / (840f - 120f * 0.35f)
}

/** timelineFraction 的逆函数：把点击位置的纵向比例换算成「距 08:00 的分钟数」。 */
internal fun minutesForTimelineFraction(fraction: Float): Int {
    val scaled = fraction.coerceIn(0f, 1f) * (840f - 120f * 0.35f)
    val minutes = when {
        scaled <= 240f -> scaled
        scaled <= 318f -> (scaled - 84f) / 0.65f
        else -> scaled + 42f
    }
    return minutes.toInt().coerceIn(0, 840)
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
