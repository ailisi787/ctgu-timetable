package cn.ctgu.timetable.school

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
}
