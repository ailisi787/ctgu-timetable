package cn.ctgu.timetable.school

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class CtguProtocolTest {
    private val term = CtguProtocol.semesterOf("2025-2026-1", LocalDate.parse("2025-09-01"))

    private fun timetable(vararg rows: String) = CtguProtocol.strictJson(
        """{"code":"0","datas":{"cxxszhxqkb":{"rows":[${rows.joinToString(",")}]}}}"""
    )

    private fun changes(vararg rows: String) = CtguProtocol.strictJson(
        """{"code":"0","datas":{"xsdkkc":{"rows":[${rows.joinToString(",")}]}}}"""
    )

    private fun row(
        name: String = "高等数学",
        day: Int = 1,
        ks: Int = 1,
        js: Int = 2,
        weeks: String = "11110000000000000000",
        room: String = "J1-101",
        teacher: String = "张老师",
        kbId: String = "K1",
    ) = """{"KCM":"$name","SKXQ":$day,"KSJC":$ks,"JSJC":$js,"SKZC":"$weeks","JASMC":"$room","SKJS":"$teacher","KBID":"$kbId"}"""

    @Test
    fun weekBitstringExpandsToDatedOccurrences() {
        val courses = CtguProtocol.timetable(timetable(row()), term)
        assertEquals(4, courses.size)
        assertEquals(
            listOf("2025-09-01", "2025-09-08", "2025-09-15", "2025-09-22"),
            courses.map { it.date.toString() },
        )
        assertEquals(8 * 60, courses.first().start.toSecondOfDay() / 60)
        assertEquals(9 * 60 + 35, courses.first().end.toSecondOfDay() / 60)
        assertTrue(courses.all { it.name == "高等数学" && it.rooms == listOf("J1-101") })
    }

    @Test
    fun rangeNotationWeeksAreAccepted() {
        assertEquals(listOf(1, 2, 3, 8, 9), CtguProtocol.parseWeeks("1-3,8-9"))
        assertEquals(listOf(2), CtguProtocol.parseWeeks("2周"))
    }

    @Test
    fun timeChangeMovesTheAffectedWeekOnly() {
        val base = CtguProtocol.timetable(timetable(row(weeks = "11000000000000000000")), term)
        val moved = CtguProtocol.applyChanges(
            base,
            changes(
                """{"KBID":"K1","TKLXDM":"01","SKXQ":1,"KSJC":1,"JSJC":2,"SKZC":"10000000000000000000",""" +
                    """"XSKZC":"01000000000000000000","XSKXQ":3,"XKSJC":3,"XJSJC":4,"XJASMC":"J2-202","XSKJS":"李老师"}"""
            ),
            term,
        )
        assertEquals(2, moved.size)
        assertTrue(moved.none { it.date == LocalDate.parse("2025-09-01") })
        val movedCourse = moved.first { it.date == LocalDate.parse("2025-09-10") }
        assertEquals("J2-202", movedCourse.rooms.single())
        assertEquals(9 * 60 + 55, movedCourse.start.toSecondOfDay() / 60)
    }

    @Test
    fun rowsOutsideTermAreRejected() {
        val invalid = row(weeks = "0".repeat(20) + "1")
        assertThrows(SchoolFailure::class.java) { CtguProtocol.timetable(timetable(invalid), term) }
    }

    @Test
    fun termHelpersMatchCalendar() {
        assertEquals(2025, term.start.year)
        assertEquals(20, term.weekCount)
        assertEquals(1, term.weekAt(LocalDate.parse("2025-09-01")))
        assertEquals(3, term.weekAt(LocalDate.parse("2025-09-15")))
        assertEquals(LocalDate.parse("2025-09-15"), term.range(3).start)
    }

    @Test
    fun gradesAreGroupedAndWeighted() {
        val root = CtguProtocol.strictJson(
            """{"code":"0","datas":{"xscjcx":{"rows":[
                {"KCM":"高等数学","XF":5,"XFJD":4.0,"XSZCJMC":"90","XNXQDM":"2025-2026-1","XNXQDM_DISPLAY":"2025-2026学年秋季学期","SFJG_DISPLAY":"是"},
                {"KCM":"大学物理","XF":3,"XFJD":2.5,"XSZCJMC":"70","XNXQDM":"2025-2026-1","XNXQDM_DISPLAY":"2025-2026学年秋季学期","SFJG_DISPLAY":"是"}
            ]}}}"""
        )
        val report = CtguProtocol.grades(root)
        assertEquals("3.44", report.totalGp)
        assertEquals("8.0", report.totalCredits)
        assertEquals(1, report.semesters.size)
        assertEquals("2025-2026学年秋季学期", report.semesters.single().semesterLabel)
        assertEquals(2, report.semesters.single().lessons.size)
        assertEquals("90", report.semesters.single().lessons.first().scoreText)
    }

    @Test
    fun examsComeFromWdksapRows() {
        val root = CtguProtocol.strictJson(
            """{"code":"0","datas":{"wdksap":{"rows":[
                {"KCM":"复变函数与积分变换II","KSRQ":"2026-12-11 00:00:00",
                 "KSSJMS":"2026-12-11 19:00-20:50(星期五)","JASMC":"J-3419","KSMC":"期末考试","ZWH":"25"}
            ]}}}"""
        )
        val exams = CtguProtocol.exams(root)
        assertEquals(1, exams.size)
        val exam = exams.single()
        assertEquals("复变函数与积分变换II", exam.courseName)
        assertEquals("2026-12-11", exam.date)
        assertEquals("19:00", exam.timeStart)
        assertEquals("20:50", exam.timeEnd)
        assertTrue(exam.placeName.contains("J-3419"))
        assertTrue(exam.placeName.contains("25"))
    }

    @Test
    fun freeRoomsMapTimeStringsToSections() {
        val root = CtguProtocol.strictJson(
            """{"code":"0","datas":{"cxkxjs":{"rows":[
                {"JASMC":"B1-107","XXXQDM":"01","XXXQDM_DISPLAY":"主校区","JXLDM":"B1",
                 "JXLDM_DISPLAY":"水电楼B1","JASLXDM_DISPLAY":"实验室","KXJC":"1-2节",
                 "KXSJ":"08:00-08:45,08:50-09:35","SKZWS":20}
            ]}}}"""
        )
        val rooms = CtguProtocol.freeRooms(root)
        assertEquals(1, rooms.size)
        assertEquals(listOf(1, 2), rooms.single().freeSections)
        assertEquals("主校区", rooms.single().campusName)
    }

    @Test
    fun sessionExpiryHtmlIsDetectable() {
        // 传输层把登录页 HTML 当作会话失效，这里只验证协议解析对非 JSON 的防御
        assertThrows(SchoolFailure::class.java) {
            CtguProtocol.parseSafely { CtguProtocol.strictJson("<html>login</html>") }
        }
    }

    @Test
    fun roomMatrixUnwrapsSessionExpiredFromWorkerThreads() {
        val transport = SchoolTransport { _, body ->
            if (body.contains("KSJC=")) throw SchoolSessionExpired()
            CtguProtocol.strictJson(
                """{"code":"0","datas":{"cxkxjs":{"rows":[
                    {"JASMC":"B1-107","XXXQDM":"01","XXXQDM_DISPLAY":"主校区","JXLDM":"B1","JXLDM_DISPLAY":"水电楼B1"}
                ]}}}"""
            )
        }
        val api = SchoolApi(CtguSession("JSESSIONID=1", "test"), transport)
        assertThrows(SchoolSessionExpired::class.java) {
            api.roomMatrix("2026-12-12", "01", "B1")
        }
    }

    @Test
    fun roomMatrixUnwrapsSecurityFailureFromWorkerThreads() {
        val transport = SchoolTransport { _, body ->
            if (body.contains("KSJC=3")) throw SchoolFailure("学校安全校验未通过（HTTP 403）")
            CtguProtocol.strictJson(
                """{"code":"0","datas":{"cxkxjs":{"rows":[
                    {"JASMC":"B1-107","XXXQDM":"01","XXXQDM_DISPLAY":"主校区","JXLDM":"B1","JXLDM_DISPLAY":"水电楼B1"}
                ]}}}"""
            )
        }
        val api = SchoolApi(CtguSession("JSESSIONID=1", "test"), transport)
        val err = assertThrows(SchoolFailure::class.java) {
            api.roomMatrix("2026-12-12", "01", "B1")
        }
        assertTrue(err.message!!.contains("403"))
    }
}
