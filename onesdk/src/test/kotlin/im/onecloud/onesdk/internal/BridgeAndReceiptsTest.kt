package im.onecloud.onesdk.internal

import im.onecloud.onesdk.Profile
import im.onecloud.onesdk.TagOperations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeDispatcherTest {
    private val calls = mutableListOf<Pair<String, Any?>>()

    private val target = object : BridgeTarget {
        override fun setUserId(userId: String?) {
            calls.add("setUserId" to userId)
        }
        override fun track(name: String, props: Map<String, Any?>?) {
            calls.add("track" to listOf(name, props))
        }
        override fun trackScreen(name: String, props: Map<String, Any?>?) {
            calls.add("trackScreen" to listOf(name, props))
        }
        override fun setTags(tags: Map<String, Any?>) {
            calls.add("setTags" to tags)
        }
        override fun updateTags(ops: TagOperations) {
            calls.add("updateTags" to ops.toList())
        }
        override fun removeTags(keys: List<String>) {
            calls.add("removeTags" to keys)
        }
        override fun setProfile(profile: Profile) {
            calls.add("setProfile" to profile.toMap())
        }
        override fun setConsent(channel: String, granted: Boolean) {
            calls.add("setConsent" to listOf(channel, granted))
        }
        override fun setPushSubscribed(subscribed: Boolean) {
            calls.add("setPushSubscribed" to subscribed)
        }
        override fun requestPushPermission() {
            calls.add("requestPushPermission" to null)
        }
        override fun showInApp(trigger: String?) {
            calls.add("showInApp" to trigger)
        }
        override fun getUserId(): String? = "u1"
        override fun getDeviceId(): String? = "d1"
    }

    private val bridge = BridgeDispatcher(target, testLogger())

    @Test
    fun individualMethods() {
        bridge.setUserId("u1")
        bridge.setUserId("null")
        bridge.setUserId("")
        bridge.track("cart_viewed", "{\"total\":3}")
        bridge.track("plain", null)
        bridge.track("", "{}")
        bridge.setTags("{\"grade\":\"VIP\"}")
        bridge.setTags("not json")
        bridge.updateTags("[{\"op\":\"increment\",\"key\":\"n\",\"value\":2}]")
        bridge.setProfile("{\"email\":\"a@b.test\",\"unknown\":1}")
        bridge.setConsent("push", true)
        bridge.showInApp("undefined")
        assertEquals(
            listOf(
                "setUserId" to "u1",
                "setUserId" to null,
                "setUserId" to null,
                "track" to listOf("cart_viewed", mapOf("total" to 3)),
                "track" to listOf("plain", null),
                "setTags" to mapOf("grade" to "VIP"),
                "updateTags" to listOf(mapOf("op" to "increment", "key" to "n", "value" to 2)),
                "setProfile" to mapOf("email" to "a@b.test"),
                "setConsent" to listOf("push", true),
                "showInApp" to null,
            ),
            calls,
        )
    }

    @Test
    fun postMessageRouting() {
        bridge.postMessage("{\"method\":\"track\",\"args\":{\"name\":\"x\",\"props\":{\"a\":1}}}")
        bridge.postMessage("{\"method\":\"setUserId\",\"args\":{\"userId\":\"u9\"}}")
        bridge.postMessage("{\"method\":\"setTags\",\"args\":{\"tags\":{\"k\":true}}}")
        bridge.postMessage("{\"method\":\"updateTags\",\"args\":{\"ops\":[{\"op\":\"unset\",\"key\":\"k\"}]}}")
        bridge.postMessage("{\"method\":\"setProfile\",\"args\":{\"profile\":{\"name\":\"홍길동\"}}}")
        bridge.postMessage("{\"method\":\"setConsent\",\"args\":{\"channel\":\"email\",\"granted\":false}}")
        bridge.postMessage("{\"method\":\"showInApp\",\"args\":{\"trigger\":\"promo\"}}")
        bridge.postMessage("{\"method\":\"explode\"}")
        bridge.postMessage("garbage")
        assertEquals(
            listOf(
                "track" to listOf("x", mapOf("a" to 1)),
                "setUserId" to "u9",
                "setTags" to mapOf("k" to true),
                "updateTags" to listOf(mapOf("op" to "unset", "key" to "k")),
                "setProfile" to mapOf("name" to "홍길동"),
                "setConsent" to listOf("email", false),
                "showInApp" to "promo",
            ),
            calls,
        )
    }

    /** 웹 SDK(sdks/onesdk/web/src/sdk.ts)가 `JSON.stringify({ method, args })` 로 보내는 그대로 */
    @Test
    fun webSdkPositionalPayloads() {
        val payloads = listOf(
            """{"method":"setUserId","args":["user_123"]}""",
            """{"method":"setUserId","args":[null]}""", // reset()
            """{"method":"setProfile","args":[{"email":"a@b.test","phone":null,"birthDate":"1990-01-02"}]}""",
            """{"method":"setTags","args":[{"grade":"VIP","coupon":null}]}""",
            """{"method":"updateTags","args":[[{"op":"increment","key":"visit_count","value":1},{"op":"append","key":"interests","value":"shoes"}]]}""",
            """{"method":"removeTags","args":[["a","b"]]}""",
            """{"method":"track","args":["cart_viewed",{"total":39000}]}""",
            """{"method":"track","args":["plain"]}""",
            """{"method":"track","args":["product_viewed",{"productId":"sku_1","price":39000,"currency":"KRW"}]}""",
            """{"method":"setConsent","args":["sms",true]}""",
            """{"method":"requestPushPermission","args":[]}""",
            """{"method":"setPushSubscribed","args":[false]}""",
            // iOS 브리지 스크립트 · 손으로 부르는 경우
            """{"method":"trackScreen","args":["Home",{"tab":"main"}]}""",
            """{"method":"showInApp","args":["promo"]}""",
            """{"method":"showInApp","args":[]}""",
            // 인자 안의 객체가 JSON 문자열이어도 된다
            """{"method":"track","args":["x","{\"a\":1}"]}""",
            """{"method":"updateTags","args":["[{\"op\":\"unset\",\"key\":\"k\"}]"]}""",
            // 읽을 수 없는 것은 건너뛴다
            """{"method":"track","args":[]}""",
            """{"method":"setConsent","args":["sms"]}""",
            """{"method":"setTags","args":["not json"]}""",
        )
        payloads.forEach(bridge::postMessage)
        assertEquals(
            listOf(
                "setUserId" to "user_123",
                "setUserId" to null,
                "setProfile" to mapOf("email" to "a@b.test", "birthDate" to "1990-01-02"),
                "setTags" to mapOf("grade" to "VIP", "coupon" to null),
                "updateTags" to listOf(
                    mapOf("op" to "increment", "key" to "visit_count", "value" to 1),
                    mapOf("op" to "append", "key" to "interests", "value" to "shoes"),
                ),
                "removeTags" to listOf("a", "b"),
                "track" to listOf("cart_viewed", mapOf("total" to 39000)),
                "track" to listOf("plain", null),
                "track" to listOf("product_viewed", mapOf("productId" to "sku_1", "price" to 39000, "currency" to "KRW")),
                "setConsent" to listOf("sms", true),
                "requestPushPermission" to null,
                "setPushSubscribed" to false,
                "trackScreen" to listOf("Home", mapOf("tab" to "main")),
                "showInApp" to "promo",
                "showInApp" to null,
                "track" to listOf("x", mapOf("a" to 1)),
                "updateTags" to listOf(mapOf("op" to "unset", "key" to "k")),
            ),
            calls,
        )
    }

    @Test
    fun namedArgsForNewMethods() {
        bridge.postMessage("""{"method":"removeTags","args":{"keys":["a"]}}""")
        bridge.postMessage("""{"method":"removeTags","args":{"key":"b"}}""")
        bridge.postMessage("""{"method":"setPushSubscribed","args":{"subscribed":true}}""")
        bridge.postMessage("""{"method":"trackScreen","args":{"name":"Cart","properties":{"n":2}}}""")
        bridge.postMessage("""{"method":"setUserId","userId":"no_args"}""")
        bridge.removeTags("[\"c\"]")
        bridge.trackScreen("Detail", null)
        bridge.setPushSubscribed(false)
        bridge.requestPushPermission()
        assertEquals(
            listOf(
                "removeTags" to listOf("a"),
                "removeTags" to listOf("b"),
                "setPushSubscribed" to true,
                "trackScreen" to listOf("Cart", mapOf("n" to 2)),
                "setUserId" to "no_args",
                "removeTags" to listOf("c"),
                "trackScreen" to listOf("Detail", null),
                "setPushSubscribed" to false,
                "requestPushPermission" to null,
            ),
            calls,
        )
    }
}

class ReceiptSenderTest {
    private val clock = FakeClock()
    private val store = MemoryStore()
    private val transport = FakeTransport()
    private val sender = ReceiptSender(store, ApiClient(transport, { "https://msg.test" }, null, { "ua" }), clock, SeqIds(), testLogger())

    @Test
    fun keepsOnNetworkAndServerErrors() {
        sender.add("k1", "received")
        sender.add("k2", "opened", "b1")
        transport.failWithNetwork()
        assertFalse(sender.flushPending())
        transport.handler = { HttpResponse(503, "") }
        assertFalse(sender.flushPending())
        transport.handler = { HttpResponse(429, "") }
        assertFalse(sender.flushPending())
        assertEquals(2, sender.pendingCount())

        transport.handler = { HttpResponse(202, "{\"accepted\":2}") }
        assertTrue(sender.flushPending())
        assertEquals(0, sender.pendingCount())
        val last = transport.requests.last().json["receipts"] as List<*>
        assertEquals(mapOf("token" to "k2", "event" to "opened", "actionId" to "b1", "at" to Iso.format(clock.now())), last[1])
    }

    @Test
    fun dropsOnClientError() {
        sender.add("k1", "received")
        transport.handler = { HttpResponse(400, "") }
        assertTrue(sender.flushPending())
        assertEquals(0, sender.pendingCount())
    }

    @Test
    fun capsPending() {
        repeat(ReceiptSender.MAX_PENDING + 5) { sender.add("k$it", "received") }
        assertEquals(ReceiptSender.MAX_PENDING, sender.pendingCount())
        sender.clear()
        assertEquals(0, sender.pendingCount())
        assertNull(store.getString(Keys.PENDING_RECEIPTS))
    }
}

class ProfileAndValidationTest {
    @Test
    fun profileOnlyNonBlank() {
        val p = Profile.builder().email(" a@b.test ").phone("").name("홍길동").build()
        assertEquals(mapOf("email" to "a@b.test", "name" to "홍길동"), p.toMap())
    }

    @Test
    fun sanitizeProps() {
        val big = "x".repeat(Validation.MAX_STRING + 10)
        val props = linkedMapOf<String, Any?>(
            "s" to big,
            "" to 1,
            "k".repeat(Validation.MAX_NAME + 1) to 1,
            "list" to (1..150).toList(),
            "nested" to mapOf("a" to mapOf("b" to mapOf("c" to mapOf("d" to mapOf("e" to mapOf("f" to 1)))))),
        )
        val clean = Validation.sanitizeProps(props, testLogger())!!
        assertEquals(Validation.MAX_STRING, (clean["s"] as String).length)
        assertEquals(listOf("s", "list", "nested"), clean.keys.toList())
        assertEquals(Validation.MAX_ARRAY, (clean["list"] as List<*>).size)
        assertTrue(clean.containsKey("nested"))
    }

    @Test
    fun names() {
        assertTrue(Validation.isValidName("order_completed"))
        assertTrue(Validation.isValidName("\$screen"))
        assertTrue(Validation.isValidName("@device_model"))
        assertFalse(Validation.isValidName("-x"))
        assertFalse(Validation.isValidName("a b"))
        assertFalse(Validation.isValidName(""))
        assertFalse(Validation.isValidName(null))
        assertFalse(Validation.isValidName("x".repeat(129)))
    }
}
