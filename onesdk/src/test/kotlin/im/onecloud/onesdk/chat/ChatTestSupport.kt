package im.onecloud.onesdk.chat

import im.onecloud.onesdk.internal.Cancelable
import im.onecloud.onesdk.internal.FakeClock
import im.onecloud.onesdk.internal.HttpResponse
import im.onecloud.onesdk.internal.Json
import im.onecloud.onesdk.internal.ManualRunner
import im.onecloud.onesdk.internal.TaskRunner
import im.onecloud.onesdk.internal.chat.ChatPlatform
import im.onecloud.onesdk.internal.chat.ChatSocket
import java.io.IOException
import java.util.Base64

internal class ChatCall(val method: String, val path: String, val token: String?, val body: Map<String, Any?>?)

internal class FakeChatSocket(val url: String, private val listener: ChatSocket.Listener) : ChatSocket {
    val sent = mutableListOf<Map<String, Any?>>()
    var closed = false
    val room: String get() = url.substringAfter("/rooms/").substringBefore('/')

    override fun send(text: String) {
        sent.add(Json.parseObject(text)!!)
    }

    override fun close() {
        closed = true
    }

    fun open() = listener.onOpen()

    fun raw(text: String) = listener.onText(text)

    /** 연결이 끊겼다 */
    fun lose() = listener.onClosed()

    fun event(event: String, data: Map<String, Any?>, id: Long? = null) =
        raw((if (id == null) "" else "id: $id\n") + "event: $event\ndata: ${Json.stringify(data)}\n\n")

    fun init(messages: List<Map<String, Any?>> = emptyList(), resumed: Boolean = false) {
        open()
        event("init", mapOf("messages" to messages, "seq" to (messages.lastOrNull()?.get("seq") ?: 0), "online" to 1, "resumed" to resumed))
    }
}

/** 가짜 서버와 손으로 돌리는 시계. 백그라운드 작업은 바로 끝난다 */
internal class FakeChatPlatform : ChatPlatform {
    override val clock = FakeClock(NOW)
    private val timers = ManualRunner(clock)
    override val ui = object : TaskRunner {
        override fun post(task: () -> Unit) = task()
        override fun postDelayed(delayMs: Long, task: () -> Unit): Cancelable = timers.postDelayed(delayMs, task)
    }
    val calls = mutableListOf<ChatCall>()
    val routes = HashMap<String, (ChatCall) -> Any?>()
    val sockets = mutableListOf<FakeChatSocket>()
    val uploads = mutableListOf<Pair<String, Map<String, String>>>()
    var wake: (() -> Unit)? = null

    /** 켜 두면 백그라운드 작업을 쌓아 두었다가 [release] 에서 한다 */
    var hold = false
    private val held = mutableListOf<() -> Unit>()

    fun advance(ms: Long) = timers.advance(ms)

    fun release(holding: Boolean = false) {
        hold = holding
        val all = held.toList()
        held.clear()
        all.forEach { it() }
    }

    override fun random(): Double = 1.0

    override fun background(task: () -> Unit) {
        if (hold) held.add(task) else task()
    }

    override fun http(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse {
        val call = ChatCall(method, url.removePrefix("$HOST/api/v1/chat/v1"), headers["Authorization"]?.removePrefix("Bearer "), Json.parseObject(body))
        calls.add(call)
        val route = routes["$method ${call.path}"] ?: routes["$method ${call.path.substringBefore('?')}"]
        val out = if (route == null) mapOf("ok" to true) else route(call)
        return if (out is HttpResponse) out else HttpResponse(200, Json.stringify(out))
    }

    override fun upload(url: String, headers: Map<String, String>, file: ChatUpload, onProgress: (Double) -> Unit): Int {
        uploads.add(url to headers)
        file.open().use { it.readBytes() }
        onProgress(1.0)
        return 200
    }

    override fun socket(url: String, listener: ChatSocket.Listener): ChatSocket =
        FakeChatSocket(url, listener).also { sockets.add(it) }

    override fun watch(onWake: () -> Unit): Cancelable {
        wake = onWake
        return Cancelable { wake = null }
    }

    fun at(route: String): List<ChatCall> = calls.filter { "${it.method} ${it.path}" == route }

    fun live(room: String): List<FakeChatSocket> = sockets.filter { it.room == room && !it.closed }

    fun last(room: String): FakeChatSocket = live(room).last()

    fun refuse(status: Int, code: String = "X", details: Map<String, Any?> = emptyMap()) =
        HttpResponse(status, Json.stringify(mapOf("code" to code, "message" to code, "details" to details)))

    fun offline(): Nothing = throw IOException("offline")

    init {
        routes["GET /me"] = {
            mapOf("id" to "kim", "name" to "김하늘", "blocked" to listOf<String>(), "mutes" to listOf<String>(), "files" to mapOf("enabled" to true, "maxMb" to 10), "messageMax" to 5000, "inbox" to "inbox1")
        }
        routes["GET /channels"] = { mapOf("items" to listOf<Any>(), "nextCursor" to null) }
    }

    fun serve(vararg channels: Map<String, Any?>) {
        routes["GET /channels"] = { mapOf("items" to channels.toList(), "nextCursor" to null) }
        for (c in channels) {
            val id = c["id"]
            routes["GET /channels/$id"] = { c }
            routes["POST /channels/$id/enter"] = {
                mapOf("token" to "ch-$id-${at("POST /channels/$id/enter").size}", "expiresAt" to "2027-01-01T01:00:00.000Z", "channel" to c)
            }
        }
    }

    fun client(userId: String = "kim", token: () -> String = { userToken() }) =
        ChatClient(this, userId, ChatTokenProvider { token() }, true, HOST)

    /** 붙어 있는 클라이언트 */
    fun connected(vararg channels: Map<String, Any?>): ChatClient {
        serve(*channels)
        val c = client()
        c.connect()
        last("inbox1").init()
        advance(0)
        return c
    }

    /** 채널 c1 을 연다 */
    fun opened(messages: List<Map<String, Any?>> = emptyList(), my: Map<String, Any?> = my(0, 0)): Pair<ChatClient, ChatChannel> {
        val c = connected(channel("c1", seq = messages.lastOrNull()?.get("seq") as Int? ?: 0, my = my))
        val channel = c.channels.single()
        channel.open()
        last("c1").init(messages)
        advance(0)
        return c to channel
    }

    companion object {
        /** 2027-01-01T00:00:00Z */
        const val NOW = 1_798_761_600_000L
        const val HOST = "https://chat.test"

        /** https://docs.onecloud.im/chat/overview/ 의 시험 값 */
        const val CUSTOMER_TOKEN =
            "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCIsImtpZCI6ImUwYjVhY2E2NTY3ZjhiZDcifQ.eyJ1c2VyX2lkIjoia2ltIiwibmFtZSI6Iuq5gO2VmOuKmCIsImlhdCI6MTc2NzIyNTYwMCwiZXhwIjoxNzY3MzEyMDAwfQ.xaH0BJk-ZW3FhEX8uKz2-UpcfDXoF918AjRBVOyej7A"

        fun userToken(n: Int = 0, exp: Long = NOW / 1000 + 3600): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString("{\"sub\":\"kim\",\"name\":\"김하늘\",\"exp\":$exp,\"n\":$n}".toByteArray()) + ".sig"

        fun msg(seq: Int, text: String = "글 $seq", user: String = "lee", reactions: Map<String, Int>? = null): Map<String, Any?> =
            mapOf("seq" to seq, "kind" to "text", "text" to text, "at" to "2027-01-01T00:00:00.000Z", "user" to mapOf("id" to user, "name" to user, "role" to "viewer"), "reactions" to reactions)

        fun my(readSeq: Int, unread: Int, muted: Boolean = false, fromSeq: Int = 0): Map<String, Any?> =
            mapOf("role" to "member", "muted" to muted, "readSeq" to readSeq, "unread" to unread, "mentioned" to false, "fromSeq" to fromSeq)

        fun channel(id: String, seq: Int = 0, my: Map<String, Any?>? = my(0, 0), call: Map<String, Any?>? = null): Map<String, Any?> = mapOf(
            "id" to id, "type" to "group", "name" to id, "description" to "", "metadata" to emptyMap<String, Any?>(), "members" to 2,
            "pins" to listOf<Int>(), "seq" to seq, "call" to call, "lastAt" to "2027-01-01T00:00:00.000Z", "createdAt" to "2027-01-01T00:00:00.000Z",
            "permissions" to listOf("message.send", "message.translate", "future.thing"), "my" to my,
        )
    }
}

/** 콜백 결과를 담는다 */
internal class Got<T> : ChatCallback<T> {
    var value: T? = null
    var error: ChatException? = null
    var count = 0

    override fun onResult(value: T?, error: ChatException?) {
        this.value = value
        this.error = error
        count++
    }
}
