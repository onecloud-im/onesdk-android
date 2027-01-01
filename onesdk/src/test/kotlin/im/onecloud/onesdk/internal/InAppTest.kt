package im.onecloud.onesdk.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InAppParserTest {
    private val response = """
        {"messages":[{
          "id":"iam_1","layout":"modal",
          "content":{"title":"쿠폰","body":"지금 받으세요","image":"https://cdn.test/a.png",
            "background":"#FFFFFF","textColor":"#111111",
            "buttons":[
              {"id":"b1","label":"쿠폰 받기","style":"primary","action":{"type":"url","value":"https://shop.test/c"}},
              {"id":"b2","label":"그만 보기","style":"link","action":{"type":"dismiss","days":3}},
              {"label":"id 없음","action":{"type":"close"}}
            ],
            "closeButton":false},
          "frequency":{"dismissDays":7},
          "token":"tok_1"
        }]}
    """.trimIndent()

    @Test
    fun parsesMessage() {
        val m = InAppParser.parse(response, testLogger()).single()
        assertEquals("iam_1", m.id)
        assertEquals("modal", m.layout)
        assertEquals("쿠폰", m.title)
        assertEquals("지금 받으세요", m.body)
        assertEquals("https://cdn.test/a.png", m.image)
        assertEquals("#FFFFFF", m.background)
        assertEquals("#111111", m.textColor)
        assertFalse(m.closeButton)
        assertEquals(7, m.dismissDays)
        assertEquals("tok_1", m.token)
        assertEquals(listOf("b1", "b2"), m.buttons.map { it.id })
        val b1 = m.buttons[0]
        assertEquals("쿠폰 받기", b1.label)
        assertEquals("primary", b1.style)
        assertEquals("url", b1.actionType)
        assertEquals("https://shop.test/c", b1.actionValue)
        assertEquals(3, m.buttons[1].actionDays)
    }

    @Test
    fun skipsUnsupportedOrEmpty() {
        val body = """
            {"messages":[
              {"id":"a","layout":"carousel","content":{"title":"x"}},
              {"id":"b","layout":"html","content":{}},
              {"layout":"modal","content":{"title":"no id"}},
              {"id":"c","layout":"banner_top","content":{}},
              {"id":"d","layout":"html","content":{"html":"<p>hi</p>"}},
              {"id":"e","content":{"body":"기본 레이아웃"}}
            ]}
        """.trimIndent()
        val list = InAppParser.parse(body, testLogger())
        assertEquals(listOf("d", "e"), list.map { it.id })
        assertEquals("modal", list[1].layout)
        assertTrue(list[1].closeButton)
    }

    @Test
    fun emptyOrBrokenResponse() {
        assertEquals(0, InAppParser.parse("{\"messages\":[]}").size)
        assertEquals(0, InAppParser.parse("oops").size)
        assertEquals(0, InAppParser.parse(null).size)
    }
}

class InAppLogicTest {
    private val clock = FakeClock()

    private fun message(dismissDays: Int? = null, buttons: List<InAppButton> = emptyList()) = InAppMessage(
        id = "iam_1", layout = "modal", title = "t", body = null, image = null, html = null, background = null,
        textColor = null, buttons = buttons, closeButton = true, dismissDays = dismissDays, token = "tok",
    )

    private fun button(type: String, value: String? = null, days: Int? = null) =
        InAppButton("b1", "label", "primary", type, value, days)

    @Test
    fun throttleBlocksSameTriggerFor2Seconds() {
        val t = InAppThrottle(clock)
        assertTrue(t.tryAcquire("event", "cart_viewed"))
        assertFalse(t.tryAcquire("event", "cart_viewed"))
        assertTrue(t.tryAcquire("event", "other"))
        assertTrue(t.tryAcquire("screen", "cart_viewed"))
        clock.advance(1_999)
        assertFalse(t.tryAcquire("event", "cart_viewed"))
        clock.advance(1)
        assertTrue(t.tryAcquire("event", "cart_viewed"))
        t.clear()
        assertTrue(t.tryAcquire("event", "cart_viewed"))
    }

    @Test
    fun dismissStorePersistsAndExpires() {
        val store = MemoryStore()
        DismissStore(store, clock).dismiss("iam_1", 2)
        val again = DismissStore(store, clock)
        assertTrue(again.isDismissed("iam_1"))
        assertFalse(again.isDismissed("iam_2"))
        clock.advance(2 * DismissStore.DAY_MS)
        assertFalse(again.isDismissed("iam_1"))
    }

    @Test
    fun actionPlans() {
        val m = message(dismissDays = 5)
        InAppActionPlanner.forButton(m, button("url", "https://x.test")).let {
            assertTrue(it.reportClick)
            assertFalse(it.reportClose)
            assertEquals("https://x.test", it.openUrl)
            assertTrue(it.closeView)
            assertEquals("b1", it.buttonId)
        }
        InAppActionPlanner.forButton(m, button("deeplink", "myapp://p/1")).let { assertEquals("myapp://p/1", it.openUrl) }
        InAppActionPlanner.forButton(m, button("close")).let {
            assertTrue(it.reportClick)
            assertTrue(it.reportClose)
            assertNull(it.dismissDays)
        }
        assertEquals(9, InAppActionPlanner.forButton(m, button("dismiss", days = 9)).dismissDays)
        assertEquals(5, InAppActionPlanner.forButton(m, button("dismiss")).dismissDays)
        assertEquals(
            InAppActionPlanner.DEFAULT_DISMISS_DAYS,
            InAppActionPlanner.forButton(message(), button("dismiss")).dismissDays,
        )
        assertTrue(InAppActionPlanner.forButton(m, button("request_push")).requestPush)
        InAppActionPlanner.forButton(m, button("custom", "open_coupon")).let {
            assertEquals("open_coupon", it.customName)
            assertTrue(it.closeView)
        }
        assertEquals("coupon_clicked", InAppActionPlanner.forButton(m, button("track", "coupon_clicked")).trackName)
        InAppActionPlanner.forClose(m).let {
            assertFalse(it.reportClick)
            assertTrue(it.reportClose)
            assertTrue(it.closeView)
        }
        InAppActionPlanner.forHtmlAction("share", mapOf("x" to 1)).let {
            assertFalse(it.closeView)
            assertEquals("share", it.customName)
            assertEquals(mapOf("x" to 1), it.customData)
        }
        assertEquals(3, InAppActionPlanner.forHtmlClose(3).dismissDays)
        assertNull(InAppActionPlanner.forHtmlClose(null).dismissDays)
    }

    @Test
    fun colors() {
        assertEquals(0xFFFFFFFF.toInt(), ColorParser.parse("#FFFFFF"))
        assertEquals(0xFF112233.toInt(), ColorParser.parse("#123"))
        assertEquals(0x80112233.toInt(), ColorParser.parse("#80112233"))
        assertNull(ColorParser.parse("red"))
        assertNull(ColorParser.parse("#12345"))
        assertNull(ColorParser.parse(null))
    }

    @Test
    fun htmlInjectorPlacesShimInHead() {
        val injected = HtmlInjector.inject("<!doctype html><html><HEAD><title>x</title></HEAD><body>hi</body></html>")
        assertTrue(injected.startsWith("<!doctype html><html><HEAD>" + HtmlInjector.SHIM + "<title>"))
        assertTrue(HtmlInjector.inject("<p>hi</p>").startsWith(HtmlInjector.SHIM))
        assertTrue(HtmlInjector.inject("<html lang=\"ko\"><body/></html>").startsWith("<html lang=\"ko\">" + HtmlInjector.SHIM))
        assertTrue(HtmlInjector.SHIM.contains("window.OneSDKInApp"))
        assertTrue(HtmlInjector.SHIM.contains(HtmlInjector.NATIVE_NAME))
    }
}
