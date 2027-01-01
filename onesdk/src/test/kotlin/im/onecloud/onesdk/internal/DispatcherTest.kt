package im.onecloud.onesdk.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class DispatcherTest {
    private val clock = FakeClock()
    private val transport = FakeTransport()
    private val queue = EventQueue(null, 1000, testLogger())
    private val api = ApiClient(transport, { "https://msg.test/" }, "omk_pub_abcdefgh_x", { "ua-test" })
    private val dispatcher = Dispatcher(queue, api, clock, Backoff(Random(1)), { "dev-1" }, testLogger())

    private fun fill(n: Int) = (1..n).forEach { queue.add(linkedMapOf("id" to "i$it", "type" to "track", "ts" to "t", "name" to "e$it")) }

    @Test
    fun sendsBatchWithEnvelopeAndHeaders() {
        fill(3)
        val r = dispatcher.flush()
        assertTrue(r is FlushResult.Done)
        assertEquals(0, queue.size())
        val req = transport.requests.single()
        assertEquals("https://msg.test/v1/sdk/batch", req.url)
        assertEquals("Bearer omk_pub_abcdefgh_x", req.headers["Authorization"])
        assertEquals("application/json; charset=utf-8", req.headers["Content-Type"])
        assertEquals("ua-test", req.headers["User-Agent"])
        assertEquals("dev-1", req.json["deviceId"])
        assertEquals(Iso.format(clock.now()), req.json["sentAt"])
        assertEquals(listOf("i1", "i2", "i3"), req.items.map { it["id"] })
        assertEquals("e2", req.items[1]["name"])
    }

    @Test
    fun splitsByMaxBatchSize() {
        dispatcher.maxBatchSize = 2
        fill(5)
        dispatcher.flush()
        assertEquals(listOf(2, 2, 1), transport.requests.map { it.items.size })
        assertEquals(0, queue.size())
    }

    @Test
    fun serverErrorKeepsItemsAndBacksOff() {
        fill(2)
        transport.handler = { HttpResponse(503, "{}") }
        val r1 = dispatcher.flush() as FlushResult.Retry
        assertTrue(r1.delayMs in 800L..1200L)
        assertEquals(2, queue.size())

        // 백오프 중에는 보내지 않는다
        val waiting = dispatcher.flush()
        assertTrue(waiting is FlushResult.Waiting)
        assertEquals(1, transport.requests.size)

        clock.advance(r1.delayMs)
        val r2 = dispatcher.flush() as FlushResult.Retry
        assertTrue(r2.delayMs in 1600L..2400L)
        assertEquals(2, dispatcher.attempt)

        clock.advance(r2.delayMs)
        transport.handler = { ok() }
        assertTrue(dispatcher.flush() is FlushResult.Done)
        assertEquals(0, queue.size())
        assertEquals(0, dispatcher.attempt)
    }

    @Test
    fun networkErrorRetries() {
        fill(1)
        transport.failWithNetwork()
        val r = dispatcher.flush()
        assertTrue(r is FlushResult.Retry)
        assertEquals(1, queue.size())
    }

    @Test
    fun rateLimitUsesRetryAfter() {
        fill(1)
        transport.handler = { HttpResponse(429, "{}", mapOf("Retry-After" to "30")) }
        val r = dispatcher.flush() as FlushResult.Retry
        assertEquals(30_000L, r.delayMs)
        assertEquals(clock.now() + 30_000L, dispatcher.nextAttemptAt)
        assertEquals(1, queue.size())
    }

    @Test
    fun clientErrorDropsBatchAndContinues() {
        dispatcher.maxBatchSize = 1
        fill(2)
        var calls = 0
        transport.handler = {
            calls++
            if (calls == 1) HttpResponse(400, "{\"error\":{\"code\":\"invalid_request\",\"message\":\"bad\"}}") else ok()
        }
        val r = dispatcher.flush()
        assertTrue(r is FlushResult.Done)
        assertEquals(0, queue.size())
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun rejectedItemsAreNotResent() {
        fill(2)
        transport.handler = { ok("{\"accepted\":1,\"rejected\":[{\"id\":\"i2\",\"code\":\"invalid_request\",\"message\":\"x\"}]}") }
        dispatcher.flush()
        assertEquals(0, queue.size())
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun emptyQueueSendsNothing() {
        assertTrue(dispatcher.flush() is FlushResult.Done)
        assertEquals(0, transport.requests.size)
    }
}

class BackoffTest {
    @Test
    fun exponentialWithJitterAndCap() {
        val b = Backoff(Random(42))
        repeat(50) {
            assertTrue(b.delayMs(1) in 800L..1200L)
            assertTrue(b.delayMs(2) in 1600L..2400L)
            assertTrue(b.delayMs(3) in 3200L..4800L)
            // 최대 5분 ± 20%
            assertTrue(b.delayMs(30) in 240_000L..360_000L)
            assertTrue(b.delayMs(1000) in 240_000L..360_000L)
        }
    }

    @Test
    fun parsesRetryAfter() {
        assertEquals(5_000L, Backoff.retryAfterMs("5", 0L))
        assertEquals(null, Backoff.retryAfterMs("", 0L))
        assertEquals(null, Backoff.retryAfterMs("soon", 0L))
        assertEquals(null, Backoff.retryAfterMs("-1", 0L))
        // HTTP 날짜
        val now = 1_700_000_000_000L // 2023-11-14T22:13:20Z
        assertEquals(10_000L, Backoff.retryAfterMs("Tue, 14 Nov 2023 22:13:30 GMT", now))
    }
}
