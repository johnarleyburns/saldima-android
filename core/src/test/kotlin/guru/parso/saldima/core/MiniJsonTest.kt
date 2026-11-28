// SPDX-License-Identifier: AGPL-3.0-only
package guru.parso.saldima.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MiniJsonTest {
    @Test
    fun `parses a flat object`() {
        val value = parseJson("""{"id": "abc", "balance": "12.34", "pending": false, "note": null}""")
        val fields = value.asObject()
        assertEquals("abc", fields["id"]!!.asString())
        assertEquals("12.34", fields["balance"]!!.asString())
        assertEquals(JsonValue.JsonBool(false), fields["pending"])
        assertEquals(JsonValue.JsonNull, fields["note"])
    }

    @Test
    fun `parses nested arrays and objects`() {
        val value = parseJson("""{"accounts": [{"id": "a1"}, {"id": "a2"}]}""")
        val accounts = value.asObject()["accounts"]!!.asArray()
        assertEquals(2, accounts.size)
        assertEquals("a1", accounts[0].asObject()["id"]!!.asString())
        assertEquals("a2", accounts[1].asObject()["id"]!!.asString())
    }

    @Test
    fun `parses numbers including negative decimals and exponents`() {
        val value = parseJson("""[1, -45.67, 2.5e3, 0]""")
        val items = value.asArray()
        assertEquals("1", (items[0] as JsonValue.JsonNumber).raw)
        assertEquals("-45.67", (items[1] as JsonValue.JsonNumber).raw)
        assertEquals("2.5e3", (items[2] as JsonValue.JsonNumber).raw)
        assertEquals("0", (items[3] as JsonValue.JsonNumber).raw)
    }

    @Test
    fun `unescapes strings including unicode and solidus`() {
        // JSON text: "Trader Joe’s \"Best\" \/ store\n\\ end"
        val jsonText = "\"Trader Joe\\u2019s \\\"Best\\\" \\/ store\\n\\\\ end\""
        val value = parseJson(jsonText)
        assertEquals("Trader Joe’s \"Best\" / store\n\\ end", value.asString())
    }

    @Test
    fun `ignores whitespace between tokens`() {
        val value = parseJson(
            """
            {
              "id" : "a1" ,
              "transactions" : [ ]
            }
            """.trimIndent(),
        )
        val fields = value.asObject()
        assertEquals("a1", fields["id"]!!.asString())
        assertEquals(0, fields["transactions"]!!.asArray().size)
    }

    @Test
    fun `rejects malformed JSON`() {
        assertFailsWith<JsonParseException> { parseJson("{\"id\": }") }
    }

    @Test
    fun `rejects trailing content after the top-level value`() {
        assertFailsWith<JsonParseException> { parseJson("{}  garbage") }
    }

    @Test
    fun `asObject rejects a non-object value`() {
        assertFailsWith<JsonParseException> { parseJson("[1,2]").asObject() }
    }
}
