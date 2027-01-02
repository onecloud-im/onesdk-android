package im.onecloud.onesdk.chat

import im.onecloud.onesdk.chat.FakeChatPlatform.Companion.channel
import im.onecloud.onesdk.chat.FakeChatPlatform.Companion.msg
import im.onecloud.onesdk.chat.FakeChatPlatform.Companion.my
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 연결 · 채널 목록 · 안 읽은 수 */
class ChatClientTest {
    private val p = FakeChatPlatform()

    // ───────── 다시 붙기 ─────────

    @Test
    fun resumesFromLastSeqAfterDisconnect() {
        val (_, c) = p.opened(listOf(msg(1), msg(2)))
        assertEquals("wss://chat.test/api/v1/chat/v1/rooms/c1/realtime", p.last("c1").url)
        assertEquals(listOf(mapOf("token" to "ch-c1-1")), p.last("c1").sent)
        p.last("c1").event("batch", mapOf("messages" to listOf(msg(3))), 3)
        p.last("c1").lose()
        assertEquals(ChatConnectionStatus.RETRYING, c.status)
        assertTrue(p.live("c1").isEmpty())
        val heard = mutableListOf<Long>()
        c.addListener(object : ChatChannelListener() {
            override fun onMessage(channel: ChatChannel, message: ChatMessage) {
                heard.add(message.seq)
            }
        })
        p.advance(500)
        p.last("c1").init(listOf(msg(4)), resumed = true)
        assertEquals(3, p.last("c1").sent[0]["after"])
        assertEquals(listOf(1L, 2L, 3L, 4L), c.messages.map { it.seq })
        assertEquals(listOf(4L), heard)
    }

    @Test
    fun backoffStartsOverAfterInit() {
        p.opened()
        for (wait in listOf(500L, 1_000L, 2_000L)) {
            p.last("c1").lose()
            p.advance(wait - 1)
            assertTrue(p.live("c1").isEmpty())
            p.advance(1)
            assertEquals(1, p.live("c1").size)
        }
        p.last("c1").init()
        p.last("c1").lose()
        p.advance(500)
        assertEquals(1, p.live("c1").size)
    }

    @Test
    fun silenceForFiftySecondsReconnects() {
        p.opened()
        val first = p.last("c1")
        p.advance(40_000)
        first.raw(": heartbeat\n\n")
        p.advance(49_000)
        assertFalse(first.closed)
        p.advance(1_000)
        assertTrue(first.closed)
    }

    @Test
    fun unauthorizedSocketRetriesOnceThenStops() {
        val (_, c) = p.opened()
        val closed = mutableListOf<String>()
        c.addListener(object : ChatChannelListener() {
            override fun onClosed(channel: ChatChannel, error: ChatException) {
                closed.add("${error.status} ${error.code}")
            }
        })
        p.last("c1").event("realtime-error", mapOf("status" to 401, "code" to "INVALID_VIEWER_TOKEN"))
        p.advance(500)
        p.last("c1").open()
        assertEquals("ch-c1-2", p.last("c1").sent[0]["token"])
        p.last("c1").event("realtime-error", mapOf("status" to 401, "code" to "INVALID_VIEWER_TOKEN"))
        p.advance(60_000)
        assertTrue(p.live("c1").isEmpty())
        assertEquals(ChatConnectionStatus.STOPPED, c.status)
        assertEquals(listOf("401 INVALID_VIEWER_TOKEN"), closed)
    }

    @Test
    fun serverErrorsRetryAndOtherClientErrorsStop() {
        val (_, c) = p.opened()
        for (status in listOf(429, 503)) {
            p.last("c1").event("realtime-error", mapOf("status" to status, "code" to "X"))
            assertEquals(ChatConnectionStatus.RETRYING, c.status)
            p.advance(1_000)
            assertEquals(1, p.live("c1").size)
        }
        p.last("c1").event("realtime-error", mapOf("status" to 403, "code" to "CHAT_BANNED"))
        assertEquals(ChatConnectionStatus.STOPPED, c.status)
        // 다시 열 수 있다
        val again = Got<Unit>()
        c.open(again)
        p.last("c1").init()
        assertEquals(1, again.count)
        assertNull(again.error)
    }

    @Test
    fun wakeConnectsAtOnceButKeepsLiveConnection() {
        p.opened()
        p.last("c1").lose()
        p.wake!!()
        assertEquals(1, p.live("c1").size)
        p.last("c1").init()
        val now = p.last("c1")
        p.wake!!()
        assertSame(now, p.last("c1"))
        // 뒤에 있는 동안 타이머는 멈추고 시계만 간다
        p.clock.advance(30_000)
        p.wake!!()
        assertTrue(now.closed)
        assertEquals(1, p.live("c1").size)
    }

    @Test
    fun closeCountsOpensAndDisconnectClosesEverything() {
        val (client, c) = p.opened()
        c.open()
        c.close()
        assertEquals(1, p.live("c1").size)
        c.close()
        assertEquals(ChatConnectionStatus.STOPPED, c.status)
        c.open()
        client.disconnect()
        p.advance(60_000)
        assertTrue(p.sockets.all { it.closed })
        assertNull(p.wake)
    }

    @Test
    fun closingBeforeReadyEndsOpen() {
        val c = p.connected(channel("c1")).channels.single()
        val got = Got<Unit>()
        c.open(got)
        c.close()
        assertEquals("CLOSED", got.error?.code)
    }

    // ───────── 사용자 · 목록 ─────────

    @Test
    fun refusesTokenOfAnotherUser() {
        val got = Got<ChatMe>()
        p.client(userId = "lee").connect(got)
        assertEquals("USER_MISMATCH", got.error?.code)
        assertTrue(p.sockets.isEmpty())
    }

    @Test
    fun disconnectWhileConnectingEndsConnectAndCanConnectAgain() {
        val client = p.client()
        val first = Got<ChatMe>()
        p.hold = true
        client.connect(first)
        client.disconnect()
        assertEquals("DISCONNECTED", first.error?.code)
        p.release()
        assertTrue(p.sockets.isEmpty())
        val again = Got<ChatMe>()
        client.connect(again)
        client.connect(again)
        p.last("inbox1").init()
        assertEquals("kim", again.value?.id)
        assertEquals(2, again.count)
        assertEquals(1, p.sockets.size)
        assertEquals(1, first.count)
    }

    @Test
    fun networkFailureEndsConnect() {
        p.routes["GET /me"] = { p.offline() }
        val got = Got<ChatMe>()
        p.client().connect(got)
        assertEquals(0, got.error?.status)
        assertEquals("NETWORK", got.error?.code)
    }

    @Test
    fun countsUnreadAndSortsByRecent() {
        val client = p.connected(channel("a", seq = 3, my = my(1, 2)), channel("b", my = my(0, 0, muted = true)))
        assertEquals(ChatUnread(1, 2), client.unread)
        val notified = mutableListOf<Boolean>()
        client.addListener(object : ChatClientListener() {
            override fun onNotification(channel: ChatChannel, mentioned: Boolean) {
                notified.add(mentioned)
            }
        })
        fun say(id: String, seq: Int, user: String, mentioned: Boolean = false) {
            p.last("inbox1").event("inbox", mapOf("channelId" to id, "reason" to "message", "seq" to seq, "mentioned" to mentioned, "lastMessage" to mapOf("seq" to seq, "text" to "안녕", "userId" to user, "at" to "2027-01-01T00:0$seq:00.000Z")))
            p.advance(0)
        }
        say("b", 5, "lee", mentioned = true)
        assertEquals(listOf("b", "a"), client.channels.map { it.id })
        // 알림을 끈 채널은 채널 수에만 들어간다
        assertEquals(ChatUnread(2, 2), client.unread)
        assertEquals(5L, client.channels[0].info.my?.unread)
        assertEquals(true, client.channels[0].info.my?.mentioned)
        // 내가 쓴 글은 읽은 것이다
        say("a", 6, "kim")
        say("a", 6, "lee")
        say("a", 4, "lee")
        assertEquals("kim", client.channels[0].info.lastMessage?.userId)
        assertEquals(6L, client.channels[0].info.my?.readSeq)
        assertEquals(ChatUnread(1, 0), client.unread)
        assertEquals(listOf(true), notified)
        p.last("inbox1").event("inbox", mapOf("channelId" to "b", "reason" to "read", "seq" to 5))
        assertEquals(ChatUnread(0, 0), client.unread)
    }

    @Test
    fun addsUnknownChannelAndRemovesLeftOne() {
        val client = p.connected()
        p.routes["GET /channels/new"] = { channel("new", seq = 1, my = my(0, 1)) }
        p.last("inbox1").event("inbox", mapOf("channelId" to "new", "reason" to "message", "seq" to 1, "lastMessage" to mapOf("seq" to 1, "userId" to "lee")))
        assertEquals(listOf("new"), client.channels.map { it.id })
        p.last("inbox1").event("inbox", mapOf("channelId" to "new", "reason" to "left"))
        assertTrue(client.channels.isEmpty())
    }

    @Test
    fun ringsOncePerCall() {
        val client = p.connected(channel("a"))
        val rang = mutableListOf<String>()
        client.addListener(object : ChatClientListener() {
            override fun onCall(call: ChatIncomingCall) {
                rang.add("${call.callId}:${call.video}:${call.from.id}")
            }
        })
        // 끊긴 사이에 걸려 온 전화
        val from = mapOf("id" to "lee", "name" to "이서준")
        p.serve(channel("a", call = mapOf("id" to "k1", "startedAt" to "", "startedBy" to "lee", "ringing" to mapOf("video" to true, "from" to from))))
        p.last("inbox1").lose()
        p.advance(500)
        p.last("inbox1").init()
        p.last("inbox1").event("inbox", mapOf("channelId" to "a", "reason" to "call", "callId" to "k1", "video" to true, "from" to from))
        p.last("inbox1").event("inbox", mapOf("channelId" to "a", "reason" to "call", "callId" to "k2", "video" to false, "from" to from))
        assertEquals(listOf("k1:true:lee", "k2:false:lee"), rang)
    }

    @Test
    fun blockAndMuteUpdateMe() {
        val client = p.connected()
        client.block("lee")
        client.muteUser("park")
        assertEquals(listOf("lee"), client.me?.blocked)
        assertEquals(listOf("park"), client.me?.mutes)
        client.unblock("lee")
        client.unmuteUser("park")
        assertEquals(emptyList<String>(), client.me?.blocked)
        assertEquals(emptyList<String>(), client.me?.mutes)
        assertEquals(1, p.at("DELETE /me/blocks/lee").size)
    }

    @Test
    fun createSendsOnlyGivenFieldsAndFindFallsBackToOpenChannels() {
        val client = p.connected()
        p.routes["POST /channels"] = { channel("d1") }
        val made = Got<ChatChannel>()
        client.direct("lee", made)
        assertEquals(mapOf("type" to "direct", "userIds" to listOf("lee")), p.at("POST /channels")[0].body)
        assertSame(made.value, client.channels.single())
        p.routes["GET /channels?key=k&limit=1&type=open"] = { mapOf("items" to listOf(channel("open1", my = null))) }
        val found = Got<ChatChannel>()
        client.channelByKey("k", found)
        assertEquals("open1", found.value?.id)
    }

    // ───────── 고정 · 보관 · 찾기 ─────────

    @Test
    fun starredFirstAndArchivedHidden() {
        val c = p.connected(channel("c1"), channel("c2"), channel("c3", my = my(0, 0) + ("starred" to true)))
        assertEquals(listOf("c3", "c1", "c2"), c.channels.map { it.id })
        val second = c.channels[2]
        second.star()
        p.advance(0)
        assertEquals(mapOf("starred" to true), p.at("PATCH /channels/c2/members/kim").single().body)
        assertEquals("c1", c.channels.last().id)
        second.archive()
        second.mute(true)
        p.advance(0)
        assertEquals(listOf("c3", "c1"), c.channels.map { it.id })
        assertEquals(listOf(true, true, true), second.info.my!!.let { listOf(it.starred, it.archived, it.muted) })
        // 거절되면 그대로다
        p.routes["PATCH /channels/c1/members/kim"] = { p.refuse(403) }
        val got = Got<Unit>()
        c.channels.last().archive(true, got)
        p.advance(0)
        assertEquals(403, got.error?.status)
        assertEquals(2, c.channels.size)
    }

    @Test
    fun followsListChangesFromAnotherDevice() {
        val c = p.connected(channel("c1"), channel("c2"))
        val first = c.channels.first()
        p.routes["GET /channels/c1"] = { channel("c1", my = my(0, 0) + ("archived" to true)) }
        p.last("inbox1").event("inbox", mapOf("channelId" to "c1", "reason" to "my"))
        p.advance(0)
        assertEquals(listOf("c2"), c.channels.map { it.id })
        p.routes["GET /channels/c1"] = { channel("c1", my = my(0, 0) + ("starred" to true)) }
        p.last("inbox1").event("inbox", mapOf("channelId" to "c1", "reason" to "my"))
        p.advance(0)
        assertEquals(listOf("c1", "c2"), c.channels.map { it.id })
        assertSame(first, c.channels.first())
    }

    @Test
    fun loadsArchivedAndSearchesEverywhere() {
        val c = p.connected(channel("c1"))
        p.routes["GET /channels?archived=true&limit=50"] = { mapOf("items" to listOf(channel("c9", my = my(0, 0) + ("archived" to true))), "nextCursor" to "n") }
        val archived = Got<ChatPage<ChatChannel>>()
        c.archivedChannels(callback = archived)
        p.advance(0)
        assertEquals("c9", archived.value?.items?.single()?.id)
        assertEquals("n", archived.value?.nextCursor)
        assertEquals(listOf("c1"), c.channels.map { it.id })
        p.routes["GET /me/search"] = { mapOf("items" to listOf(mapOf("channel" to channel("c1"), "messages" to listOf(msg(3)), "hasMore" to true)), "nextCursor" to null, "partial" to true) }
        val found = Got<ChatSearchResult>()
        c.search("제주", callback = found)
        val hit = found.value!!.items.single()
        assertSame(c.channels.single(), hit.channel)
        assertEquals(listOf(3L), hit.messages.map { it.seq })
        assertTrue(hit.hasMore && found.value!!.partial)
        assertNull(found.value?.nextCursor)
    }
}
