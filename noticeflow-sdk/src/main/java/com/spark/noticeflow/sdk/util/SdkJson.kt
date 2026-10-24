package com.spark.noticeflow.sdk.util

/**
 * 极简 JSON 实现（序列化 + 解析）：SDK 快照持久化、指标转储、诊断导出使用，
 * 避免为几个小场景引入完整 JSON 库依赖。支持 object/array/string/number/boolean/null，
 * 不做严格标准校验（容忍尾随逗号/未转义字符），足以覆盖 SDK 内部数据。
 */
object SdkJson {

    // ── 序列化 ────────────────────────────────────────────────────────────

    fun encode(value: Any?): String = buildString { writeValue(value) }

    private fun StringBuilder.writeValue(value: Any?) {
        when (value) {
            null -> append("null")
            is String -> append(quote(value))
            is Boolean -> append(if (value) "true" else "false")
            is Int, is Long, is Short, is Byte -> append(value.toString())
            is Double, is Float -> append(trimNumber(value.toString()))
            is Number -> append(value.toString())
            is Map<*, *> -> {
                append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) append(',')
                    first = false
                    append(quote(k.toString()))
                    append(':')
                    writeValue(v)
                }
                append('}')
            }
            is Iterable<*> -> {
                append('[')
                var first = true
                for (v in value) {
                    if (!first) append(',')
                    first = false
                    writeValue(v)
                }
                append(']')
            }
            else -> append(quote(value.toString()))
        }
    }

    private fun trimNumber(raw: String): String =
        if (raw.endsWith(".0")) raw.dropLast(2) else raw

    private fun quote(s: String): String {
        val sb = StringBuilder(s.length + 2)
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\u0008' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c < ' ') sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    // ── 解析 ──────────────────────────────────────────────────────────────

    /** 解析 JSON 文本为 Map/List/String/Number/Boolean/null。 */
    fun decode(text: String): Any? {
        val parser = Parser(text)
        val value = parser.parseValue()
        parser.skipWhitespace()
        return value
    }

    private class Parser(private val text: String) {
        private var pos = 0

        fun skipWhitespace() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= text.length) return null
            return when (text[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                else -> parseNumber()
            }
        }

        private fun parseObject(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            pos++ // '{'
            skipWhitespace()
            if (peek() == '}') { pos++; return map }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expectChar(':')
                map[key] = parseValue()
                skipWhitespace()
                when (peek()) {
                    ',' -> { pos++; continue }
                    '}' -> { pos++; break }
                    else -> throw IllegalArgumentException("Unexpected char at $pos in object")
                }
            }
            return map
        }

        private fun parseArray(): List<Any?> {
            val list = ArrayList<Any?>()
            pos++ // '['
            skipWhitespace()
            if (peek() == ']') { pos++; return list }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                when (peek()) {
                    ',' -> { pos++; continue }
                    ']' -> { pos++; break }
                    else -> throw IllegalArgumentException("Unexpected char at $pos in array")
                }
            }
            return list
        }

        private fun parseString(): String {
            expectChar('"')
            val sb = StringBuilder()
            while (pos < text.length) {
                val c = text[pos++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (pos >= text.length) break
                        val esc = text[pos++]
                        when (esc) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 <= text.length) {
                                    sb.append(text.substring(pos, pos + 4).toInt(16).toChar())
                                    pos += 4
                                }
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated string at $pos")
        }

        private fun parseNumber(): Number {
            val start = pos
            while (pos < text.length && (text[pos].isDigit() || text[pos] in "+-.eE")) pos++
            val raw = text.substring(start, pos)
            return when {
                raw.contains('.') || raw.contains('e') || raw.contains('E') -> raw.toDoubleOrNull()
                    ?: throw IllegalArgumentException("Invalid number '$raw'")
                else -> raw.toLongOrNull() ?: raw.toIntOrNull()
                    ?: throw IllegalArgumentException("Invalid number '$raw'")
            }
        }

        private fun expect(word: String) {
            if (pos + word.length <= text.length && text.substring(pos, pos + word.length) == word) {
                pos += word.length
            } else {
                throw IllegalArgumentException("Expected '$word' at $pos")
            }
        }

        private fun expectChar(c: Char) {
            if (pos < text.length && text[pos] == c) pos++
            else throw IllegalArgumentException("Expected '$c' at $pos")
        }

        private fun peek(): Char = if (pos < text.length) text[pos] else '\u0000'
    }

    // ── 便捷访问 ──────────────────────────────────────────────────────────

    /** 从解析结果中取字符串（容忍缺失/类型不符返回默认）。 */
    fun asString(value: Any?, default: String = ""): String = when (value) {
        is String -> value
        is Number -> value.toString()
        is Boolean -> value.toString()
        else -> default
    }

    fun asLong(value: Any?, default: Long = 0L): Long = when (value) {
        is Number -> value.toLong()
        is String -> value.toLongOrNull() ?: default
        else -> default
    }

    fun asInt(value: Any?, default: Int = 0): Int = when (value) {
        is Number -> value.toInt()
        is String -> value.toIntOrNull() ?: default
        else -> default
    }

    fun asBoolean(value: Any?, default: Boolean = false): Boolean = when (value) {
        is Boolean -> value
        is String -> when (value.trim().lowercase()) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> default
        }
        is Number -> value.toInt() != 0
        else -> default
    }
}
