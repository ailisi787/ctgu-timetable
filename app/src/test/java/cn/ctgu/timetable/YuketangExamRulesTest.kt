package cn.ctgu.timetable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YuketangExamRulesTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    @Test fun examNames() {
        assertTrue(YuketangExamRules.isExamName("26秋概率论与数理统计 I 期中考试"))
        assertTrue(YuketangExamRules.isExamName("《信号与系统》在线测试题"))
        assertTrue(YuketangExamRules.isExamName("低频电子线路测试1(2)"))
        assertFalse(YuketangExamRules.isExamName("毛概 第四章"))
        assertFalse(YuketangExamRules.isExamName("低频电子线路实验4-实验报告(1)"))
    }

    @Test fun upcomingFilter() {
        assertTrue(YuketangExamRules.isUpcomingExam("exam", "期末考试"))
        assertTrue(YuketangExamRules.isUpcomingExam("quiz", "在线测试题"))
        assertFalse(YuketangExamRules.isUpcomingExam("quiz", "实验报告(1)"))
    }

    @Test fun examStatus() {
        assertEquals("已完成", YuketangExamRules.examStatus(true, false, null, null, now))
        assertEquals("已结束", YuketangExamRules.examStatus(false, true, null, null, now))
        assertEquals("已结束", YuketangExamRules.examStatus(false, false, null, now - hour, now))
        assertEquals("未开始", YuketangExamRules.examStatus(false, false, now + hour, now + 2 * hour, now))
        assertEquals("进行中", YuketangExamRules.examStatus(false, false, now - hour, now + hour, now))
    }

    @Test fun upcomingStatus() {
        assertEquals("已完成", YuketangExamRules.statusFor(now - hour, null, now, true))
        assertEquals("未开始", YuketangExamRules.statusFor(now + hour, null, now, false))
        assertEquals("已结束", YuketangExamRules.statusFor(now - 2 * hour, now - hour, now, false))
        assertEquals("进行中", YuketangExamRules.statusFor(now - hour, null, now, false))
        assertEquals("进行中", YuketangExamRules.statusFor(null, now + hour, now, false))
        assertEquals("待定", YuketangExamRules.statusFor(null, null, now, false))
    }
}
