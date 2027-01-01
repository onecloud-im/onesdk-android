package im.onecloud.onesdk.chat

import im.onecloud.onesdk.chat.FakeChatPlatform.Companion.msg
import im.onecloud.onesdk.chat.FakeChatPlatform.Companion.my
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 글 보내기 · 받기 · 읽음 · 파일 */
class ChatChannelTest {
    private val p = FakeChatPlatform()

    @Test
    fun sendShowsPendingThenSavedMessageOnce() {
        val (_, c) = p.opened(listOf(msg(1)))
        p.routes["POST /rooms/c1/messages"] = { mapOf("message" to msg(2, it.body?.get("text") as String, "kim")) }
        p.hold = true
        val got = Got<ChatMessage>()
        c.send("안녕", ChatSendOptions(replyTo = 1), got)
        assertEquals(0L, c.messages[1].seq)
        assertEquals(ChatSendState.SENDING, c.messages[1].local?.state)
        p.release()
        p.last("c1").event("batch", mapOf("messages" to listOf(msg(2, "안녕", "kim"))), 2)
        assertEquals(listOf(1L, 2L), c.messages.map { it.seq })
        assertNull(c.messages[1].local)
        assertEquals(2L, got.value?.seq)
        val call = p.at("POST /rooms/c1/messages").single()
        assertEquals("ch-c1-1", call.token)
        assertEquals(setOf("text", "replyTo", "clientId"), call.body?.keys)
    }

    @Test
    fun failedMessageStaysAndRetriesWithSameClientId() {
        val (_, c) = p.opened()
        p.routes["POST /rooms/c1/messages"] = { p.refuse(429, "CHAT_RATE_LIMITED", mapOf("retryAfterSec" to 3)) }
        val got = Got<ChatMessage>()
        c.send("하나", callback = got)
        c.send("둘")
        assertEquals(3, got.error?.retryAfterSec)
        assertEquals(listOf(ChatSendState.FAILED, ChatSendState.FAILED), c.messages.map { it.local?.state })
        c.discard(c.messages[1])
        // 다시 붙어도 보내지 못한 글은 남는다
        p.last("c1").init(listOf(msg(1)))
        assertEquals(listOf("글 1", "하나"), c.messages.map { it.text })
        p.routes["POST /rooms/c1/messages"] = { mapOf("message" to msg(2, "하나", "kim")) }
        c.retry(c.messages[1])
        val ids = p.at("POST /rooms/c1/messages").map { it.body?.get("clientId") }
        assertEquals(ids[0], ids[2])
        assertNotEquals(ids[0], ids[1])
        assertEquals(listOf(1L, 2L), c.messages.map { it.seq })
    }

    @Test
    fun queuedMessageIsAskedAgainWithSameClientId() {
        val (_, c) = p.opened()
        p.routes["POST /rooms/c1/messages"] = { mapOf("message" to null, "queued" to true) }
        val got = Got<ChatMessage>()
        c.send("하나", callback = got)
        assertEquals(listOf(ChatSendState.SENDING), c.messages.map { it.local?.state })
        p.routes["POST /rooms/c1/messages"] = { mapOf("message" to msg(1, "하나", "kim")) }
        p.advance(2_000)
        assertEquals(1L, got.value?.seq)
        val ids = p.at("POST /rooms/c1/messages").map { it.body?.get("clientId") }
        assertEquals(listOf(ids[0], ids[0]), ids)
        assertEquals(listOf(1L), c.messages.map { it.seq })
        // 끝내 저장되지 않으면 실패로 남는다
        p.routes["POST /rooms/c1/messages"] = { mapOf("message" to null, "queued" to true) }
        c.send("둘", callback = got)
        p.advance(31_000)
        assertEquals("CHAT_QUEUED", got.error?.code)
    }

    @Test
    fun sendRenewsChannelTokenOnUnauthorized() {
        val (_, c) = p.opened()
        p.routes["POST /rooms/c1/messages"] = { if (it.token == "ch-c1-1") p.refuse(401) else mapOf("message" to msg(1)) }
        c.send("안녕")
        assertEquals(listOf<String?>("ch-c1-1", "ch-c1-2"), p.at("POST /rooms/c1/messages").map { it.token })
        assertEquals(1L, c.messages.single().seq)
    }

    @Test
    fun followsEditsDeletesAndClear() {
        val (_, c) = p.opened(listOf(msg(1), msg(2), msg(3)))
        val heard = mutableListOf<Long>()
        c.addListener(object : ChatChannelListener() {
            override fun onMessage(channel: ChatChannel, message: ChatMessage) {
                heard.add(message.seq)
            }
        })
        p.last("c1").event("batch", mapOf("messages" to listOf(msg(3), msg(4))), 4)
        assertEquals(listOf(4L), heard)
        p.last("c1").event("updated", mapOf("messages" to listOf(msg(2, "고침"), msg(99))))
        p.last("c1").event("deleted", mapOf("seqs" to listOf(3)))
        assertEquals(listOf("글 1", "고침", "글 4"), c.messages.map { it.text })
        p.last("c1").event("cleared", mapOf("seq" to 2))
        assertEquals(listOf(4L), c.messages.map { it.seq })
        assertFalse(c.hasMore)
    }

    @Test
    fun loadsOlderPageOnce() {
        val (_, c) = p.opened((11..60).map { msg(it) })
        p.routes["GET /channels/c1/messages"] = { mapOf("items" to (1..10).map { msg(it) }, "mine" to mapOf("3" to listOf("👍"))) }
        p.hold = true
        val got = Got<Unit>()
        c.loadOlder(got)
        c.loadOlder(got)
        p.release()
        assertEquals(2, got.count)
        assertEquals(1, p.at("GET /channels/c1/messages?limit=50&before=11").size)
        assertEquals(60, c.messages.size)
        assertEquals(listOf("👍"), c.messages[2].mine)
        assertFalse(c.hasMore)
    }

    @Test
    fun trimsLongListAndCanLoadItAgain() {
        val (_, c) = p.opened(listOf(msg(1)))
        assertFalse(c.hasMore)
        p.last("c1").event("batch", mapOf("messages" to (2..601).map { msg(it) }), 601)
        assertEquals(500, c.messages.size)
        assertEquals(102L, c.messages.first().seq)
        assertTrue(c.hasMore)
    }

    @Test
    fun hidesMessagesFromBeforeRejoining() {
        val (_, c) = p.opened(listOf(msg(1), msg(2), msg(3)), my(2, 1, fromSeq = 2))
        assertEquals(listOf(3L), c.messages.map { it.seq })
    }

    @Test
    fun reactionShowsAtOnceAndRollsBackWhenRefused() {
        val (_, c) = p.opened(listOf(msg(1, reactions = mapOf("👍" to 1))))
        // 처음 붙을 때 내가 누른 반응을 따로 받아 온다 — 여기서는 빈 목록
        assertEquals(1, p.calls.count { it.path.startsWith("/channels/c1/messages") })
        c.react(1, "👍")
        assertEquals(mapOf("👍" to 2), c.messages[0].reactions)
        assertEquals(listOf("👍"), c.messages[0].mine)
        p.routes["DELETE /channels/c1/messages/1/reactions/%F0%9F%91%8D"] = { p.refuse(403, "CHAT_FROZEN") }
        val got = Got<Unit>()
        c.react(1, "👍", on = false, callback = got)
        assertEquals("CHAT_FROZEN", got.error?.code)
        assertEquals(mapOf("👍" to 2), c.messages[0].reactions)
        assertEquals(listOf("👍"), c.messages[0].mine)
    }

    @Test
    fun readMarksAreGatheredAndResentAfterFailure() {
        val (client, c) = p.opened(listOf(msg(1), msg(2), msg(3)), my(0, 3))
        assertEquals(3L, client.unread.messages)
        p.routes["POST /channels/c1/read"] = { p.refuse(503) }
        c.markRead(1)
        c.markRead(3)
        c.markRead(2)
        assertEquals(0L, client.unread.messages)
        // 아직 보내지 못했는데 서버의 옛 값이 와도 되돌리지 않는다
        c.refresh()
        assertEquals(0L, c.info.my?.unread)
        p.advance(400)
        assertEquals(listOf(3), p.at("POST /channels/c1/read").map { it.body?.get("seq") })
        p.routes.remove("POST /channels/c1/read")
        repeat(2) {
            c.markRead()
            p.advance(400)
        }
        assertEquals(2, p.at("POST /channels/c1/read").size)
    }

    @Test
    fun typingIsLimitedAndExpires() {
        val (_, c) = p.opened()
        c.sendTyping()
        c.sendTyping()
        p.advance(3_000)
        c.sendTyping()
        assertEquals(2, p.at("POST /rooms/c1/typing").size)
        p.last("c1").event("typing", mapOf("userId" to "kim", "name" to "김하늘"))
        p.last("c1").event("typing", mapOf("userId" to "lee", "name" to "이서준"))
        assertEquals(listOf("lee"), c.typing.map { it.id })
        p.advance(6_000)
        assertTrue(c.typing.isEmpty())
        p.last("c1").event("typing", mapOf("userId" to "lee", "name" to "이서준"))
        p.last("c1").event("batch", mapOf("messages" to listOf(msg(1))), 1)
        assertTrue(c.typing.isEmpty())
    }

    @Test
    fun uploadsFileAndRemembersItsUrl() {
        val (_, c) = p.opened()
        p.routes["POST /channels/c1/files"] = {
            mapOf("file" to mapOf("key" to "chat/c1/a", "name" to "a.jpg", "type" to "image/jpeg", "size" to 3), "upload" to mapOf("url" to "https://bucket.test/a", "headers" to mapOf("x-a" to "1")))
        }
        val got = Got<ChatFile>()
        val ratios = mutableListOf<Double>()
        c.upload(ChatUpload("a.jpg", "image/jpeg", 3) { byteArrayOf(1, 2, 3).inputStream() }, { ratios.add(it) }, got)
        assertEquals(ChatFile("chat/c1/a", null, "a.jpg", "image/jpeg", 3), got.value)
        assertEquals(listOf("https://bucket.test/a" to mapOf("Content-Type" to "image/jpeg", "x-a" to "1")), p.uploads)
        assertEquals(listOf(1.0), ratios)
        p.routes["GET /channels/c1/files"] = { mapOf("url" to "https://bucket.test/view", "expiresIn" to 100) }
        val url = Got<String>()
        repeat(2) { c.fileUrl(got.value!!, url) }
        assertEquals("https://bucket.test/view", url.value)
        assertEquals(1, p.at("GET /channels/c1/files?key=chat%2Fc1%2Fa").size)
    }

    @Test
    fun keepsCallStateInInfo() {
        val (_, c) = p.opened()
        p.last("c1").event("call", mapOf("callId" to "k1", "active" to true, "count" to 1, "startedBy" to "lee"))
        assertEquals("k1", c.info.call?.id)
        p.last("c1").event("call", mapOf("callId" to "k1", "active" to false, "reason" to "ended"))
        assertNull(c.info.call)
    }

    @Test
    fun permissionsAndTranslation() {
        val (_, c) = p.opened()
        // 모르는 권한은 버린다
        assertEquals(setOf(ChatPermission.MESSAGE_SEND, ChatPermission.MESSAGE_TRANSLATE), c.info.permissions)
        assertEquals(false, c.can(ChatPermission.MESSAGE_MODERATE))
        p.routes["POST /channels/c1/translations"] = { mapOf("target" to "en", "items" to listOf(mapOf("seq" to 3, "text" to "Hello", "source" to "ko"))) }
        val got = Got<List<ChatTranslation>>()
        c.translate(listOf(3L), "en", got)
        assertEquals(listOf(ChatTranslation(3, "Hello", "ko")), got.value)
    }
}
