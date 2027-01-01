package im.onecloud.onesdk.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JsonTest {
    @Test
    fun stringifyKeepsOrderAndTypes() {
        val v = linkedMapOf(
            "s" to "a\"b\\c\n",
            "i" to 1,
            "l" to 2L,
            "d" to 1.5,
            "whole" to 39000.0,
            "b" to true,
            "n" to null,
            "list" to listOf(1, "x", false),
            "nested" to mapOf("k" to "v"),
        )
        assertEquals(
            "{\"s\":\"a\\\"b\\\\c\\n\",\"i\":1,\"l\":2,\"d\":1.5,\"whole\":39000,\"b\":true,\"n\":null," +
                "\"list\":[1,\"x\",false],\"nested\":{\"k\":\"v\"}}",
            Json.stringify(v),
        )
    }

    @Test
    fun escapesControlAndLineSeparators() {
        assertEquals("\"\\u0001\\u2028\"", Json.stringify("\u0001 "))
        assertEquals("null", Json.stringify(Double.NaN))
    }

    @Test
    fun parseRoundTrip() {
        val text = "{\"a\":[1,2,{\"b\":null}],\"c\":\"한글\",\"d\":true}"
        val parsed = Json.parseObject(text)!!
        assertEquals(listOf(1, 2, mapOf("b" to null)), parsed["a"])
        assertEquals("한글", parsed["c"])
        assertEquals(true, parsed["d"])
        assertEquals(text, Json.stringify(parsed))
    }

    @Test
    fun parseInvalidReturnsNull() {
        assertNull(Json.parse("{not json"))
        assertNull(Json.parse(""))
        assertNull(Json.parse(null))
        assertNull(Json.parseObject("[1]"))
    }
}
