package cn.ctgu.timetable

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SchoolPortalPolicyTest {
    @Test fun acceptsTheSchoolOrigin() {
        assertTrue(SchoolPortalPolicy.allowsNavigation(SchoolPortalPolicy.HOME))
        assertTrue(SchoolPortalPolicy.allowsNavigation("http://jwxt.ctgu.edu.cn/jwapp/sys/emaphome/portal/index.do"))
        assertTrue(SchoolPortalPolicy.allowsNavigation("https://jwxt.ctgu.edu.cn/jwapp/sys/emaphome/portal/index.do"))
    }

    @Test fun rejectsLookalikeHostsAndUserInfo() {
        listOf(
            "http://jwxt.ctgu.edu.cn.example.com/",
            "http://jwxt.ctgu.edu.cn@example.com/",
            "http://example.com@jwxt.ctgu.edu.cn/",
            "http://example.com/",
            "http://jwxt.ctgu.edu.cn.evil.cn/",
        ).forEach { assertFalse(it, SchoolPortalPolicy.allowsNavigation(it)) }
    }

    @Test fun rejectsNonHttpSchemesAndRelativeUrls() {
        listOf(
            "file:///data/local/file.html",
            "javascript:alert(1)",
            "intent://jwxt.ctgu.edu.cn/",
            "/jwapp/sys/emaphome/portal/index.do",
            "not a URL",
        ).forEach { assertFalse(it, SchoolPortalPolicy.allowsNavigation(it)) }
    }
}
