package cn.ctgu.timetable.data

import cn.ctgu.timetable.school.BusinessType
import cn.ctgu.timetable.school.CtguProtocol
import cn.ctgu.timetable.school.SchoolCourse
import cn.ctgu.timetable.school.SemesterDownload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * 回归测试：学期重新校准（开学日整体平移）时，本地修改必须跟着平移，
 * 不能把学校新课表整组删掉，也不能因为本地日期在新学期范围外而让同步失败。
 */
class RecalibrationReproTest {
    private class FakeDao : TimetableDao() {
        private val changes = LinkedHashMap<String, LocalChangeRow>()
        private val snapshots = LinkedHashMap<String, SnapshotRow>()
        private val courses = LinkedHashMap<String, CourseRow>()
        private var current: String? = null

        override fun allChanges(): List<LocalChangeRow> = changes.values.toList()
        override fun clearChanges() { changes.clear() }
        override fun clearCourses() { courses.clear() }
        override fun clearSnapshots() { snapshots.clear() }
        override fun clearMeta() { current = null }
        override fun changes(scope: String): List<LocalChangeRow> = changes.values.filter { it.scope == scope }
        override fun putChanges(rows: List<LocalChangeRow>) { rows.forEach { changes[it.id] = it } }
        override fun removeChange(id: String) { changes.remove(id) }
        override fun snapshotByKey(key: String): SnapshotRow? = snapshots[key]
        override fun snapshots(): List<SnapshotRow> = snapshots.values.sortedByDescending { it.startDate }
        override fun currentKey(): String? = current
        override fun writeCurrent(meta: TimetableMeta) { current = meta.currentKey }
        override fun courses(key: String): List<CourseRow> =
            courses.values.filter { it.snapshotId == key }
                .sortedWith(compareBy({ it.date }, { it.startMinute }))
        override fun deleteSchoolCourses(key: String) { courses.values.removeAll { it.snapshotId == key } }
        override fun insertCourses(rows: List<CourseRow>) {
            rows.forEach { courses["${it.snapshotId}|${it.lessonId}|${it.date}|${it.startMinute}|${it.endMinute}"] = it }
        }
        override fun writeSnapshot(row: SnapshotRow) { snapshots[row.id] = row }
    }

    private val business = BusinessType("ctgu-main", "主修课程")
    private val termId = "2026-2027-1"

    private fun download(start: LocalDate, courses: List<SchoolCourse>): SemesterDownload {
        val semester = CtguProtocol.semesterOf(termId, start)
        return SemesterDownload(business, semester, courses, (1..semester.weekCount).toSet())
    }

    private fun course(date: String, start: String = "08:00", end: String = "09:35") = SchoolCourse(
        "L1", "高等数学", LocalDate.parse(date), LocalTime.parse(start), LocalTime.parse(end),
        listOf("张老师"), listOf("A101"),
    )

    /** 单周课，用户改过第 2 次课；开学日后移一周后，修改应平移到 09-28，其余学校课程保留。 */
    @Test
    fun keepsLocalEditAndSchoolScheduleAfterOneWeekShift() {
        val dao = FakeDao()
        val store = LocalTimetableStore(dao)
        val first = download(
            LocalDate.parse("2026-09-07"),
            listOf(course("2026-09-07"), course("2026-09-21"), course("2026-10-05")),
        )
        store.save("acct", first, 1000L)
        val original = store.load()!!.effectiveCourses.single { it.date.toString() == "2026-09-21" }
        store.edit(first.semester,
            listOf(original.copy(start = LocalTime.parse("10:00"), end = LocalTime.parse("11:35"))), original)

        val shifted = download(
            LocalDate.parse("2026-09-14"),
            listOf(course("2026-09-14"), course("2026-09-28"), course("2026-10-12")),
        )
        val review = store.previewSync("acct", shifted)
        assertNotNull("本地修改必须被识别为同步冲突", review)
        assertEquals(1, review!!.conflicts.size)

        val result = store.resolveSync("acct", review, emptySet(), 2000L)
        val dates = result.effectiveCourses.map { it.date.toString() }
        assertEquals(listOf("2026-09-14", "2026-09-28", "2026-10-12"), dates)
        val edited = result.effectiveCourses.single { it.date.toString() == "2026-09-28" }
        assertEquals(LocalTime.parse("10:00"), edited.start)
        assertEquals(LocalTime.parse("11:35"), edited.end)
    }

    /** 后移两周时，本地修改平移到 09-28，不能因为旧日期在新学期外而让同步失败。 */
    @Test
    fun twoWeekShiftMovesStaleEditIntoNewSemester() {
        val dao = FakeDao()
        val store = LocalTimetableStore(dao)
        val first = download(
            LocalDate.parse("2026-09-07"),
            listOf(course("2026-09-07"), course("2026-09-14"), course("2026-09-21"), course("2026-09-28")),
        )
        store.save("acct", first, 1000L)
        val original = store.load()!!.effectiveCourses.single { it.date.toString() == "2026-09-14" }
        store.edit(first.semester,
            listOf(original.copy(start = LocalTime.parse("10:00"), end = LocalTime.parse("11:35"))), original)

        val shifted = download(
            LocalDate.parse("2026-09-21"),
            listOf(course("2026-09-21"), course("2026-09-28"), course("2026-10-05"), course("2026-10-12")),
        )
        val review = store.previewSync("acct", shifted)!!
        val result = store.resolveSync("acct", review, emptySet(), 2000L)
        val dates = result.effectiveCourses.map { it.date.toString() }
        assertEquals(listOf("2026-09-21", "2026-09-28", "2026-10-05", "2026-10-12"), dates)
        val edited = result.effectiveCourses.single { it.date.toString() == "2026-09-28" }
        assertEquals(LocalTime.parse("10:00"), edited.start)
    }
}
