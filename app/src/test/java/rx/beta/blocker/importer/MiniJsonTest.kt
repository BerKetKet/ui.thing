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
}
