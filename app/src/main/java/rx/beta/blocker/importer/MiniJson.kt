package rx.beta.blocker.importer

/** Thrown for any malformed JSON. Deliberately carries no detail: the input may hold secrets. */
class JsonParseException : Exception("invalid JSON")

/**
 * Small strict JSON reader, so the Aegis import needs no new dependency (decision D15).
 * Returns Map<String, Any?>, List<Any?>, String, Long, Double, Boolean or null.
 * Rejects trailing garbage, raw control characters in strings, nesting deeper than [MAX_DEPTH]
 * containers, number literals that break the JSON grammar or are longer than [MAX_NUMBER_CHARS],
 * and `\u` escapes that are not exactly four hex digits. Linear in the input size: no
 * backtracking, and recursion is bounded by [MAX_DEPTH].
 */
internal object MiniJson {
    /** Deepest nesting of arrays/objects accepted: 64 levels pass, the 65th is rejected. */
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

        /**
         * [depth] is the number of containers around this value. Only containers are counted
         * against [MAX_DEPTH] (a scalar inside 64 containers is fine), so the check lives in
         * [obj] and [arr]: a container at depth 64 would be the 65th level.
         */
        fun value(depth: Int): Any? {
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
            if (depth >= MAX_DEPTH) throw JsonParseException()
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
            if (depth >= MAX_DEPTH) throw JsonParseException()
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
                                // Exactly four hex digits. toIntOrNull(16) would also take a sign.
                                var code = 0
                                for (k in 0 until 4) {
                                    val d = hexValue(s[i + k])
                                    if (d < 0) throw JsonParseException()
                                    code = (code shl 4) or d
                                }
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

        private fun hexValue(c: Char): Int = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> -1
        }

        private fun number(): Any {
            val start = i
            // Collect the characters a number may contain, but never scan further than the cap
            // allows, so a megabyte of digits is rejected without being walked.
            while (i < s.length && i - start <= MAX_NUMBER_CHARS && s[i] in "+-0123456789.eE") i++
            val token = s.substring(start, i)
            if (token.isEmpty() || token.length > MAX_NUMBER_CHARS) throw JsonParseException()
            if (!isJsonNumber(token)) throw JsonParseException()
            return token.toLongOrNull() ?: token.toDoubleOrNull() ?: throw JsonParseException()
        }

        /**
         * RFC 8259: `-? (0 | [1-9][0-9]*) (. [0-9]+)? ([eE] [+-]? [0-9]+)?`.
         * No leading zeros, no leading `+`, digits required on both sides of the dot and after `e`.
         */
        private fun isJsonNumber(t: String): Boolean {
            var k = 0
            if (k < t.length && t[k] == '-') k++
            if (k >= t.length) return false
            if (t[k] == '0') {
                k++
            } else if (t[k] in '1'..'9') {
                while (k < t.length && t[k] in '0'..'9') k++
            } else {
                return false
            }
            if (k < t.length && t[k] == '.') {
                k++
                val fracStart = k
                while (k < t.length && t[k] in '0'..'9') k++
                if (k == fracStart) return false
            }
            if (k < t.length && (t[k] == 'e' || t[k] == 'E')) {
                k++
                if (k < t.length && (t[k] == '+' || t[k] == '-')) k++
                val expStart = k
                while (k < t.length && t[k] in '0'..'9') k++
                if (k == expStart) return false
            }
            return k == t.length
        }
    }
}
