package im.onecloud.onesdk.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OmPushParserTest {
    private val full = """
        {"v":1,"d":"dlv_1","k":"sig.token","t":"제목","b":"본문","st":"부제",
         "img":"https://cdn.test/big.png","ic":"https://cdn.test/icon.png",
         "u":"myapp://product/42",
         "btn":[{"id":"b1","l":"구매하기","u":"https://shop.test/buy"},{"id":"b2","l":"나중에"}],
         "ch":"promo","snd":"default","tag":"cart","data":{"campaign":"xmas","n":3}}
    """.trimIndent()

    @Test
    fun parsesAllFields() {
        val p = OmPushParser.fromData(mapOf("om" to full, "other" to "x"))!!
        assertEquals(1, p.version)
        assertEquals("dlv_1", p.deliveryId)
        assertEquals("sig.token", p.token)
        assertEquals("제목", p.title)
        assertEquals("본문", p.body)
        assertEquals("부제", p.subtitle)
        assertEquals("https://cdn.test/big.png", p.image)
        assertEquals("https://cdn.test/icon.png", p.icon)
        assertEquals("myapp://product/42", p.url)
        assertEquals(listOf("b1", "b2"), p.buttons.map { it.id })
        assertEquals("구매하기", p.buttons[0].label)
        assertEquals("https://shop.test/buy", p.buttons[0].url)
        assertNull(p.buttons[1].url)
        assertEquals("promo", p.channel)
        assertEquals("default", p.sound)
        assertEquals("cart", p.tag)
        assertEquals(mapOf("campaign" to "xmas", "n" to "3"), p.data)
        assertEquals(full, p.raw)
    }

    @Test
    fun publicViewUsesButtonUrl() {
        val p = OmPushParser.parse(full)!!
        assertEquals("myapp://product/42", p.toPublic(null).url)
        val clicked = p.toPublic("b1")
        assertEquals("b1", clicked.actionId)
        assertEquals("https://shop.test/buy", clicked.url)
        // 주소 없는 버튼은 본문 주소
        assertEquals("myapp://product/42", p.toPublic("b2").url)
        assertEquals(2, clicked.buttons.size)
        assertEquals("xmas", clicked.toMap()["data"].let { (it as Map<*, *>)["campaign"] })
    }

    @Test
    fun toleratesMissingFields() {
        val p = OmPushParser.parse("{\"k\":\"tok\"}")!!
        assertEquals(1, p.version)
        assertEquals("tok", p.token)
        assertNull(p.deliveryId)
        assertNull(p.title)
        assertNull(p.body)
        assertNull(p.url)
        assertEquals(0, p.buttons.size)
        assertEquals(emptyMap<String, String>(), p.data)
    }

    @Test
    fun limitsButtonsAndSkipsInvalid() {
        val p = OmPushParser.parse(
            "{\"btn\":[{\"l\":\"no id\"},{\"id\":\"1\"},{\"id\":\"2\",\"l\":\"b\"},{\"id\":\"3\",\"l\":\"c\"},{\"id\":\"4\",\"l\":\"d\"}]}",
        )!!
        assertEquals(listOf("1", "2", "3"), p.buttons.map { it.id })
        assertEquals("1", p.buttons[0].label) // 이름이 없으면 id
    }

    @Test
    fun returnsNullForOtherMessages() {
        assertNull(OmPushParser.fromData(mapOf("title" to "x")))
        assertNull(OmPushParser.fromData(emptyMap()))
        assertNull(OmPushParser.fromData(null))
        assertNull(OmPushParser.parse("not json"))
        assertNull(OmPushParser.parse("[1,2]"))
        assertNotNull(OmPushParser.parse("{}"))
    }
}
