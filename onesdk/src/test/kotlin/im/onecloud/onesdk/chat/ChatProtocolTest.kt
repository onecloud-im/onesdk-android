package im.onecloud.onesdk.chat

import im.onecloud.onesdk.chat.FakeChatPlatform.Companion.CUSTOMER_TOKEN
import im.onecloud.onesdk.chat.FakeChatPlatform.Companion.HOST
import im.onecloud.onesdk.chat.FakeChatPlatform.Companion.NOW
import im.onecloud.onesdk.chat.FakeChatPlatform.Companion.userToken
import im.onecloud.onesdk.internal.chat.ChatApi
import im.onecloud.onesdk.internal.chat.ChatTokens
import im.onecloud.onesdk.internal.chat.FrameParser
import im.onecloud.onesdk.internal.chat.RoomSocket
import im.onecloud.onesdk.internal.chat.mergeMessages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 조각 나누기 · 글 합치기 · 토큰 */
class ChatProtocolTest {
    private fun parse(vararg chunks: String): List<String> {
        val p = FrameParser()
        return chunks.flatMap { p.push(it) }.map { "${it.id}|${it.event}|${it.data}" }
    }

    @Test
    fun eventsSplitAcrossFramesAreJoined() {
        val text = "id: 7\nevent: batch\ndata: {\"messages\":[]}\n\n"
        for (i in 1 until text.length) {
            assertEquals(listOf("7|batch|{\"messages\":[]}"), parse(text.substring(0, i), text.substring(i)))
        }
        assertEquals(1, parse(*text.map { it.toString() }.toTypedArray()).size)
    }

    @Test
    fun manyEventsInOneFrameAreSplitAndHeartbeatsDropped() {
        val got = parse("retry: 1000\n\n: heartbeat\n\nevent: a\ndata: 1\n\nevent: b\ndata:2\ndata: 3\n\nevent: c")
        assertEquals(listOf("null|a|1", "null|b|2\n3"), got)
    }

    private fun m(seq: Long, text: String = "", mine: List<String> = emptyList(), local: ChatLocal? = null) =
        ChatMessage(seq, "text", text, "", mine = mine, local = local)

    @Test
    fun mergeOrdersBySeqReplacesAndKeepsPendingLast() {
        val pending = m(0, local = ChatLocal("x", ChatSendState.SENDING))
        val out = mergeMessages(listOf(m(2), m(4), pending), listOf(m(3), m(1), m(4, "고침")))
        assertEquals(listOf(1L, 2L, 3L, 4L, 0L), out.map { it.seq })
        assertEquals("고침", out[3].text)
    }

    @Test
    fun mergeKeepsMyReactionsUnlessServerTellsThem() {
        val old = listOf(m(1, mine = listOf("👍")))
        assertEquals(listOf("👍"), mergeMessages(old, listOf(m(1)))[0].mine)
        assertEquals(emptyList<String>(), mergeMessages(old, listOf(m(1)), keepMine = false)[0].mine)
    }

    @Test
    fun backoffDoublesUpToTwentySeconds() {
        assertEquals(listOf(500L, 1_000L, 2_000L, 16_000L, 20_000L, 20_000L), listOf(0, 1, 2, 5, 6, 60).map { RoomSocket.backoffMs(it, 1.0) })
        assertEquals(250L, RoomSocket.backoffMs(0, 0.0))
    }

    @Test
    fun readsExpiryAndKid() {
        assertEquals(1_767_312_000_000L, ChatTokens.expiryOf(CUSTOMER_TOKEN))
        assertEquals(NOW + 3_600_000L, ChatTokens.expiryOf(userToken()))
        assertEquals(0L, ChatTokens.expiryOf("알 수 없는 값"))
        assertTrue(ChatTokens.isCustomerToken(CUSTOMER_TOKEN))
        assertFalse(ChatTokens.isCustomerToken(userToken()))
        assertEquals(NOW, ChatTokens.isoToMillis("2027-01-01T00:00:00.123Z"))
        assertEquals(0L, ChatTokens.isoToMillis("어제"))
    }

    @Test
    fun customerTokenIsExchangedOnce() {
        val p = FakeChatPlatform()
        p.routes["POST /auth/token"] = { mapOf("token" to userToken(1)) }
        val api = ChatApi(p, HOST, "kim", { CUSTOMER_TOKEN }, true)
        p.hold = true
        repeat(2) { api.request("GET", "/me", done = { _: Result<Unit> -> }) { } }
        p.release()
        assertEquals(listOf(CUSTOMER_TOKEN), p.at("POST /auth/token").map { it.body?.get("token") })
        assertEquals(listOf<String?>(null), p.at("POST /auth/token").map { it.token })
        assertEquals(listOf(userToken(1), userToken(1)), p.at("GET /me").map { it.token })
    }

    @Test
    fun tokenIsRenewedOneMinuteBeforeItEnds() {
        val p = FakeChatPlatform()
        var n = 0
        val api = ChatApi(p, HOST, "kim", { userToken(++n, exp = p.clock.now() / 1000 + 120) }, true)
        api.userToken.get { }
        p.advance(59_000)
        api.userToken.get { }
        assertEquals(1, n)
        p.advance(2_000)
        api.userToken.get { }
        assertEquals(2, n)
    }

    @Test
    fun unauthorizedRefreshesTokenOnlyOnce() {
        val p = FakeChatPlatform()
        var n = 0
        p.routes["GET /me"] = { p.refuse(401, "INVALID_CHAT_TOKEN") }
        var error: Throwable? = null
        ChatApi(p, HOST, "kim", { userToken(++n) }, true).request("GET", "/me", done = { r: Result<Unit> -> error = r.exceptionOrNull() }) { }
        assertEquals(401, (error as ChatException).status)
        assertEquals("INVALID_CHAT_TOKEN", (error as ChatException).code)
        assertEquals(listOf(userToken(1), userToken(2)), p.at("GET /me").map { it.token })
        // 고정된 토큰은 새로 받을 수 없다
        p.calls.clear()
        ChatApi(p, HOST, "kim", { "fixed" }, false).request("GET", "/me", done = { _: Result<Unit> -> }) { }
        assertEquals(1, p.calls.size)
    }

    @Test
    fun queryIsEncodedAndSkipsNull() {
        assertEquals("?q=%EA%B0%80%20%26&before=3", ChatApi.queryString(linkedMapOf("q" to "가 &", "before" to 3, "cursor" to null)))
        assertEquals("", ChatApi.queryString(emptyMap()))
    }
}
