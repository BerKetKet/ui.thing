package rx.beta.blocker.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniJsonTest {

    private fun fails(text: String): Boolean =
        try { MiniJson.parse(text); false } catch (e: JsonParseException) { true }

    @Test fun parsesNestedStructures() {
        val v = MiniJson.parse("""{"a":[1,2.5,true,null,"x"],"b":{"c":-3}}""") as Map<*, *>
        assertEquals(listOf<Any?>(1L, 2.5, true, null, "x"), v["a"])
        assertEquals(mapOf("c" to -3L), v["b"])
    }

    @Test fun handlesEscapesAndUnicode() {
        assertEquals("a\"b\\c/\n\tA", MiniJson.parse("\"a\\\"b\\\\c\\/\\n\\tA\""))
        assertEquals("\u00e9", MiniJson.parse("\"\\u00e9\""))
    }

    @Test fun toleratesWhitespace() {
        assertEquals(emptyMap<String, Any?>(), MiniJson.parse("  {\n }\t"))
        assertEquals(emptyList<Any?>(), MiniJson.parse(" [ ] "))
    }

    @Test fun rejectsMalformedInput() {
        for (bad in listOf("", "{", "[1,]", "{\"a\":}", "{\"a\" 1}", "{a:1}", "tru", "\"abc", "1 2", "{} x", "\"\\q\"", "\"\\u12\"", "nul")) {
            assertTrue("should fail: $bad", fails(bad))
        }
    }

    @Test fun rejectsRawControlCharactersInStrings() {
        assertTrue(fails("\"a\nb\""))
    }

    @Test fun rejectsAbsurdNesting() {
        assertTrue(fails("[".repeat(1000) + "]".repeat(1000)))
    }

    @Test fun errorMessageNeverContainsInput() {
        val e = try { MiniJson.parse("{\"secret\":JBSWY3DPEHPK3PXP"); null } catch (e: JsonParseException) { e }
        assertEquals("invalid JSON", e!!.message)
    }

    // Pathological inputs: must finish promptly, in bounded stack, and never throw anything but JsonParseException.

    private inline fun <T> within(seconds: Int, block: () -> T): T {
        val start = System.nanoTime()
        val r = block()
        assertTrue("took too long", (System.nanoTime() - start) / 1_000_000_000 < seconds)
        return r
    }

    @Test fun veryLongStringIsFine() {
        val big = "a".repeat(2_000_000)
        val v = within(10) { MiniJson.parse("\"$big\"") }
        assertEquals(big.length, (v as String).length)
    }

    @Test fun veryLongStringWithManyEscapesIsFine() {
        val v = within(10) { MiniJson.parse("\"" + "\\n".repeat(500_000) + "\"") }
        assertEquals(500_000, (v as String).length)
    }

    @Test fun tenThousandArrayItemsAreFine() {
        val v = within(10) { MiniJson.parse(List(10_000) { it }.joinToString(",", "[", "]")) } as List<*>
        assertEquals(10_000, v.size)
        assertEquals(9_999L, v.last())
    }

    @Test fun twoHundredThousandItemsAndKeysStayLinear() {
        val arr = within(10) { MiniJson.parse("[" + "0,".repeat(199_999) + "0]") } as List<*>
        assertEquals(200_000, arr.size)
        val obj = within(10) {
            MiniJson.parse((0 until 100_000).joinToString(",", "{", "}") { "\"k$it\":$it" })
        } as Map<*, *>
        assertEquals(100_000, obj.size)
    }

    @Test fun nestingJustUnderTheLimitParses_andOverItIsRejectedWithoutStackOverflow() {
        assertTrue(MiniJson.parse("[".repeat(60) + "]".repeat(60)) is List<*>)
        assertTrue(fails("[".repeat(100_000))) // unterminated and deep: must not overflow the stack
        assertTrue(fails("{\"a\":".repeat(100_000)))
    }

    @Test fun hugeNumberLiteralIsRejectedNotParsed() {
        assertTrue(within(10) { fails("1" + "0".repeat(1_000_000)) })
        assertTrue(fails("0." + "1".repeat(1_000)))
        assertEquals(1234567890123L, MiniJson.parse("1234567890123"))
    }

    @Test fun duplicateKeysKeepTheLastValue() {
        assertEquals(mapOf("a" to 2L), MiniJson.parse("""{"a":1,"a":2}"""))
    }
}
