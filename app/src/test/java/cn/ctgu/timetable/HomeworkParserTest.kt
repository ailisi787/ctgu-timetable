package cn.ctgu.timetable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class HomeworkParserTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = LocalDateTime.of(2026, 12, 2, 10, 0).atZone(zone).toInstant().toEpochMilli()

    private fun scraped(vararg texts: String) = texts.map {
        ScrapedHomework(text = it, url = "https://changjiang.yuketang.cn/hw/1", pageTitle = "雨课堂")
    }

    @Test
    fun parsesFullDateAndTime() {
        val items = HomeworkParser.parse(scraped("高等数学 习题 4.2 2026-12-05 23:59"), now)
        assertEquals(1, items.size)
        assertEquals("高等数学 习题 4.2", items[0].title)
        assertEquals(
            LocalDateTime.of(2026, 12, 5, 23, 59).atZone(zone).toInstant().toEpochMilli(),
            items[0].deadlineMillis,
        )
    }

    @Test
    fun parsesMonthDayWithDefaultTime() {
        val items = HomeworkParser.parse(scraped("大学物理 实验报告 12月8日"), now)
        val millis = items.single().deadlineMillis!!
        val dt = java.time.Instant.ofEpochMilli(millis).atZone(zone)
        assertEquals(12, dt.monthValue)
        assertEquals(8, dt.dayOfMonth)
        assertEquals(23, dt.hour)
    }

    @Test
    fun parsesRelativeDays() {
        val items = HomeworkParser.parse(scraped("英语作文 明天 18:00 截止"), now)
        val dt = java.time.Instant.ofEpochMilli(items.single().deadlineMillis!!).atZone(zone)
        assertEquals(3, dt.dayOfMonth)
        assertEquals(18, dt.hour)
    }

    @Test
    fun stripsTrailingDeadlineWord() {
        val items = HomeworkParser.parse(scraped("大学物理 作业 12月8日 23:59 截止"), now)
        assertEquals("大学物理 作业", items.single().title)
    }

    @Test
    fun stripsRelativeDaysSuffix() {
        val items = HomeworkParser.parse(scraped("第六章作业卷 2026-12-14 15:59 截止（11天后）"), now)
        assertEquals("第六章作业卷", items.single().title)
    }

    @Test
    fun autoParseKeepsOnlyHomeworkWithDeadline() {
        val items = HomeworkParser.parseAuto(
            scraped(
                "高等数学 作业 4.2 12月5日 23:59",
                "课程简介 12月8日",
                "大学物理 课后习题 12月9日",
                "没有时间 的作业",
            ),
            now,
        )
        assertEquals(listOf("高等数学 作业 4.2", "大学物理 课后习题"), items.map { it.title })
    }

    @Test
    fun sortsByDeadlineAndFormatsCountdown() {
        val items = HomeworkParser.parse(
            scraped("B 作业 12月9日", "A 作业 12月3日", "无时间作业"),
            now,
        )
        assertEquals(listOf("A 作业", "B 作业", "无时间作业"), items.map { it.title })
        assertEquals("未识别截止时间", HomeworkParser.countdownText(null, now))
        assertTrue(HomeworkParser.countdownText(items[0].deadlineMillis, now).contains("天"))
        assertTrue(
            HomeworkParser.countdownText(
                LocalDateTime.of(2026, 12, 1, 12, 0).atZone(zone).toInstant().toEpochMilli(),
                now,
            ) == "已截止",
        )
    }
}
