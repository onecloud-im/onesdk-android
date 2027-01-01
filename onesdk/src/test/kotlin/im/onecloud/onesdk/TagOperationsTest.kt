package im.onecloud.onesdk

import im.onecloud.onesdk.internal.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class TagOperationsTest {
    @Test
    fun serializesEveryOperation() {
        val ops = TagOperations.builder()
            .set("grade", "VIP")
            .setOnce("first_source", "naver")
            .unset("coupon")
            .increment("visit_count")
            .increment("points", -50)
            .append("interests", "shoes")
            .remove("interests", "bags")
            .set("scores", listOf(1, 2))
            .set("vip", true)
            .clearAll()
            .build()
        assertEquals(
            "[" +
                "{\"op\":\"set\",\"key\":\"grade\",\"value\":\"VIP\"}," +
                "{\"op\":\"set_once\",\"key\":\"first_source\",\"value\":\"naver\"}," +
                "{\"op\":\"unset\",\"key\":\"coupon\"}," +
                "{\"op\":\"increment\",\"key\":\"visit_count\",\"value\":1}," +
                "{\"op\":\"increment\",\"key\":\"points\",\"value\":-50}," +
                "{\"op\":\"append\",\"key\":\"interests\",\"value\":\"shoes\"}," +
                "{\"op\":\"remove\",\"key\":\"interests\",\"value\":\"bags\"}," +
                "{\"op\":\"set\",\"key\":\"scores\",\"value\":[1,2]}," +
                "{\"op\":\"set\",\"key\":\"vip\",\"value\":true}," +
                "{\"op\":\"clear_all\"}" +
                "]",
            Json.stringify(ops.toList()),
        )
        assertEquals(10, ops.size)
    }

    @Test
    fun nullSetBecomesUnsetAndDatesAreIso() {
        val ops = TagOperations.builder().set("coupon", null).set("joined", Date(0)).build().toList()
        assertEquals(mapOf("op" to "unset", "key" to "coupon"), ops[0])
        assertEquals("1970-01-01T00:00:00.000Z", ops[1]["value"])
    }

    @Test
    fun invalidKeysAreDropped() {
        val ops = TagOperations.builder()
            .set("bad key", 1)
            .set("한글", 1)
            .set("x".repeat(129), 1)
            .set("@device_model", "SM-S928N")
            .set("\$internal", 1)
            .build()
        assertEquals(listOf("@device_model", "\$internal"), ops.toList().map { it["key"] })
    }

    @Test
    fun fromListAndFromMap() {
        val list = listOf(
            mapOf("op" to "set", "key" to "grade", "value" to "VIP"),
            mapOf("op" to "set_once", "key" to "src", "value" to "naver"),
            mapOf("op" to "unset", "key" to "coupon"),
            mapOf("op" to "increment", "key" to "n", "value" to 2),
            mapOf("op" to "append", "key" to "i", "value" to "a"),
            mapOf("op" to "remove", "key" to "i", "value" to "b"),
            mapOf("op" to "clear_all"),
            mapOf("op" to "explode", "key" to "x"),
        )
        val ops = TagOperations.fromList(list).toList()
        assertEquals(listOf("set", "set_once", "unset", "increment", "append", "remove", "clear_all"), ops.map { it["op"] })
        assertEquals(2, ops[3]["value"])

        val fromMap = TagOperations.fromMap(linkedMapOf("a" to 1, "b" to null)).toList()
        assertEquals(listOf("set", "unset"), fromMap.map { it["op"] })
        assertTrue(TagOperations.builder().build().isEmpty())
    }
}
