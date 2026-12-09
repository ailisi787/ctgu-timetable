package cn.ctgu.timetable

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YuketangHomeworkRulesTest {
    private val now = 1_800_000_000_000L
    private val future = now + 60L * 24 * 60 * 60 * 1000
    private val past = now - 1_000

    @Test fun includesFutureHomeworkRegardlessOfThirtyDayWindow() {
        // 截止日期超过 30 天的新作业也要收录
        assertTrue(YuketangHomeworkRules.shouldInclude(5, false, future, now, null))
        assertTrue(YuketangHomeworkRules.shouldInclude(6, false, future, now, null))
    }

    @Test fun excludesExpiredAndPastHomework() {
        assertFalse(YuketangHomeworkRules.shouldInclude(5, true, future, now, null))
        assertFalse(YuketangHomeworkRules.shouldInclude(5, false, past, now, null))
    }

    @Test fun excludesNonHomeworkTypes() {
        for (type in listOf(0L, 7L, 8L, 9L, null)) {
            assertFalse("type=$type", YuketangHomeworkRules.shouldInclude(type, false, future, now, null))
        }
    }

    @Test fun completedStatusIsExcluded() {
        assertFalse(YuketangHomeworkRules.shouldInclude(5, false, future, now, 2))
        assertFalse(YuketangHomeworkRules.shouldInclude(5, false, future, now, 4))
        assertTrue(YuketangHomeworkRules.shouldInclude(5, false, future, now, 0))
        assertTrue(YuketangHomeworkRules.shouldInclude(5, false, future, now, 1))
        assertTrue(YuketangHomeworkRules.shouldInclude(5, false, future, now, null))
    }

    @Test fun statusMapping() {
        assertFalse(YuketangHomeworkRules.isCompleted(null))
        assertFalse(YuketangHomeworkRules.isCompleted(0))
        assertFalse(YuketangHomeworkRules.isCompleted(1))
        assertTrue(YuketangHomeworkRules.isCompleted(2))
        assertTrue(YuketangHomeworkRules.isCompleted(4))
    }
}
