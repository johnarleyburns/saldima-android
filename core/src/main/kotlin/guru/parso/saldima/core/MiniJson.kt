// SPDX-License-Identifier: AGPL-3.0-only
package guru.parso.saldima.core

/**
 * A tiny, read-only JSON parser for SimpleFIN's accounts response
 * (`ImportSimplefin.kt`) -- hand-rolled in the same spirit as
 * `ImportOfx.kt`/`ImportQif.kt` hand-roll their own formats, rather than
 * adding a JSON library dependency for one external endpoint. `:core` has
 * never had a JSON dependency for any other import source either.
 */
sealed class JsonValue {
    data class JsonObject(val fields: Map<String, JsonValue>) : JsonValue()
    data class JsonArray(val items: List<JsonValue>) : JsonValue()
    data class JsonString(val value: String) : JsonValue()
    data class JsonNumber(val raw: String) : JsonValue()
    data class JsonBool(val value: Boolean) : JsonValue()
    object JsonNull : JsonValue()
}

class JsonParseException(message: String) : Exception(message)

fun JsonValue.asObject(): Map<String, JsonValue> =
    (this as? JsonValue.JsonObject)?.fields ?: throw JsonParseException("Expected a JSON object.")

fun JsonValue.asArray(): List<JsonValue> =
    (this as? JsonValue.JsonArray)?.items ?: throw JsonParseException("Expected a JSON array.")

fun JsonValue.asString(): String =
    (this as? JsonValue.JsonString)?.value ?: throw JsonParseException("Expected a JSON string.")

fun parseJson(text: String): JsonValue {
    val parser = MiniJsonParser(text)
    val value = parser.parseValue()
    parser.skipWhitespace()
    if (!parser.atEnd()) throw JsonParseException("Unexpected trailing content in JSON.")
    return value
}

private class MiniJsonParser(private val text: String) {
    private var pos = 0

    fun atEnd() = pos >= text.length

    fun skipWhitespace() {
        while (pos < text.length && text[pos].isWhitespace()) pos++
    }

    private fun expect(char: Char) {
        if (atEnd() || text[pos] != char) throw JsonParseException("Expected '$char' at position $pos.")
        pos++
    }

    fun parseValue(): JsonValue {
        skipWhitespace()
        if (atEnd()) throw JsonParseException("Unexpected end of JSON.")
        return when (text[pos]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> JsonValue.JsonString(parseStringRaw())
            't' -> { expectLiteral("true"); JsonValue.JsonBool(true) }
            'f' -> { expectLiteral("false"); JsonValue.JsonBool(false) }
            'n' -> { expectLiteral("null"); JsonValue.JsonNull }
            else -> parseNumber()
        }
    }

    private fun expectLiteral(literal: String) {
        if (pos + literal.length > text.length || text.substring(pos, pos + literal.length) != literal) {
            throw JsonParseException("Expected '$literal' at position $pos.")
        }
        pos += literal.length
    }

    private fun parseObject(): JsonValue.JsonObject {
        expect('{')
        val fields = linkedMapOf<String, JsonValue>()
        skipWhitespace()
        if (!atEnd() && text[pos] == '}') {
            pos++
            return JsonValue.JsonObject(fields)
        }
        while (true) {
            skipWhitespace()
            val key = parseStringRaw()
            skipWhitespace()
            expect(':')
            val value = parseValue()
            fields[key] = value
            skipWhitespace()
            if (atEnd()) throw JsonParseException("Unterminated object.")
            when (text[pos]) {
                ',' -> { pos++ }
                '}' -> { pos++; return JsonValue.JsonObject(fields) }
                else -> throw JsonParseException("Expected ',' or '}' at position $pos.")
            }
        }
    }

    private fun parseArray(): JsonValue.JsonArray {
        expect('[')
        val items = mutableListOf<JsonValue>()
        skipWhitespace()
        if (!atEnd() && text[pos] == ']') {
            pos++
            return JsonValue.JsonArray(items)
        }
        while (true) {
            items.add(parseValue())
            skipWhitespace()
            if (atEnd()) throw JsonParseException("Unterminated array.")
            when (text[pos]) {
                ',' -> { pos++ }
                ']' -> { pos++; return JsonValue.JsonArray(items) }
                else -> throw JsonParseException("Expected ',' or ']' at position $pos.")
            }
        }
    }

    private fun parseStringRaw(): String {
        expect('"')
        val builder = StringBuilder()
        while (true) {
            if (atEnd()) throw JsonParseException("Unterminated string.")
            val char = text[pos]
            when {
                char == '"' -> { pos++; return builder.toString() }
                char == '\\' -> {
                    pos++
                    if (atEnd()) throw JsonParseException("Unterminated escape.")
                    when (val escaped = text[pos]) {
                        '"' -> builder.append('"')
                        '\\' -> builder.append('\\')
                        '/' -> builder.append('/')
                        'b' -> builder.append('\b')
                        'f' -> builder.append('\u000C')
                        'n' -> builder.append('\n')
                        'r' -> builder.append('\r')
                        't' -> builder.append('\t')
                        'u' -> {
                            if (pos + 4 >= text.length) throw JsonParseException("Invalid unicode escape.")
                            val hex = text.substring(pos + 1, pos + 5)
                            builder.append(hex.toInt(16).toChar())
                            pos += 4
                        }
                        else -> throw JsonParseException("Invalid escape '\\$escaped'.")
                    }
                    pos++
                }
                else -> { builder.append(char); pos++ }
            }
        }
    }

    private fun parseNumber(): JsonValue.JsonNumber {
        val start = pos
        if (!atEnd() && text[pos] == '-') pos++
        while (!atEnd() && text[pos].isDigit()) pos++
        if (!atEnd() && text[pos] == '.') {
            pos++
            while (!atEnd() && text[pos].isDigit()) pos++
        }
        if (!atEnd() && (text[pos] == 'e' || text[pos] == 'E')) {
            pos++
            if (!atEnd() && (text[pos] == '+' || text[pos] == '-')) pos++
            while (!atEnd() && text[pos].isDigit()) pos++
        }
        if (pos == start) throw JsonParseException("Invalid number at position $pos.")
        return JsonValue.JsonNumber(text.substring(start, pos))
    }
}
