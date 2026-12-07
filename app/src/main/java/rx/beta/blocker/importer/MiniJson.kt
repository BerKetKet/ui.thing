package rx.beta.blocker.importer

/** Thrown for any malformed JSON. Deliberately carries no detail: the input may hold secrets. */
class JsonParseException : Exception("invalid JSON")

/**
 * Small strict JSON reader, so the Aegis import needs no new dependency (see Q-Rediet-2).
 * Returns Map<String, Any?>, List<Any?>, String, Long, Double, Boolean or null.
 * Rejects trailing garbage, raw control characters in strings, nesting deeper than [MAX_DEPTH]
 * and number literals longer than [MAX_NUMBER_CHARS]. Linear in the input size: no backtracking,
 * and recursion is bounded by [MAX_DEPTH].
 */
internal object MiniJson {
    private const val MAX_DEPTH = 64

    /** Longest number literal accepted; real values (digits, period) have a handful of characters. */
    private const val MAX_NUMBER_CHARS = 40

    fun parse(text: String): Any? {
        val p = Parser(text)
        val v = p.value(0)
        p.skipWhitespace()
        if (p.i != text.length) throw JsonParseException()
        return v
    }

    private class Parser(val s: String) {
        var i = 0

        fun skipWhitespace() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\r' || s[i] == '\n')) i++
        }

        fun value(depth: Int): Any? {
            if (depth > MAX_DEPTH) throw JsonParseException()
            skipWhitespace()
            if (i >= s.length) throw JsonParseException()
            return when (s[i]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> number()
            }
        }

        private fun literal(word: String, v: Any?): Any? {
            if (!s.startsWith(word, i)) throw JsonParseException()
            i += word.length
            return v
        }

        private fun obj(depth: Int): Map<String, Any?> {
            i++ // {
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (i < s.length && s[i] == '}') { i++; return map }
            while (true) {
                skipWhitespace()
                if (i >= s.length || s[i] != '"') throw JsonParseException()
                val key = str()
                skipWhitespace()
                if (i >= s.length || s[i] != ':') throw JsonParseException()
                i++
                map[key] = value(depth + 1)
                skipWhitespace()
                if (i >= s.length) throw JsonParseException()
                when (s[i++]) {
                    ',' -> continue
                    '}' -> return map
                    else -> throw JsonParseException()
                }
            }
        }

        private fun arr(depth: Int): List<Any?> {
            i++ // [
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (i < s.length && s[i] == ']') { i++; return list }
            while (true) {
                list.add(value(depth + 1))
                skipWhitespace()
                if (i >= s.length) throw JsonParseException()
                when (s[i++]) {
                    ',' -> continue
                    ']' -> return list
                    else -> throw JsonParseException()
                }
            }
        }

        private fun str(): String {
            i++ // opening quote
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) throw JsonParseException()
                val c = s[i++]
                when {
                    c == '"' -> return sb.toString()
                    c < ' ' -> throw JsonParseException()
                    c == '\\' -> {
                        if (i >= s.length) throw JsonParseException()
                        when (s[i++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) throw JsonParseException()
                                val code = s.substring(i, i + 4).toIntOrNull(16) ?: throw JsonParseException()
                                sb.append(code.toChar())
                                i += 4
                            }
                            else -> throw JsonParseException()
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun number(): Any {
            val start = i
            while (i < s.length && s[i] in "+-0123456789.eE") i++
            val token = s.substring(start, i)
            if (token.isEmpty() || token.length > MAX_NUMBER_CHARS) throw JsonParseException()
            return token.toLongOrNull() ?: token.toDoubleOrNull() ?: throw JsonParseException()
        }
    }
}
