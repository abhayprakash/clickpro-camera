package com.daylight.colorengine

/**
 * Compact, zero-dependency recursive-descent JSON parser & serializer for pure-JVM `:color-engine`
 * and R8-minified Android builds (zero reflection, zero `org.json` Android stub issues in JVM tests).
 */
sealed interface JsonVal {
    fun asObj(): JsonObj? = this as? JsonObj
    fun asArr(): JsonArr? = this as? JsonArr
    fun asStr(): String? = (this as? JsonStr)?.value
    fun asNum(): Double? = (this as? JsonNum)?.value
    fun asBool(): Boolean? = (this as? JsonBool)?.value
}

data class JsonObj(val map: Map<String, JsonVal>) : JsonVal {
    operator fun get(key: String): JsonVal? = map[key]
    fun obj(key: String): JsonObj? = map[key] as? JsonObj
    fun arr(key: String): JsonArr? = map[key] as? JsonArr
    fun str(key: String): String? = (map[key] as? JsonStr)?.value
    fun num(key: String): Double? = (map[key] as? JsonNum)?.value
    fun bool(key: String): Boolean? = (map[key] as? JsonBool)?.value
}

data class JsonArr(val items: List<JsonVal>) : JsonVal {
    val size: Int get() = items.size
    operator fun get(index: Int): JsonVal = items[index]
}

data class JsonStr(val value: String) : JsonVal
data class JsonNum(val value: Double) : JsonVal
data class JsonBool(val value: Boolean) : JsonVal
data object JsonNull : JsonVal

object SimpleJson {

    fun parse(input: String): JsonVal {
        val parser = Parser(input)
        val value = parser.parseValue()
        parser.skipWs()
        if (!parser.eof()) {
            throw IllegalArgumentException("Unexpected trailing JSON content at index ${parser.pos}")
        }
        return value
    }

    fun quote(value: String): String {
        val sb = StringBuilder(value.length + 8)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append(String.format(java.util.Locale.US, "\\u%04x", ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private class Parser(private val s: String) {
        var pos: Int = 0
        private val len: Int = s.length

        fun eof(): Boolean = pos >= len

        fun skipWs() {
            while (pos < len) {
                val c = s[pos]
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++ else break
            }
        }

        fun parseValue(): JsonVal {
            skipWs()
            if (pos >= len) throw IllegalArgumentException("Unexpected end of JSON")
            return when (s[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> JsonStr(parseString())
                't' -> {
                    expectLiteral("true")
                    JsonBool(true)
                }
                'f' -> {
                    expectLiteral("false")
                    JsonBool(false)
                }
                'n' -> {
                    expectLiteral("null")
                    JsonNull
                }
                '-', in '0'..'9' -> JsonNum(parseNumber())
                else -> throw IllegalArgumentException("Unexpected char '${s[pos]}' at index $pos")
            }
        }

        private fun parseObject(): JsonObj {
            pos++ // '{'
            val map = LinkedHashMap<String, JsonVal>()
            skipWs()
            if (pos < len && s[pos] == '}') {
                pos++
                return JsonObj(map)
            }
            while (true) {
                skipWs()
                if (pos >= len || s[pos] != '"') {
                    throw IllegalArgumentException("Expected object key string at index $pos")
                }
                val key = parseString()
                skipWs()
                if (pos >= len || s[pos] != ':') {
                    throw IllegalArgumentException("Expected ':' after key '$key' at index $pos")
                }
                pos++
                val value = parseValue()
                map[key] = value
                skipWs()
                if (pos >= len) throw IllegalArgumentException("Unterminated JSON object")
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return JsonObj(map)
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at index $pos")
                }
            }
        }

        private fun parseArray(): JsonArr {
            pos++ // '['
            val list = ArrayList<JsonVal>()
            skipWs()
            if (pos < len && s[pos] == ']') {
                pos++
                return JsonArr(list)
            }
            while (true) {
                list += parseValue()
                skipWs()
                if (pos >= len) throw IllegalArgumentException("Unterminated JSON array")
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return JsonArr(list)
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at index $pos")
                }
            }
        }

        private fun parseString(): String {
            pos++ // opening '"'
            val sb = StringBuilder()
            while (pos < len) {
                val c = s[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= len) throw IllegalArgumentException("Unterminated escape sequence")
                        when (val esc = s[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > len) throw IllegalArgumentException("Invalid \\u escape")
                                val hex = s.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        private fun parseNumber(): Double {
            val start = pos
            if (s[pos] == '-') pos++
            while (pos < len && s[pos] in '0'..'9') pos++
            if (pos < len && s[pos] == '.') {
                pos++
                while (pos < len && s[pos] in '0'..'9') pos++
            }
            if (pos < len && (s[pos] == 'e' || s[pos] == 'E')) {
                pos++
                if (pos < len && (s[pos] == '+' || s[pos] == '-')) pos++
                while (pos < len && s[pos] in '0'..'9') pos++
            }
            return s.substring(start, pos).toDouble()
        }

        private fun expectLiteral(lit: String) {
            if (!s.regionMatches(pos, lit, 0, lit.length)) {
                throw IllegalArgumentException("Expected '$lit' at index $pos")
            }
            pos += lit.length
        }
    }
}
