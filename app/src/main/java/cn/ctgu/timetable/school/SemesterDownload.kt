package cn.ctgu.timetable.school

data class SemesterDownload(
    val business: BusinessType,
    val semester: Semester,
    val courses: List<SchoolCourse>,
    val completedWeeks: Set<Int>,
) {
    fun validate() {
        if (completedWeeks != (1..semester.weekCount).toSet()) {
            throw SchoolFailure("课表数据不完整，原有课表已保留，请重新同步。")
        }
        CourseRules.validate(courses, DateRange(semester.start, semester.end))
    }
}

/** One linearization point for logout and persistence; never hold the lock across network requests. */
class SessionEpoch {
    @Volatile private var value = 0L
    fun current(): Long = value
    @Synchronized fun invalidate(): Long = ++value
    fun check(ticket: Long) {
        if (ticket != value) throw SchoolFailure("操作已取消。")
    }
    @Synchronized fun <T> commit(ticket: Long, action: () -> T): T {
        check(ticket)
        return action()
    }
}

internal object SyncTiming {
    const val WEEK = 7L * 24 * 60 * 60 * 1000
    const val RETRY = 6L * 60 * 60 * 1000
    fun delay(successfulAt: Long, now: Long): Long = (successfulAt + WEEK - now).coerceAtLeast(0)
    fun automaticDelay(successfulAt: Long, lastAttempt: Long, now: Long): Long =
        maxOf(delay(successfulAt, now), if (lastAttempt == 0L) 0L else (lastAttempt + RETRY - now).coerceAtLeast(0))
    fun due(successfulAt: Long, lastAttempt: Long, now: Long): Boolean =
        automaticDelay(successfulAt, lastAttempt, now) == 0L
}
