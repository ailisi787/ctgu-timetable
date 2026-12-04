package cn.ctgu.timetable.school

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

open class SchoolFailure(message: String?) : Exception(message)
class SchoolSessionExpired : SchoolFailure("登录已失效，请重新登录教务。")

/**
 * 三峡大学教务（金智 jwapp）的会话只由 Cookie 组成。
 * 应用从不保存学号密码，登录发生在内置网页里，这里只复用浏览器 Cookie。
 */
class CtguSession(val cookie: String, val account: String) {
    override fun toString(): String = "CtguSession(account=$account, cookie=***)"
}

data class BusinessType(val id: String, val name: String)

data class Semester(
    val id: String,
    val label: String,
    val start: LocalDate,
    val end: LocalDate,
    val weekStart: DayOfWeek,
) {
    init {
        require(!end.isBefore(start))
        require(ChronoUnit.DAYS.between(start, end) <= 370)
    }

    private val firstWeek = start.with(TemporalAdjusters.previousOrSame(weekStart))
    val weekCount: Int get() = (ChronoUnit.DAYS.between(firstWeek, end) / 7 + 1).toInt()

    fun weekAt(date: LocalDate): Int? = if (date < start || date > end) null else
        (ChronoUnit.DAYS.between(firstWeek, date) / 7 + 1).toInt()

    fun range(week: Int): DateRange {
        require(week in 1..weekCount)
        val first = firstWeek.plusWeeks((week - 1).toLong())
        return DateRange(maxOf(first, start), minOf(first.plusDays(6), end))
    }
}

data class DateRange(val start: LocalDate, val end: LocalDate)

data class SchoolCourse(
    val lessonId: String,
    val name: String,
    val date: LocalDate,
    val start: LocalTime,
    val end: LocalTime,
    val teachers: List<String>,
    val rooms: List<String>,
    val localId: String? = null,
    val notes: String = "",
    val manual: Boolean = false,
    /** 自己添加的安排是否在课前发本地提醒。 */
    val remind: Boolean = false,
    /** 提前多少分钟提醒（默认 15）。 */
    val remindMinutes: Int = 15,
)

data class WeekPreview(
    val business: BusinessType,
    val semester: Semester,
    val week: Int,
    val courses: List<SchoolCourse>,
)

object CourseRules {
    // 三峡大学每小节 45 分钟，单节课 45 分钟也合法，因此下限放到 40 分钟。
    private val MIN_MINUTES = 40L

    fun validate(courses: List<SchoolCourse>, range: DateRange) {
        val seenKeys = HashSet<String>(courses.size)
        for (course in courses) {
            if (course.date < range.start || course.date > range.end) {
                throw SchoolFailure("课程日期超出所选学期或周次。")
            }
            if (course.name.isBlank()) throw SchoolFailure("请填写名称。")
            // 自己添加的事件（取快递、开会等）不需要教师
            if (!course.manual && (course.teachers.isEmpty() || course.teachers.any { it.isBlank() })) {
                throw SchoolFailure("请填写教师。")
            }
            if (course.end <= course.start) throw SchoolFailure("「${course.name}」的结束时间应晚于开始时间。")
            if (course.start < LocalTime.of(8, 0) || course.end > LocalTime.of(22, 0))
                throw SchoolFailure("${course.date}「${course.name}」超出 08:00—22:00，请调整上课时间。")
            if (ChronoUnit.MINUTES.between(course.start, course.end) < MIN_MINUTES)
                throw SchoolFailure("${course.date}「${course.name}」时长异常，请调整上课时间。")
            // 同一门课同一时间重复出现才是错误；不同课程重叠是允许的（体育保健、重修等）。
            val uniqueKey = "${course.lessonId}|${course.date}|${course.start}|${course.end}"
            if (!seenKeys.add(uniqueKey)) {
                throw SchoolFailure("${course.date}「${course.name}」${course.start}—${course.end} 存在重复安排，请核对。")
            }
        }
    }
}

fun semesterKey(businessId: String, semesterId: String) = "${businessId.length}:$businessId$semesterId"

data class SemesterChoice(val business: BusinessType, val semester: Semester, val saved: Boolean) {
    val key: String get() = semesterKey(business.id, semester.id)
}

data class SemesterCatalog(val currentId: String, val semesters: List<Semester>) {
    val current: Semester get() = semesters.single { it.id == currentId }
}

data class ExamGradeSubItem(
    val type: String,
    val scoreText: String,
    val passed: Boolean,
)

data class CourseGradeItem(
    val lessonId: String,
    val courseName: String,
    val courseCredit: String,
    val courseGp: String,
    val scoreText: String,
    val passed: Boolean,
    val subGrades: List<ExamGradeSubItem>,
)

data class SemesterGradeGroup(
    val semesterId: String,
    val semesterLabel: String,
    val semesterGp: String,
    val semesterCredits: String,
    val lessons: List<CourseGradeItem>,
)

data class GradeReport(
    val totalGp: String,
    val totalCredits: String,
    val semesters: List<SemesterGradeGroup>,
)

data class BuildingItem(
    val id: String,
    val name: String,
    val campusName: String = "",
)

data class CampusItem(
    val id: String,
    val name: String,
    val buildings: List<BuildingItem>,
)

data class ClassroomOccupancy(
    val roomName: String,
    val campusName: String,
    val buildingName: String,
    val floor: String,
    val roomCapacity: String,
    val roomType: String,
    val occupyUnits: List<Boolean>,
)

data class BuildingOccupancyDay(
    val date: String,
    val maxUnit: Int,
    val rooms: List<ClassroomOccupancy>,
)

data class ExamTaskItem(
    val courseName: String,
    val date: String,
    val timeStart: String,
    val timeEnd: String,
    val placeName: String,
    val examTypeName: String,
    val finished: Boolean,
)

/** 三峡大学「空闲教室」查询返回的一间教室（含可用节次）。 */
data class FreeRoom(
    val roomName: String,
    val campusId: String,
    val campusName: String,
    val buildingId: String,
    val buildingName: String,
    val freeSections: List<Int>,
    val freeTimeText: String,
    val capacity: String,
    val type: String,
)
