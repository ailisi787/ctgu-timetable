package cn.ctgu.timetable.school

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.StringReader
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * 三峡大学教务（金智 jwapp）数据协议。
 *
 * 与安理版不同，三峡的课表是「周次位串 + 星期 + 节次」的作息模式，
 * 这里负责把它展开成应用内部使用的「某天某时段的一次课」。
 */
object CtguProtocol {
    // 三峡大学作息：1—12 小节（45 分钟一节）。若学校调整作息，改这里即可。
    private val PERIOD_START = intArrayOf(
        0, 8 * 60, 8 * 60 + 50, 9 * 60 + 55, 10 * 60 + 45, 11 * 60 + 35,
        14 * 60 + 20, 15 * 60 + 10, 16 * 60 + 15, 17 * 60 + 5,
        19 * 60, 19 * 60 + 50, 20 * 60 + 40,
    )
    private val PERIOD_END = intArrayOf(
        0, 8 * 60 + 45, 9 * 60 + 35, 10 * 60 + 40, 11 * 60 + 30, 12 * 60 + 20,
        15 * 60 + 5, 15 * 60 + 55, 17 * 60, 17 * 60 + 50,
        19 * 60 + 45, 20 * 60 + 35, 21 * 60 + 25,
    )
    const val PERIOD_COUNT: Int = 12

    fun periodStart(section: Int): LocalTime {
        val index = section.coerceIn(1, PERIOD_COUNT)
        return minutesToTime(PERIOD_START[index])
    }

    /** 这个时刻正好是第几节的开始时间（不是则返回 null）。 */
    fun sectionFor(start: LocalTime): Int? = (1..12).firstOrNull { periodStart(it) == start }

    /** 点击课表空白处时，把这个时刻归到最近的一节课（落在课间则用下一节）。 */
    fun periodFor(time: LocalTime): Pair<LocalTime, LocalTime> {
        for (section in 1..12) {
            val start = periodStart(section)
            val end = periodEnd(section)
            if (!time.isBefore(start) && time.isBefore(end)) return start to end
            if (time.isBefore(start)) return start to end
        }
        return periodStart(12) to periodEnd(12)
    }

    fun periodEnd(section: Int): LocalTime {
        val index = section.coerceIn(1, PERIOD_COUNT)
        return minutesToTime(PERIOD_END[index])
    }

    private fun minutesToTime(minutes: Int): LocalTime =
        LocalTime.of(minutes / 60, minutes % 60)

    // ---------------------------------------------------------------- 学期

    fun termLabel(xnxqdm: String): String {
        val parts = xnxqdm.split("-")
        if (parts.size < 3) return xnxqdm
        val term = parts[2]
        val season = if (term == "1") "秋季" else "春季"
        return "${parts[0]}-${parts[1]} 学年 · 第 $term 学期（$season）"
    }

    /** 用来在没有校历接口时给出一个合理的默认开学日：秋季 9 月第一个周一，春季 2 月第三个周一。 */
    fun defaultTermStart(xnxqdm: String): LocalDate {
        val parts = xnxqdm.split("-")
        val year = parts.getOrNull(0)?.toIntOrNull() ?: LocalDate.now().year
        val term = parts.getOrNull(2) ?: "1"
        return if (term == "1") {
            LocalDate.of(year, 9, 1).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY))
        } else {
            LocalDate.of(year + 1, 2, 20).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY))
        }
    }

    fun semesterOf(xnxqdm: String, startMonday: LocalDate, weekCount: Int = 20): Semester {
        val start = startMonday.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        return Semester(
            id = xnxqdm,
            label = termLabel(xnxqdm),
            start = start,
            end = start.plusWeeks((weekCount - 1).toLong()).plusDays(6),
            weekStart = DayOfWeek.MONDAY,
        )
    }

    // ---------------------------------------------------------------- 课表

    fun timetable(root: JsonElement, semester: Semester): List<SchoolCourse> {
        val rows = rowsOf(root, "cxxszhxqkb")
        val courses = rows.flatMap { expandRow(it, semester) }
        CourseRules.validate(courses, DateRange(semester.start, semester.end))
        return courses.sortedWith(compareBy({ it.date }, { it.start }))
    }

    /** 学校 SKZC 位串可能比默认 20 周长，同步时需要按实际最大周次扩展学期。 */
    fun maxWeek(vararg roots: JsonElement): Int {
        var max = 0
        roots.forEach { root ->
            rowsOf(root, "cxxszhxqkb").forEach { row ->
                parseWeeks(optionalString(row, "SKZC")).maxOrNull()?.let { if (it > max) max = it }
            }
            rowsOf(root, "xsdkkc").forEach { row ->
                parseWeeks(optionalString(row, "SKZC")).maxOrNull()?.let { if (it > max) max = it }
                parseWeeks(optionalString(row, "XSKZC")).maxOrNull()?.let { if (it > max) max = it }
            }
        }
        return max
    }

    fun applyChanges(courses: List<SchoolCourse>, root: JsonElement, semester: Semester): List<SchoolCourse> {
        val rows = rowsOf(root, "xsdkkc")
        if (rows.isEmpty()) return courses

        // 先按「课程 + 星期 + 节次」分组，便于按 KBID 精确移除周次。
        val working = courses.toMutableList()
        for (change in rows) {
            val kbId = optionalString(change, "KBID")
            val day = optionalInt(change, "SKXQ") ?: continue
            val ks = optionalInt(change, "KSJC") ?: continue
            val js = optionalInt(change, "JSJC") ?: continue
            val weeks = parseWeeks(optionalString(change, "SKZC"))
            if (kbId.isBlank() || weeks.isEmpty()) continue

            val matchIndexes = working.indices.filter { i ->
                val c = working[i]
                c.lessonId == kbId && c.date.dayOfWeek.value == day &&
                    c.start == periodStart(ks) && c.end == periodEnd(js)
            }
            // 仅移除被调整周次内的那些周
            val removed = working.filterIndexed { i, c ->
                i in matchIndexes && weekOf(c, semester) in weeks
            }.toSet()
            working.removeAll(removed)

            val type = optionalString(change, "TKLXDM")
            val newWeeks = parseWeeks(optionalString(change, "XSKZC"))
            val newDay = optionalInt(change, "XSKXQ")
            val newKs = optionalInt(change, "XKSJC")
            val newJs = optionalInt(change, "XJSJC")
            if ((type == "01" || type == "03" || type.isBlank()) &&
                newWeeks.isNotEmpty() && newDay != null && newKs != null && newJs != null
            ) {
                val name = optionalString(change, "KCM").ifBlank {
                    working.firstOrNull { it.lessonId == kbId }?.name ?: "调课"
                }
                val teacher = optionalString(change, "XSKJS").ifBlank {
                    optionalString(change, "YSKJS")
                }.split('/').map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("待定教师") }
                val room = optionalString(change, "XJASMC").ifBlank { optionalString(change, "JASMC") }
                newWeeks.forEach { week ->
                    working.add(
                        SchoolCourse(
                            lessonId = kbId,
                            name = name,
                            date = dateOfWeek(semester, week, newDay),
                            start = periodStart(newKs),
                            end = periodEnd(newJs),
                            teachers = teacher,
                            rooms = if (room.isBlank()) emptyList() else listOf(room),
                        )
                    )
                }
            }
        }
        CourseRules.validate(working, DateRange(semester.start, semester.end))
        return working.sortedWith(compareBy({ it.date }, { it.start }))
    }

    private fun expandRow(row: JsonObject, semester: Semester): List<SchoolCourse> {
        val name = optionalString(row, "KCM")
        val day = optionalInt(row, "SKXQ")
        val ks = optionalInt(row, "KSJC")
        val js = optionalInt(row, "JSJC")
        val weeks = parseWeeks(optionalString(row, "SKZC"))
        if (name.isBlank() || day == null || ks == null || js == null || weeks.isEmpty()) return emptyList()
        if (day !in 1..7 || ks !in 1..PERIOD_COUNT || js !in ks..PERIOD_COUNT) return emptyList()

        val kbId = optionalString(row, "KBID").ifBlank { "$name|$day|$ks|$js" }
        val teachers = optionalString(row, "SKJS")
            .split('/', ',', '，', '、').map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { listOf("待定教师") }
        val room = optionalString(row, "JASMC").ifBlank { optionalString(row, "JXDD") }
        return weeks.map { week ->
            SchoolCourse(
                lessonId = kbId,
                name = name,
                date = dateOfWeek(semester, week, day),
                start = periodStart(ks),
                end = periodEnd(js),
                teachers = teachers,
                rooms = if (room.isBlank()) emptyList() else listOf(room),
            )
        }
    }

    private fun weekOf(course: SchoolCourse, semester: Semester): Int =
        semester.weekAt(course.date) ?: 0

    private fun dateOfWeek(semester: Semester, week: Int, day: Int): LocalDate =
        semester.start.plusWeeks((week - 1).toLong()).plusDays((day - 1).toLong())

    fun parseWeeks(raw: String): List<Int> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyList()
        // 位串形式：第 i 位为 1 表示第 i+1 周有课
        if (text.length >= 10 && text.all { it == '0' || it == '1' }) {
            return text.indices.filter { text[it] == '1' }.map { it + 1 }
        }
        // 兼容 "1-8,10-16" / "1,3,5" 之类写法
        val weeks = sortedSetOf<Int>()
        text.split(',', '，').forEach { part ->
            val piece = part.trim().removeSuffix("周")
            if (piece.isEmpty()) return@forEach
            val range = piece.split('-', '—')
            if (range.size == 2) {
                val a = range[0].trim().toIntOrNull()
                val b = range[1].trim().toIntOrNull()
                if (a != null && b != null && a <= b && b <= 60) {
                    for (w in a..b) weeks.add(w)
                }
            } else {
                piece.toIntOrNull()?.let { if (it in 1..60) weeks.add(it) }
            }
        }
        return weeks.toList()
    }

    // ---------------------------------------------------------------- 成绩

    fun grades(root: JsonElement, labelMap: Map<String, String> = emptyMap()): GradeReport {
        val rows = rowsOf(root, "xscjcx")
        if (rows.isEmpty()) return GradeReport("—", "—", emptyList())

        data class Entry(
            val semesterId: String,
            val label: String,
            val item: CourseGradeItem,
            val credit: Double?,
            val gp: Double?,
        )

        val entries = rows.mapNotNull { row ->
            val name = optionalString(row, "KCM").ifBlank { optionalString(row, "KCMC") }
            if (name.isBlank()) return@mapNotNull null
            val semesterCode = optionalString(row, "XNXQDM")
            val semesterLabel = optionalString(row, "XNXQDM_DISPLAY").ifBlank {
                labelMap[semesterCode] ?: semesterCode.ifBlank { "全部成绩" }
            }
            val creditText = optionalString(row, "XF")
            val gpText = optionalString(row, "XFJD").ifBlank { optionalString(row, "JD") }
            val score = optionalString(row, "XSZCJMC").ifBlank {
                optionalString(row, "ZCJ").ifBlank { optionalString(row, "CJ") }
            }.ifBlank { "—" }
            val sub = buildList {
                val regular = optionalString(row, "PSCJ")
                if (regular.isNotBlank()) add(ExamGradeSubItem("平时", regular, true))
                val final = optionalString(row, "QMCJ")
                if (final.isNotBlank()) add(ExamGradeSubItem("期末", final, true))
            }
            Entry(
                semesterId = semesterCode.ifBlank { semesterLabel },
                label = semesterLabel,
                item = CourseGradeItem(
                    lessonId = optionalString(row, "KCH").ifBlank { name },
                    courseName = name,
                    courseCredit = creditText.ifBlank { "—" },
                    courseGp = gpText.ifBlank { "—" },
                    scoreText = score,
                    passed = optionalString(row, "SFJG_DISPLAY") != "否" &&
                        (score.toDoubleOrNull()?.let { it >= 60 } ?: true),
                    subGrades = sub,
                ),
                credit = creditText.toDoubleOrNull(),
                gp = gpText.toDoubleOrNull(),
            )
        }

        val groups = LinkedHashMap<String, MutableList<Entry>>()
        entries.forEach { groups.getOrPut(it.semesterId) { mutableListOf() }.add(it) }

        val semesterGroups = groups.entries
            .sortedByDescending { it.key }
            .map { (id, list) ->
                val credits = list.sumOf { it.credit ?: 0.0 }
                // 只有既带学分又带绩点的课程参与 GPA 计算（合格/不合格等不计入）
                val graded = list.filter { it.credit != null && it.gp != null }
                val gpaCredits = graded.sumOf { it.credit!! }
                val weighted = graded.sumOf { it.credit!! * it.gp!! }
                SemesterGradeGroup(
                    semesterId = id,
                    semesterLabel = list.first().label,
                    // 全部课程绩点为 0（全部不及格）时加权和也是 0，仍应显示 0.00
                    semesterGp = if (gpaCredits > 0) "%.2f".format(weighted / gpaCredits) else "—",
                    semesterCredits = if (credits > 0) "%.1f".format(credits) else "—",
                    lessons = list.map { it.item },
                )
            }

        val totalCredits = entries.sumOf { it.credit ?: 0.0 }
        val gradedEntries = entries.filter { it.credit != null && it.gp != null }
        val gpaCredits = gradedEntries.sumOf { it.credit!! }
        val totalWeighted = gradedEntries.sumOf { it.credit!! * it.gp!! }
        return GradeReport(
            totalGp = if (gpaCredits > 0) "%.2f".format(totalWeighted / gpaCredits) else "—",
            totalCredits = if (totalCredits > 0) "%.1f".format(totalCredits) else "—",
            semesters = semesterGroups,
        )
    }

    // ---------------------------------------------------------------- 考试

    fun exams(root: JsonElement): List<ExamTaskItem> {
        val rows = rowsOf(root, "wdksap").ifEmpty { rowsOf(root, "ksxx") }
        return rows.mapNotNull { row ->
            val name = optionalString(row, "KCM").ifBlank { optionalString(row, "KCMC") }
            val summary = optionalString(row, "KSSJMS")
            val date = normalizeDate(optionalString(row, "KSRQ").ifBlank { summary })
            if (name.isBlank() && date.isBlank()) return@mapNotNull null
            val times = Regex("(\\d{1,2}:\\d{2})\\s*[-—~]\\s*(\\d{1,2}:\\d{2})").find(summary)
            val seat = optionalString(row, "ZWH")
            val place = optionalString(row, "JASMC").ifBlank { optionalString(row, "JXLDM_DISPLAY") }
                .ifBlank { optionalString(row, "KSDD") }.ifBlank { "待定考场" }
            ExamTaskItem(
                courseName = name.ifBlank { "未命名考试" },
                date = date,
                timeStart = times?.groupValues?.get(1) ?: optionalString(row, "KSSJ").take(5),
                timeEnd = times?.groupValues?.get(2) ?: "",
                placeName = if (seat.isBlank()) place else "$place · 座位 $seat",
                examTypeName = optionalString(row, "KSMC").ifBlank {
                    optionalString(row, "KSLXDM_DISPLAY")
                }.ifBlank { "考试" }.replace(
                    // 去掉“2026-2027学年秋季学期 ”这类前缀，只留“期末考试”
                    Regex("^\\d{4}-\\d{4}学年[^\\s]*学期\\s*"),
                    "",
                ).ifBlank { "考试" },
                finished = false,
            )
        }.sortedWith(compareBy({ it.date }, { it.timeStart }))
    }

    // ---------------------------------------------------------------- 空闲教室

    fun freeRooms(root: JsonElement): List<FreeRoom> {
        val rows = rowsOf(root, "cxkxjs")
        return rows.mapNotNull { row ->
            val name = optionalString(row, "JASMC")
            if (name.isBlank()) return@mapNotNull null
            val sections = sectionsFromTimes(optionalString(row, "KXSJ"))
                .ifEmpty { sectionsFromLabel(optionalString(row, "KXJC")) }
            FreeRoom(
                roomName = name,
                campusId = optionalString(row, "XXXQDM").ifBlank { optionalString(row, "XXXQDM_DISPLAY") },
                campusName = optionalString(row, "XXXQDM_DISPLAY").ifBlank { "校区" },
                buildingId = optionalString(row, "JXLDM").ifBlank { optionalString(row, "JXLDM_DISPLAY") },
                buildingName = optionalString(row, "JXLDM_DISPLAY").ifBlank { "教学楼" },
                freeSections = sections,
                freeTimeText = optionalString(row, "KXJC"),
                capacity = optionalString(row, "SKZWS").ifBlank { optionalString(row, "KSZWS") },
                type = optionalString(row, "JASLXDM_DISPLAY"),
            )
        }.sortedWith(compareBy({ it.campusName }, { it.buildingName }, { it.roomName }))
    }

    private fun sectionsFromTimes(raw: String): List<Int> {
        if (raw.isBlank()) return emptyList()
        val result = sortedSetOf<Int>()
        raw.split(',').forEach { piece ->
            val start = piece.trim().substringBefore('-').trim()
            if (start.isEmpty()) return@forEach
            for (section in 1..PERIOD_COUNT) {
                if (minutesToTime(PERIOD_START[section]).toString() == start) result.add(section)
            }
        }
        return result.toList()
    }

    private fun sectionsFromLabel(raw: String): List<Int> {
        if (raw.isBlank()) return emptyList()
        val text = raw.removeSuffix("节")
        val result = sortedSetOf<Int>()
        text.split(',').forEach { part ->
            val piece = part.trim()
            val range = piece.split('-')
            if (range.size == 2) {
                val a = range[0].trim().toIntOrNull()
                val b = range[1].trim().toIntOrNull()
                if (a != null && b != null && a <= b) {
                    for (i in a..b) if (i in 1..PERIOD_COUNT) result.add(i)
                }
            } else {
                piece.toIntOrNull()?.let { if (it in 1..PERIOD_COUNT) result.add(it) }
            }
        }
        return result.toList()
    }

    private fun normalizeDate(raw: String): String {
        val digits = raw.filter { it.isDigit() || it == '-' || it == '/' }
        return when {
            digits.length >= 10 -> digits.take(10).replace('/', '-')
            digits.length == 8 -> "${digits.take(4)}-${digits.substring(4, 6)}-${digits.substring(6, 8)}"
            else -> raw
        }
    }

    // ---------------------------------------------------------------- JSON 工具

    private fun rowsOf(root: JsonElement, key: String): List<JsonObject> {
        val datas = root.takeIf { it.isJsonObject }?.asJsonObject?.get("datas") ?: return emptyList()
        val node = when {
            datas.isJsonObject && datas.asJsonObject.has(key) -> datas.asJsonObject.get(key)
            datas.isJsonArray -> datas
            else -> return emptyList()
        }
        val rows = when {
            node.isJsonObject && node.asJsonObject.has("rows") -> node.asJsonObject.get("rows")
            node.isJsonArray -> node
            else -> return emptyList()
        }
        if (!rows.isJsonArray) return emptyList()
        return rows.asJsonArray.mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
    }

    fun optionalString(obj: JsonObject, key: String): String {
        val value = obj.get(key) ?: return ""
        if (value.isJsonNull || !value.isJsonPrimitive) return ""
        return value.asString.trim()
    }

    fun optionalInt(obj: JsonObject, key: String): Int? {
        val value = obj.get(key) ?: return null
        if (value.isJsonNull || !value.isJsonPrimitive) return null
        return value.asString.trim().toIntOrNull()
    }

    fun parseBoolLoose(raw: JsonElement?, defaultValue: Boolean): Boolean {
        if (raw == null || raw.isJsonNull || !raw.isJsonPrimitive) return defaultValue
        val prim = raw.asJsonPrimitive
        if (prim.isBoolean) return prim.asBoolean
        if (prim.isNumber) return prim.asInt != 0
        return when (prim.asString.trim().lowercase(Locale.ROOT)) {
            "true", "1" -> true
            "false", "0" -> false
            else -> defaultValue
        }
    }

    fun strictJson(text: String): JsonElement = JsonReader(StringReader(text)).use { reader ->
        reader.strictness = Strictness.STRICT
        val value = JsonParser.parseReader(reader)
        require(reader.peek() == JsonToken.END_DOCUMENT)
        value
    }

    fun <T> parseSafely(block: () -> T): T = try {
        block()
    } catch (e: SchoolFailure) {
        throw e
    } catch (_: RuntimeException) {
        throw SchoolFailure("学校提供的数据暂时无法读取，请稍后重试。")
    }
}
