package im.onecloud.onesdk.internal

import im.onecloud.onesdk.CommerceEvents
import im.onecloud.onesdk.OneSDKConfig
import im.onecloud.onesdk.Order
import im.onecloud.onesdk.Product
import im.onecloud.onesdk.Profile
import im.onecloud.onesdk.TagOperations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class EngineTest {
    private val clock = FakeClock()
    private val net = ManualRunner(clock)
    private val transport = FakeTransport()
    private val store = MemoryStore()
    private val presented = mutableListOf<InAppMessage>()

    private val hooks = object : PlatformHooks {
        override fun appInfo(): Map<String, Any?> = linkedMapOf("version" to "2.3.0", "build" to "230", "bundleId" to "com.example.shop")
        override fun deviceInfo(): Map<String, Any?> = linkedMapOf(
            "os" to "Android", "osVersion" to "15", "model" to "SM-S928N",
            "manufacturer" to "samsung", "locale" to "ko-KR", "timezone" to "Asia/Seoul",
        )
        override fun presentInApp(message: InAppMessage) {
            presented.add(message)
        }
    }

    private fun config(block: OneSDKConfig.Builder.() -> Unit = {}): OneSDKConfig =
        OneSDKConfig.builder().endpoint("https://msg.test/").apply(block).build()

    private fun engine(cfg: OneSDKConfig = config(), queue: EventQueue = EventQueue(null, 1000, testLogger())): Engine {
        val api = ApiClient(transport, { cfg.endpoint }, "omk_pub_abcdefgh_k", { "ua" })
        val receiptApi = ApiClient(transport, { cfg.endpoint }, null, { "ua" })
        val receipts = ReceiptSender(store, receiptApi, clock, SeqIds("r-"), testLogger())
        return Engine(cfg, store, queue, api, net, hooks, clock, SeqIds(), Random(7), receipts, testLogger())
    }

    /** 큐의 항목들(JSON 파싱) */
    private fun queued(e: Engine): List<Map<String, Any?>> = e.queue.snapshot().map { Json.parseObject(it.json)!! }

    private fun batches(): List<Map<String, Any?>> = transport.byPath("/v1/sdk/batch").flatMap { it.items }

    // ───────────────────────── 초기화 ─────────────────────────

    @Test
    fun initSendsDeviceInfoAndAppliesRemoteConfig() {
        transport.handler = { r ->
            if (r.path == "/v1/sdk/init") {
                HttpResponse(
                    200,
                    "{\"appId\":\"app_1\",\"config\":{\"flushIntervalMs\":3000,\"maxBatchSize\":5,\"sessionTimeoutMs\":60000," +
                        "\"inApp\":{\"enabled\":false},\"trackScreens\":false}}",
                )
            } else {
                ok()
            }
        }
        store.putString(Keys.USER_ID, "user_1")
        val e = engine(config { wrapper("flutter") })
        e.start()
        net.runDue()

        val init = transport.byPath("/v1/sdk/init").single()
        assertEquals("Bearer omk_pub_abcdefgh_k", init.headers["Authorization"])
        val body = init.json
        assertEquals(e.deviceId, body["deviceId"])
        assertEquals("android", body["platform"])
        assertEquals(mapOf("name" to "onesdk-android", "version" to SdkInfo.VERSION, "wrapper" to "flutter"), body["sdk"])
        assertEquals(mapOf("version" to "2.3.0", "build" to "230", "bundleId" to "com.example.shop"), body["app"])
        assertEquals("SM-S928N", (body["device"] as Map<*, *>)["model"])
        assertEquals("user_1", body["userId"])

        assertEquals(3000L, e.flushIntervalMs)
        assertEquals(5, e.maxBatchSize)
        assertFalse(e.inAppRemoteEnabled)
        assertFalse(e.trackScreensRemote)
        // 저장해 두었다가 다음 실행에 바로 적용
        assertEquals(3000L, engine().flushIntervalMs)
    }

    @Test
    fun initRetriesWithBackoffUntilSuccess() {
        var calls = 0
        transport.handler = { r ->
            if (r.path == "/v1/sdk/init") {
                calls++
                if (calls < 3) HttpResponse(503, "{}") else HttpResponse(200, "{\"config\":{}}")
            } else {
                ok()
            }
        }
        val e = engine(config { autoTrackAppLifecycle(false) })
        e.start()
        net.runDue()
        assertEquals(1, calls)
        net.advance(1_300) // 1초 ±20%
        assertEquals(2, calls)
        net.advance(2_500) // 2초 ±20%
        assertEquals(3, calls)
        net.advance(60_000)
        assertEquals(3, calls)
    }

    @Test
    fun initStopsOnClientError() {
        transport.handler = { r -> if (r.path == "/v1/sdk/init") HttpResponse(401, "{\"error\":{\"code\":\"unauthorized\"}}") else ok() }
        engine(config { autoTrackAppLifecycle(false) }).start()
        net.advance(600_000)
        assertEquals(1, transport.byPath("/v1/sdk/init").size)
    }

    @Test
    fun firstOpenOnlyOnce() {
        engine().start()
        net.runDue()
        assertEquals(listOf("\$first_open"), batches().filter { it["type"] == "track" }.map { it["name"] })
        transport.requests.clear()
        engine().start()
        net.runDue()
        assertTrue(batches().none { it["name"] == "\$first_open" })
    }

    // ───────────────────────── 항목 모양 ─────────────────────────

    @Test
    fun itemShapesForEveryType() {
        val e = engine(config { autoTrackAppLifecycle(false) })
        e.setUserId("user_1")
        e.setProfile(Profile(email = "a@b.test", phone = "01012345678").toMap())
        e.updateTags(TagOperations.builder().set("grade", "VIP").build().toList())
        e.track("cart_viewed", mapOf("total" to 39000, "items" to listOf("a")))
        e.setConsent("SMS", true)
        e.setPushToken("fcm-token-1")
        e.reportPermission("granted")
        e.setPushSubscribed(false)
        e.onForeground()
        e.onScreen("MainActivity")
        e.notificationOpened("sig.k", "b1")
        val msg = InAppMessage("iam_1", "modal", "t", null, null, null, null, null, emptyList(), true, null, "tok")
        e.onInAppShown(msg)
        e.onInAppAction(msg, InAppActionPlan("b1", true, true, 3, null, false, null, emptyMap(), null, null, true))

        val items = queued(e)
        items.forEach {
            assertTrue(it["id"] is String)
            assertEquals(Iso.format(clock.now()), it["ts"])
        }
        val byType = items.groupBy { it["type"] as String }
        assertEquals("user_1", byType["identify"]!!.single()["userId"])
        assertEquals(mapOf("email" to "a@b.test", "phone" to "01012345678"), byType["profile"]!!.single()["set"])
        assertEquals(listOf(mapOf("op" to "set", "key" to "grade", "value" to "VIP")), byType["tags"]!!.single()["ops"])
        byType["track"]!!.single().let {
            assertEquals("cart_viewed", it["name"])
            assertEquals(mapOf("total" to 39000, "items" to listOf("a")), it["props"])
        }
        byType["consent"]!!.single().let {
            assertEquals("sms", it["channel"])
            assertEquals(true, it["granted"])
        }
        byType["push_token"]!!.single().let {
            assertEquals("fcm", it["pushType"])
            assertEquals("fcm-token-1", it["token"])
        }
        assertEquals("granted", byType["push_permission"]!!.single()["status"])
        assertEquals(false, byType["subscription"]!!.single()["subscribed"])
        assertEquals(1, byType["session_start"]!!.size)
        assertEquals("MainActivity", byType["screen"]!!.single()["name"])
        byType["notification_opened"]!!.single().let {
            assertEquals("sig.k", it["token"])
            assertEquals("b1", it["actionId"])
        }
        assertEquals(mapOf("messageId" to "iam_1", "token" to "tok"), byType["inapp_impression"]!!.single().filterKeys { it !in setOf("id", "type", "ts") })
        assertEquals("b1", byType["inapp_click"]!!.single()["buttonId"])
        assertEquals(3, byType["inapp_close"]!!.single()["dismissDays"])
        assertTrue(e.isDismissed("iam_1"))
    }

    @Test
    fun identifyIsDeduplicated() {
        val e = engine(config { autoTrackAppLifecycle(false) })
        e.setUserId("u1")
        e.setUserId("u1")
        e.setUserId(" u1 ")
        e.setUserId("u2")
        e.setUserId(null)
        e.setUserId("")
        assertEquals(listOf("u1", "u2", null), queued(e).map { it["userId"] })
        assertNull(e.userId)
    }

    @Test
    fun pushTokenSentOncePerValue() {
        val e = engine(config { autoTrackAppLifecycle(false) })
        e.setPushToken("t1")
        e.setPushToken("t1")
        e.setPushToken("t2")
        assertEquals(listOf("t1", "t2"), queued(e).map { it["token"] })
    }

    @Test
    fun permissionReportedOnlyOnChange() {
        val e = engine(config { autoTrackAppLifecycle(false) })
        e.reportPermission("default")
        e.reportPermission("default")
        e.reportPermission("granted")
        assertEquals(listOf("default", "granted"), queued(e).map { it["status"] })
    }

    @Test
    fun invalidAndReservedEventNamesAreDropped() {
        val e = engine(config { autoTrackAppLifecycle(false) })
        e.track("bad name", null)
        e.track("\$session_start", null)
        e.track("주문", null)
        e.track("ok.name-1", null)
        e.track("\$first_open", null, reserved = true)
        assertEquals(listOf("ok.name-1", "\$first_open"), queued(e).map { it["name"] })
    }

    @Test
    fun unknownConsentChannelDropped() {
        val e = engine(config { autoTrackAppLifecycle(false) })
        e.setConsent("fax", true)
        e.setConsent("night", false)
        assertEquals(listOf("night"), queued(e).map { it["channel"] })
    }

    @Test
    fun manyTagOpsAreSplit() {
        val e = engine(config { autoTrackAppLifecycle(false) })
        val b = TagOperations.builder()
        (1..250).forEach { b.set("k$it", it) }
        e.updateTags(b.build().toList())
        assertEquals(listOf(100, 100, 50), queued(e).map { (it["ops"] as List<*>).size })
    }

    @Test
    fun commerceHelpersProps() {
        val e = engine(config { autoTrackAppLifecycle(false) })
        val product = Product(productId = "sku_1", name = "니트", price = 39000.0, quantity = 2, currency = "KRW", category = "top")
        e.track(CommerceEvents.PRODUCT_VIEWED, product.toProps())
        val order = Order(orderId = "o_1", revenue = 78000.0, currency = "KRW", items = listOf(product))
        e.track(CommerceEvents.ORDER_COMPLETED, order.toProps())
        val (viewed, completed) = queued(e)
        assertEquals("product_viewed", viewed["name"])
        assertEquals(
            mapOf("productId" to "sku_1", "name" to "니트", "price" to 39000, "quantity" to 2, "currency" to "KRW", "category" to "top"),
            viewed["props"],
        )
        assertEquals("order_completed", completed["name"])
        val props = completed["props"] as Map<*, *>
        assertEquals("o_1", props["orderId"])
        assertEquals(78000, props["revenue"])
        assertEquals("KRW", props["currency"])
        assertEquals("sku_1", ((props["items"] as List<*>)[0] as Map<*, *>)["productId"])
    }

    // ───────────────────────── 전송 시점 ─────────────────────────

    @Test
    fun flushesWhenBatchSizeReached() {
        val e = engine(config { autoTrackAppLifecycle(false).maxBatchSize(3) })
        e.track("a", null)
        e.track("b", null)
        net.runDue()
        assertEquals(0, transport.byPath("/v1/sdk/batch").size)
        e.track("c", null)
        net.runDue()
        assertEquals(listOf("a", "b", "c"), batches().map { it["name"] })
        assertEquals(0, e.queue.size())
    }

    @Test
    fun flushesOnInterval() {
        val e = engine(config { autoTrackAppLifecycle(false).flushIntervalMs(5_000) })
        e.start()
        net.runDue()
        e.track("a", null)
        net.advance(4_999)
        assertEquals(0, transport.byPath("/v1/sdk/batch").size)
        net.advance(1)
        assertEquals(listOf("a"), batches().map { it["name"] })
        e.track("b", null)
        net.advance(5_000)
        assertEquals(listOf("a", "b"), batches().map { it["name"] })
    }

    @Test
    fun flushesOnBackground() {
        val e = engine(config { autoTrackAppLifecycle(false).autoTrackSessions(false) })
        e.track("a", null)
        e.onBackground()
        net.runDue()
        assertEquals(listOf("a"), batches().map { it["name"] })
    }

    @Test
    fun failedFlushRetriesLater() {
        val e = engine(config { autoTrackAppLifecycle(false) })
        transport.handler = { HttpResponse(500, "{}") }
        e.track("a", null)
        e.flush()
        net.runDue()
        assertEquals(1, e.queue.size())
        transport.handler = { ok() }
        net.advance(1_300)
        assertEquals(0, e.queue.size())
        assertEquals(2, transport.byPath("/v1/sdk/batch").size)
    }

    @Test
    fun queueSurvivesRestartViaFile() {
        val dir = java.nio.file.Files.createTempDirectory("onesdk").toFile()
        try {
            val file = java.io.File(dir, "queue.jsonl")
            transport.failWithNetwork()
            val e1 = engine(config { autoTrackAppLifecycle(false) }, EventQueue(file, 1000, testLogger()))
            e1.track("kept", null)
            e1.flush()
            net.runDue()
            assertEquals(1, e1.queue.size())

            transport.requests.clear() // 실패한 시도 기록은 지운다
            transport.handler = { ok() }
            val e2 = engine(config { autoTrackAppLifecycle(false) }, EventQueue(file, 1000, testLogger()))
            e2.start()
            net.runDue()
            assertEquals(listOf("kept"), batches().map { it["name"] })
        } finally {
            dir.deleteRecursively()
        }
    }

    // ───────────────────────── 세션 · 화면 ─────────────────────────

    @Test
    fun sessionsAcrossTimeout() {
        val e = engine(config { autoTrackAppLifecycle(false).sessionTimeoutMs(60_000).inAppEnabled(false) })
        e.onForeground()
        clock.advance(10_000)
        e.track("x", null)
        e.onBackground()
        clock.advance(30_000)
        e.onForeground() // 같은 세션
        e.onBackground()
        clock.advance(60_001)
        e.onForeground() // 새 세션
        val types = queued(e).map { it["type"] } + batches().map { it["type"] }
        assertEquals(2, types.count { it == "session_start" })
        val end = (queued(e) + batches()).single { it["type"] == "session_end" }
        assertEquals(40_000, end["durationMs"])
    }

    @Test
    fun screensRespectConfig() {
        val off = engine(config { autoTrackAppLifecycle(false).autoTrackScreens(false).inAppEnabled(false) })
        off.onScreen("Main")
        assertEquals(0, off.queue.size())
        // 직접 부른 화면 조회는 자동 수집 설정과 관계없이 보낸다
        off.trackScreen("ProductDetail", mapOf("productId" to "sku_1"))
        off.trackScreen("  ", null)
        val screen = queued(off).single()
        assertEquals("screen", screen["type"])
        assertEquals("ProductDetail", screen["name"])
        assertEquals(mapOf("productId" to "sku_1"), screen["props"])
    }

    // ───────────────────────── 인앱 ─────────────────────────

    private val inAppBody = "{\"messages\":[" +
        "{\"id\":\"iam_dismissed\",\"layout\":\"modal\",\"content\":{\"title\":\"old\"}}," +
        "{\"id\":\"iam_2\",\"layout\":\"bottom_sheet\",\"content\":{\"title\":\"new\"},\"token\":\"t2\"}]}"

    private fun inAppServer() {
        transport.handler = { r -> if (r.path == "/v1/sdk/inapp") HttpResponse(200, inAppBody) else ok() }
    }

    @Test
    fun inAppQueriedAfterTrackAndSkipsDismissed() {
        inAppServer()
        val e = engine(config { autoTrackAppLifecycle(false) })
        e.start()
        DismissStore(store, clock).dismiss("iam_dismissed", 7)
        e.track("cart_viewed", mapOf("total" to 1))
        net.runDue()
        val req = transport.byPath("/v1/sdk/inapp").single()
        assertEquals("Bearer omk_pub_abcdefgh_k", req.headers["Authorization"])
        assertEquals(
            mapOf(
                "deviceId" to e.deviceId, "userId" to null, "platform" to "android",
                "trigger" to mapOf("kind" to "event", "name" to "cart_viewed"), "props" to mapOf("total" to 1),
            ),
            req.json,
        )
        assertEquals(listOf("iam_2"), presented.map { it.id })
    }

    @Test
    fun inAppThrottledPerTrigger() {
        inAppServer()
        val e = engine(config { autoTrackAppLifecycle(false) })
        e.start()
        e.showInApp("promo")
        e.showInApp("promo")
        e.showInApp("other")
        net.runDue()
        assertEquals(2, transport.byPath("/v1/sdk/inapp").size)
        clock.advance(2_000)
        e.showInApp("promo")
        net.runDue()
        assertEquals(3, transport.byPath("/v1/sdk/inapp").size)
        assertEquals(mapOf("kind" to "manual", "name" to "promo"), transport.byPath("/v1/sdk/inapp").last().json["trigger"])
    }

    @Test
    fun appOpenQueryWaitsForStart() {
        inAppServer()
        val e = engine(config { autoTrackAppLifecycle(false) })
        e.onForeground() // start 전
        net.runDue()
        assertEquals(0, transport.byPath("/v1/sdk/inapp").size)
        e.start()
        net.runDue()
        val paths = transport.requests.map { it.path }
        assertTrue(paths.indexOf("/v1/sdk/init") < paths.indexOf("/v1/sdk/inapp"))
        assertEquals(mapOf("kind" to "app_open"), transport.byPath("/v1/sdk/inapp").single().json["trigger"])
    }

    @Test
    fun inAppRespectsPauseAndAutoDisplay() {
        inAppServer()
        val e = engine(config { autoTrackAppLifecycle(false).inAppAutoDisplay(false) })
        e.start()
        e.track("a", null)
        net.runDue()
        assertEquals(0, transport.byPath("/v1/sdk/inapp").size)
        e.showInApp(null) // 수동은 자동 표시 꺼도 된다
        net.runDue()
        assertEquals(1, transport.byPath("/v1/sdk/inapp").size)
        e.inAppPaused = true
        clock.advance(5_000)
        e.showInApp(null)
        net.runDue()
        assertEquals(1, transport.byPath("/v1/sdk/inapp").size)
    }

    // ───────────────────────── optOut · reset ─────────────────────────

    @Test
    fun optOutStopsEverything() {
        val e = engine(config { autoTrackAppLifecycle(false) })
        e.track("before", null)
        e.setOptOut(true)
        assertEquals(0, e.queue.size())
        e.track("after", null)
        e.flush()
        net.advance(60_000)
        assertEquals(0, e.queue.size())
        assertEquals(0, transport.byPath("/v1/sdk/batch").size)
        assertTrue(store.getBoolean(Keys.OPT_OUT, false))

        // 다시 켜면 init 부터
        e.setOptOut(false)
        net.runDue()
        assertEquals(1, transport.byPath("/v1/sdk/init").size)
        e.track("again", null)
        assertEquals(1, e.queue.size())
    }

    @Test
    fun optOutPersistsAcrossStart() {
        store.putBoolean(Keys.OPT_OUT, true)
        val e = engine()
        e.start()
        net.advance(60_000)
        assertEquals(0, transport.requests.size)
        assertTrue(e.optedOut)
    }

    @Test
    fun resetSendsAnonymousIdentify() {
        val e = engine(config { autoTrackAppLifecycle(false) })
        e.setUserId("u1")
        e.reset()
        assertEquals(listOf("u1", null), queued(e).map { it["userId"] })
        assertNull(e.userId)
        // 같은 사용자로 다시 로그인하면 다시 보낸다
        e.setUserId("u1")
        assertEquals(3, e.queue.size())
    }

    @Test
    fun deviceIdIsStable() {
        val id = engine().deviceId
        assertEquals(id, engine().deviceId)
        assertEquals(id, store.getString(Keys.DEVICE_ID))
    }

    // ───────────────────────── 영수증 ─────────────────────────

    @Test
    fun receiptsFlushedWithoutAuth() {
        val e = engine(config { autoTrackAppLifecycle(false) })
        val receipts = ReceiptSender(store, ApiClient(transport, { "https://msg.test" }, null, { "ua" }), clock, SeqIds("r-"), testLogger())
        receipts.add("sig.k", "received")
        e.flush()
        net.runDue()
        val req = transport.byPath("/v1/sdk/receipts").single()
        assertNull(req.headers["Authorization"])
        assertEquals(
            mapOf("receipts" to listOf(mapOf("token" to "sig.k", "event" to "received", "at" to Iso.format(clock.now())))),
            req.json,
        )
        assertEquals(0, receipts.pendingCount())
    }
}
