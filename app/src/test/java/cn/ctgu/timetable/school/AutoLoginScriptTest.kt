package cn.ctgu.timetable.school

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoLoginScriptTest {
    @Test fun escapesQuotesBackslashesAndNewlines() {
        val literal = jsStringLiteral("a\"b\\c\nd")
        assertTrue(literal.startsWith("\""))
        assertTrue(literal.contains("a\\\"b"))
        assertTrue(literal.contains("\\\\c"))
        assertTrue(literal.contains("\\nd"))
        assertFalse(literal.contains("\n"))
    }

    @Test fun scriptContainsEscapedCredentialsAndSelectors() {
        val script = buildAutoFillScript("202500000000", "p@ss\"word\\x")
        assertTrue(script.contains("input[name=\"username\"]"))
        assertTrue(script.contains("input[type=\"password\"]"))
        assertTrue(script.contains("p@ss\\\"word\\\\x"))
        assertFalse(script.contains("p@ss\"word\\x"))
    }

    @Test fun allowedHostRejectsSuffixBypassAndAllowsSubdomains() {
        assertTrue(isAllowedHost("jwxt.ctgu.edu.cn", "ctgu.edu.cn"))
        assertTrue(isAllowedHost("ids.ctgu.edu.cn.", "ctgu.edu.cn"))
        assertTrue(isAllowedHost("CTGU.EDU.CN", "ctgu.edu.cn"))
        assertFalse(isAllowedHost("evilctgu.edu.cn", "ctgu.edu.cn"))
        assertFalse(isAllowedHost("ctgu.edu.cn.evil.com", "ctgu.edu.cn"))
        assertFalse(isAllowedHost(null, "ctgu.edu.cn"))
        assertFalse(isAllowedHost("", "ctgu.edu.cn"))

        assertTrue(isAllowedHost("changjiang.yuketang.cn", "yuketang.cn", "xuetangx.com"))
        assertFalse(isAllowedHost("fakeyuketang.cn", "yuketang.cn", "xuetangx.com"))
    }

    @Test fun silentAutoFillChecksCaptchaAndErrors() {
        val script = buildSilentAutoFillScript("202500000000", "p@ss\"word")
        assertTrue(script.contains("captcha"))
        assertTrue(script.contains("#errormsg"))
        assertTrue(script.contains("remember"))
        assertTrue(script.contains("p@ss\\\"word"))
    }

    @Test fun mergeSetCookiesUpdatesAndPreservesOrder() {
        val merged = mergeSetCookies(
            "JSESSIONID=old; _WEU=aaa; route=r1",
            listOf(
                "JSESSIONID=new; Path=/jwapp/; HttpOnly",
                "_WEU=bbb; Path=/jwapp/",
                "EXTRA=1",
            ),
        )
        assertEquals("JSESSIONID=new; _WEU=bbb; route=r1; EXTRA=1", merged)
    }
}
