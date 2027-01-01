package im.onecloud.onesdk.internal.chat

import im.onecloud.onesdk.chat.ChatConnectionStatus
import im.onecloud.onesdk.chat.ChatException
import im.onecloud.onesdk.internal.Cancelable
import im.onecloud.onesdk.internal.Json
import im.onecloud.onesdk.internal.SdkLog
import im.onecloud.onesdk.internal.int
import im.onecloud.onesdk.internal.str

/** 방 하나와의 연결. 끊기면 이어 붙는다. 메인 스레드에서만 쓴다 */
internal class RoomSocket(
    private val platform: ChatPlatform,
    /** http(s) 주소 …/rooms/<id>. 피드의 방은 토큰을 받아야 알 수 있어 붙을 때마다 묻는다 */
    private val url: () -> String,
    private val listener: Listener,
) {
    interface Listener {
        fun token(fresh: Boolean, done: Done<String>)

        /** 마지막으로 받은 글 번호. 없으면 0 */
        fun after(): Long
        fun onFrame(event: String, data: JsonMap, id: String?)
        fun onStatus(status: ChatConnectionStatus)

        /** 다시 해도 안 되는 오류로 멈췄다 */
        fun onStop(error: ChatException)
    }

    private var ws: ChatSocket? = null
    private var timer: Cancelable? = null
    private var watch: Cancelable? = null
    private var tries = 0

    /** 401 을 받아 토큰을 새로 받는 중. init 을 받으면 풀린다 */
    private var fresh = false
    private var stopped = true
    private var run = 0
    private var heardAt = 0L

    fun start() {
        if (!stopped) return
        stopped = false
        connect()
    }

    fun stop() {
        if (stopped) return
        stopped = true
        drop()
        clearTimer()
        listener.onStatus(ChatConnectionStatus.STOPPED)
    }

    /** 앱이 앞으로 나왔거나 네트워크가 돌아왔다 — 기다리던 중이면 바로 붙고, 오래 조용했으면 새로 붙는다 */
    fun wake() {
        if (stopped) return
        if (timer == null) {
            if (ws == null || platform.clock.now() - heardAt < STALE_MS) return
            drop()
        }
        clearTimer()
        connect()
    }

    private fun clearTimer() {
        timer?.cancel()
        timer = null
    }

    private fun drop() {
        run++
        watch?.cancel()
        watch = null
        val old = ws
        ws = null
        old?.close()
    }

    private fun again() {
        if (stopped) return
        drop()
        clearTimer()
        listener.onStatus(ChatConnectionStatus.RETRYING)
        // 상태를 들은 앱이 바로 끊었을 수 있다
        if (stopped) return
        timer = platform.ui.postDelayed(backoffMs(tries++, platform.random())) {
            timer = null
            connect()
        }
    }

    private fun alive(ms: Long = SILENCE_MS) {
        heardAt = platform.clock.now()
        watch?.cancel()
        watch = platform.ui.postDelayed(ms) { again() }
    }

    private fun fail(error: ChatException) {
        if (!error.isFinal) return again()
        stop()
        listener.onStop(error)
    }

    private fun handle(event: String, data: JsonMap?, id: String?) {
        if (data == null) {
            SdkLog.logger.w("채팅 서버의 응답을 읽을 수 없어 다시 붙습니다: $event")
            return again()
        }
        if (event == "realtime-error" || event == "error") {
            val code = data.str("code") ?: "ERROR"
            val error = ChatException(data.int("status") ?: 503, code, data.str("message") ?: code)
            // 토큰이 끝났다 — 새로 받아 한 번은 다시 해 본다
            if (error.status == 401 && !fresh) {
                fresh = true
                return again()
            }
            return fail(error)
        }
        if (event == "init") {
            fresh = false
            tries = 0
            listener.onStatus(ChatConnectionStatus.OPEN)
            if (stopped) return
        }
        listener.onFrame(event, data, id)
    }

    private fun connect() {
        val mine = ++run
        listener.onStatus(ChatConnectionStatus.CONNECTING)
        if (mine != run || stopped) return
        listener.token(fresh) { r ->
            if (mine == run && !stopped) r.fold({ open(mine, it) }, { fail(it.asChat()) })
        }
    }

    private fun open(mine: Int, token: String) {
        val first = LinkedHashMap<String, Any?>()
        first["token"] = token
        listener.after().takeIf { it > 0 }?.let { first["after"] = it }
        val parser = FrameParser()
        alive(OPEN_MS)
        // 콜백은 연결의 스레드에서 온다. 나누고 읽는 일은 거기서 하고, 상태는 메인 스레드에서만 바꾼다
        ws = platform.socket("ws" + url().removePrefix("http") + "/realtime", object : ChatSocket.Listener {
            override fun onOpen() = platform.ui.post { if (mine == run) ws?.send(Json.stringify(first)) }

            override fun onText(text: String) {
                val events = parser.push(text).map { Triple(it.event, Json.parseObject(it.data), it.id) }
                platform.ui.post {
                    if (mine == run) alive()
                    for ((event, data, id) in events) if (mine == run) handle(event, data, id)
                }
            }

            override fun onClosed() = platform.ui.post { if (mine == run) again() }
        })
    }

    companion object {
        /** 서버는 20초마다 신호를 보낸다 */
        const val SILENCE_MS = 50_000L

        /** 붙어서 첫 소식이 올 때까지 */
        const val OPEN_MS = 10_000L

        /** 앱이 앞으로 나왔을 때 이만큼 조용했으면 죽은 연결로 본다 */
        const val STALE_MS = 25_000L

        fun backoffMs(attempt: Int, random: Double): Long =
            (minOf(20_000L, 500L shl minOf(attempt, 6)) * (0.5 + random / 2)).toLong()
    }
}
