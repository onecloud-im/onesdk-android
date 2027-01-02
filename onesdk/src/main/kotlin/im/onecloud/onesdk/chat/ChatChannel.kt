package im.onecloud.onesdk.chat

import im.onecloud.onesdk.internal.Cancelable
import im.onecloud.onesdk.internal.Iso
import im.onecloud.onesdk.internal.bool
import im.onecloud.onesdk.internal.chat.ChatApi
import im.onecloud.onesdk.internal.chat.ChatParsing
import im.onecloud.onesdk.internal.chat.ChatTokens
import im.onecloud.onesdk.internal.chat.Done
import im.onecloud.onesdk.internal.chat.FileUrls
import im.onecloud.onesdk.internal.chat.JsonMap
import im.onecloud.onesdk.internal.chat.Listeners
import im.onecloud.onesdk.internal.chat.RoomSocket
import im.onecloud.onesdk.internal.chat.Token
import im.onecloud.onesdk.internal.chat.TokenCache
import im.onecloud.onesdk.internal.chat.asChat
import im.onecloud.onesdk.internal.chat.done
import im.onecloud.onesdk.internal.chat.encode
import im.onecloud.onesdk.internal.chat.guarded
import im.onecloud.onesdk.internal.chat.ints
import im.onecloud.onesdk.internal.chat.keepMine
import im.onecloud.onesdk.internal.chat.longs
import im.onecloud.onesdk.internal.chat.mergeMessages
import im.onecloud.onesdk.internal.chat.objects
import im.onecloud.onesdk.internal.chat.readTo
import im.onecloud.onesdk.internal.chat.strings
import im.onecloud.onesdk.internal.int
import im.onecloud.onesdk.internal.long
import im.onecloud.onesdk.internal.obj
import im.onecloud.onesdk.internal.str

/**
 * 채널 하나. [open] 하면 글을 받기 시작한다. [ChatClient] 에서 얻는다.
 *
 * 메서드는 어느 스레드에서 불러도 되고, 콜백과 리스너는 메인 스레드에서 온다.
 * 목록은 바뀔 때마다 새로 만들므로 그대로 화면에 넘겨도 된다.
 */
public class ChatChannel internal constructor(
    private val api: ChatApi,
    info: ChatChannelInfo,
    private val me: () -> ChatUser,
    /** 정보가 바뀌면 채널 목록도 바뀐다 */
    private val onInfo: () -> Unit,
) {
    @Volatile
    public var info: ChatChannelInfo = info
        private set

    /** 번호 순서. 보내는 중이거나 실패한 글은 맨 뒤에 있다 */
    @Volatile
    public var messages: List<ChatMessage> = emptyList()
        private set

    /** [loadMembers] 로 불러온 멤버 */
    @Volatile
    public var members: List<ChatMember> = emptyList()
        private set

    /** 지금 글을 쓰고 있는 사람들 */
    @Volatile
    public var typing: List<ChatUser> = emptyList()
        private set

    /** 사람 → 읽은 글 번호 */
    @Volatile
    public var reads: Map<String, Long> = emptyMap()
        private set

    @Volatile
    public var online: Int = 0
        private set

    @Volatile
    public var status: ChatConnectionStatus = ChatConnectionStatus.IDLE
        private set

    /** 더 불러올 이전 글이 있다 */
    @Volatile
    public var hasMore: Boolean = true
        private set

    /** 운영자가 나를 말하지 못하게 했다 */
    @Volatile
    public var isBanned: Boolean = false
        private set

    private class Typer(val user: ChatUser, val timer: Cancelable)

    private val platform = api.platform
    private val ui = platform.ui
    private val listeners = Listeners<ChatChannelListener>()
    private var socket: RoomSocket? = null
    private var last = 0L

    /** 받기 전에 지워진 글의 마지막 번호. 읽은 것으로 쳐야 안 읽은 수가 남지 않는다 */
    private var gone = 0L
    private var readAt = info.my?.readSeq ?: 0L

    /** 서버가 아는 읽은 곳 */
    private var readSent = readAt
    private val outbox = ArrayDeque<() -> Unit>()
    private var posting = false
    private var readTimer: Cancelable? = null
    private var typingAt = 0L
    private val typers = LinkedHashMap<String, Typer>()
    private var older: MutableList<Done<Unit>>? = null
    private var opened = 0

    /** init 을 받았다 */
    private var ready = false
    private var opening = ArrayList<Done<Unit>>()
    private val urls = FileUrls(api)

    /** 채널 토큰 */
    private val token = TokenCache(platform.clock) { done ->
        req("POST", "/enter", done = { r: Result<Pair<Token, ChatChannelInfo>> ->
            r.onSuccess { setInfo(it.second) }
            done(r.map { it.first })
        }) { m ->
            Token(m.str("token").orEmpty(), ChatTokens.isoToMillis(m.str("expiresAt"))) to ChatParsing.channel(m.obj("channel").orEmpty())
        }
    }

    public val id: String get() = info.id

    /** 채널 이름. 1:1 이면 상대 이름 */
    public val title: String
        get() = info.name.ifEmpty {
            info.users.filter { it.id != me().id }.joinToString(", ") { it.name }.ifEmpty { info.key.orEmpty() }
        }

    public val isOperator: Boolean get() = info.my?.role == ChatRole.OPERATOR

    /** 이 채널에서 할 수 있는 일인가 — 화면에서 단추를 감출 때 쓴다. 막는 것은 서버가 한다 */
    public fun can(permission: ChatPermission): Boolean = permission in info.permissions

    public fun addListener(listener: ChatChannelListener): Unit = listeners.add(listener)

    public fun removeListener(listener: ChatChannelListener): Unit = listeners.remove(listener)

    private fun <T> req(
        method: String,
        rest: String,
        query: Map<String, Any?> = emptyMap(),
        body: Map<String, Any?>? = null,
        done: Done<T>,
        read: (JsonMap) -> T,
    ) = api.request(method, "/channels/${encode(info.id)}$rest", query, body, null, done, read)

    /** 돌려줄 값이 없는 요청 */
    private fun act(method: String, rest: String, body: Map<String, Any?>? = null, done: Done<Unit>) =
        req(method, rest, body = body, done = done) { }

    // ───────── 연결 ─────────

    /** 글을 받기 시작한다. 여러 번 열었으면 그만큼 닫아야 끊긴다 */
    @JvmOverloads
    public fun open(callback: ChatCallback<Unit>? = null): Unit = ui.post {
        opened++
        if (ready) {
            callback.done()(Result.success(Unit))
        } else {
            opening.add(callback.done())
            if (socket == null) {
                val s = RoomSocket(platform, { "${api.base}/rooms/${encode(info.id)}" }, room)
                socket = s
                s.start()
            }
        }
    }

    private val room = object : RoomSocket.Listener {
        override fun token(fresh: Boolean, done: Done<String>) = token.get(fresh, done)
        override fun after(): Long = last
        override fun onStatus(status: ChatConnectionStatus) {
            this@ChatChannel.status = status
            listeners.emit { it.onStatusChanged(this@ChatChannel, status) }
        }

        override fun onFrame(event: String, data: JsonMap, id: String?) {
            receive(event, data, id)
            if (event == "init") {
                ready = true
                endOpening(Result.success(Unit))
            }
        }

        override fun onStop(error: ChatException) {
            opened = 0
            socket = null
            ready = false
            endOpening(Result.failure(error))
            listeners.emit { it.onClosed(this@ChatChannel, error) }
        }
    }

    private fun endOpening(result: Result<Unit>) {
        val all = opening
        opening = ArrayList()
        for (d in all) d(result)
    }

    public fun close(): Unit = ui.post { shut(all = false) }

    /** @param all 몇 번 열었든 바로 끊는다 */
    internal fun shut(all: Boolean) {
        if (opened == 0) return
        opened--
        if (opened > 0 && !all) return
        opened = 0
        flushRead()
        val s = socket
        socket = null
        ready = false
        s?.stop()
        endOpening(Result.failure(ChatException(0, "CLOSED", "채널을 닫았습니다")))
        typers.values.forEach { it.timer.cancel() }
        typers.clear()
        typing = emptyList()
    }

    /** 앱이 앞으로 나왔거나 네트워크가 돌아왔다 */
    internal fun wake() {
        socket?.wake()
    }

    /** 채널 정보를 바꾼다. 읽었다고 아직 보내지 못한 것이 있으면 안 읽은 수를 되돌리지 않는다 */
    internal fun setInfo(next: ChatChannelInfo) {
        next.my?.let {
            readSent = maxOf(readSent, it.readSeq)
            readAt = maxOf(readAt, it.readSeq)
        }
        info = next.readTo(readAt)
        listeners.emit { it.onInfoChanged(this, info) }
        onInfo()
    }

    private fun setMessages(next: List<ChatMessage>, trim: Boolean = false) {
        messages = if (trim && next.size > KEEP * 6 / 5) {
            hasMore = true
            next.takeLast(KEEP)
        } else {
            next
        }
        listeners.emit { it.onMessagesChanged(this, messages) }
    }

    private fun receive(event: String, data: JsonMap, id: String?) {
        when (event) {
            "init" -> {
                val all = data.objects("messages").map(ChatParsing::message)
                // 나갔다 돌아온 1:1 대화의 지난 글은 보이지 않는다
                val from = info.my?.fromSeq ?: 0L
                val got = all.filter { it.seq > from }
                last = maxOf(last, data.long("seq") ?: 0L, all.lastOrNull()?.seq ?: 0L)
                online = data.int("online") ?: online
                isBanned = false
                if (data.bool("resumed") == true) {
                    val known = messages.mapTo(HashSet()) { it.seq }
                    setMessages(mergeMessages(messages, got))
                    for (m in got) if (m.seq !in known) listeners.emit { it.onMessage(this, m) }
                } else {
                    hasMore = all.size >= PAGE
                    setMessages(got + messages.filter { it.seq == 0L })
                }
                listeners.emit { it.onOnlineChanged(this, online) }
                // 내가 누른 반응과 투표는 실시간 글에 들어 있지 않다
                if (got.any { it.reactions.isNotEmpty() || it.poll != null }) {
                    page(emptyMap()) { r ->
                        r.onSuccess { p ->
                            // 받는 동안 목록에서 빠진 글을 되살리지 않는다
                            val here = messages.mapTo(HashSet()) { it.seq }
                            setMessages(mergeMessages(messages, p.filter { it.seq in here }, keepMine = false))
                        }
                    }
                }
            }
            "batch" -> {
                val got = data.objects("messages").map(ChatParsing::message)
                last = maxOf(last, id?.toLongOrNull() ?: 0L)
                val known = messages.mapTo(HashSet()) { it.seq }
                setMessages(mergeMessages(messages, got), trim = true)
                for (m in got) {
                    if (m.seq in known) continue
                    m.user?.let { untype(it.id) }
                    listeners.emit { it.onMessage(this, m) }
                }
            }
            "updated" -> {
                val by = data.objects("messages").map(ChatParsing::message).associateBy { it.seq }
                setMessages(messages.map { m -> if (m.seq > 0) by[m.seq]?.keepMine(m) ?: m else m })
            }
            "deleted" -> {
                val seqs = data.longs("seqs").toSet()
                gone = maxOf(gone, seqs.maxOrNull() ?: 0L)
                setMessages(messages.filter { it.seq !in seqs })
            }
            "cleared" -> {
                hasMore = false
                val to = data.long("seq") ?: Long.MAX_VALUE
                gone = maxOf(gone, data.long("seq") ?: 0L)
                setMessages(messages.filter { it.seq == 0L || it.seq > to })
            }
            "state" -> data.int("online")?.let { n ->
                online = n
                listeners.emit { it.onOnlineChanged(this, n) }
            }
            "access" -> {
                val banned = data.bool("banned") ?: false
                isBanned = banned
                listeners.emit { it.onAccessChanged(this, banned, data.str("until")) }
            }
            "typing" -> {
                val user = data.str("userId")
                if (user != null && user != me().id) type(ChatUser(user, data.str("name").orEmpty()))
            }
            "read" -> {
                val user = data.str("userId") ?: return
                val seq = data.long("seq") ?: return
                reads = reads + (user to maxOf(reads[user] ?: 0L, seq))
                listeners.emit { it.onRead(this, user, seq) }
            }
            "members" -> {
                if (members.isNotEmpty()) {
                    val left = data.strings("left").toSet()
                    val here = members.mapTo(HashSet()) { it.id }
                    val joined = data.objects("joined").map(ChatParsing::user).filter { it.id !in here }
                    members = members.filter { it.id !in left } +
                        joined.map { ChatMember(it.id, it.name, it.avatarUrl, ChatRole.MEMBER, 0L, true, now()) }
                    listeners.emit { it.onMembersChanged(this, members) }
                }
                refresh()
            }
            "channel" -> refresh()
            "call" -> {
                val call = ChatCallEvent(
                    callId = data.str("callId").orEmpty(),
                    active = data.bool("active") ?: false,
                    count = data.int("count"),
                    startedBy = data.str("startedBy"),
                    declined = data.str("declined"),
                    locked = data.bool("locked"),
                    reason = data.str("reason"),
                )
                val old = info.call
                info = info.copy(
                    call = when {
                        !call.active -> null
                        old?.id == call.callId -> old
                        else -> ChatCallInfo(call.callId, now(), call.startedBy.orEmpty())
                    },
                )
                listeners.emit { it.onCall(this, call) }
                listeners.emit { it.onInfoChanged(this, info) }
                onInfo()
            }
        }
    }

    private fun now(): String = Iso.format(platform.clock.now())

    private fun type(user: ChatUser) {
        typers.remove(user.id)?.timer?.cancel()
        typers[user.id] = Typer(user, ui.postDelayed(TYPING_SHOW_MS) { untype(user.id) })
        showTyping()
    }

    private fun untype(id: String) {
        val t = typers.remove(id) ?: return
        t.timer.cancel()
        showTyping()
    }

    private fun showTyping() {
        typing = typers.values.map { it.user }
        listeners.emit { it.onTypingChanged(this, typing) }
    }

    /** 채널 정보를 다시 받는다 */
    @JvmOverloads
    public fun refresh(callback: ChatCallback<ChatChannelInfo>? = null): Unit = ui.post {
        req("GET", "", done = saved(callback), read = ChatParsing::channel)
    }

    /** 받은 채널 정보를 두고 알린다 */
    private fun saved(callback: ChatCallback<ChatChannelInfo>?): Done<ChatChannelInfo> = { r ->
        r.onSuccess(::setInfo)
        callback.done()(r.map { info })
    }

    // ───────── 글 ─────────

    private fun page(query: Map<String, Any?>, done: Done<List<ChatMessage>>) =
        req("GET", "/messages", linkedMapOf<String, Any?>("limit" to PAGE) + query, done = done) { m ->
            val mine = m.obj("mine").orEmpty()
            val votes = m.obj("votes").orEmpty()
            m.objects("items").map(ChatParsing::message).map { it.copy(mine = mine.strings(it.seq.toString()), voted = votes.ints(it.seq.toString())) }
        }

    /** 이전 글을 더 불러온다. 불러오는 중에 또 불러도 요청은 하나다 */
    @JvmOverloads
    public fun loadOlder(callback: ChatCallback<Unit>? = null): Unit = ui.post {
        val first = messages.firstOrNull { it.seq > 0 }
        val waiting = older
        if (waiting != null) {
            waiting.add(callback.done())
        } else if (!hasMore || first == null) {
            callback.done()(Result.success(Unit))
        } else {
            val list = mutableListOf(callback.done())
            older = list
            page(mapOf("before" to first.seq)) { r ->
                older = null
                r.onSuccess {
                    hasMore = it.size >= PAGE
                    setMessages(mergeMessages(messages, it, keepMine = false))
                }
                for (d in list) d(r.map { })
            }
        }
    }

    /** 한 글에 달린 답글 */
    @JvmOverloads
    public fun replies(seq: Long, before: Long? = null, callback: ChatCallback<List<ChatMessage>>): Unit =
        ui.post { page(mapOf("replyTo" to seq, "before" to before), callback.done()) }

    /** 번호로 글 하나를 가져온다. 지워졌으면 값도 오류도 null 이다 */
    public fun message(seq: Long, callback: ChatCallback<ChatMessage>): Unit = ui.post {
        page(mapOf("before" to seq + 1, "limit" to 1)) { r ->
            r.fold({ p -> guarded { callback.onResult(p.firstOrNull { it.seq == seq }, null) } }, { callback.done()(Result.failure(it)) })
        }
    }

    /** 이 채널의 글을 찾는다 */
    @JvmOverloads
    public fun search(q: String, before: Long? = null, callback: ChatCallback<List<ChatMessage>>): Unit =
        ui.post { page(mapOf("q" to q, "before" to before), callback.done()) }

    /** 보낸다. 바로 목록에 보이고, 실패하면 local.state 가 FAILED 로 남는다 */
    @JvmOverloads
    public fun send(text: String, options: ChatSendOptions = ChatSendOptions(), callback: ChatCallback<ChatMessage>? = null): Unit = ui.post {
        val user = me()
        val id = api.clientId()
        val poll = options.poll?.let(ChatParsing::draft)
        push(
            ChatMessage(
                seq = 0L,
                kind = "text",
                text = poll?.question ?: text,
                at = now(),
                user = ChatAuthor(user.id, user.name, if (can(ChatPermission.LIMITS_BYPASS)) "moderator" else "viewer"),
                replyTo = options.replyTo,
                files = options.files,
                mentions = options.mentions,
                data = options.data,
                local = ChatLocal(id, ChatSendState.SENDING),
                poll = poll,
            ),
            callback.done(),
        )
    }

    /** 실패한 글을 다시 보낸다. 이미 저장되었으면 두 번 저장하지 않는다 */
    @JvmOverloads
    public fun retry(message: ChatMessage, callback: ChatCallback<ChatMessage>? = null): Unit = ui.post {
        val now = messages.firstOrNull { it.local != null && it.local.id == message.local?.id }
        if (now?.local?.state == ChatSendState.FAILED) {
            messages = messages - now
            push(now.copy(local = ChatLocal(now.local.id, ChatSendState.SENDING)), callback.done())
        } else {
            callback.done()(Result.failure(ChatException(0, "NOT_FAILED", "실패한 글이 아닙니다")))
        }
    }

    /** 실패한 글을 목록에서 뺀다 */
    public fun discard(message: ChatMessage): Unit = ui.post {
        val id = message.local?.id
        if (id != null) setMessages(messages.filter { it.local?.id != id })
    }

    /** 앞 글을 서버가 받은 뒤에 보낸다. 함께 보내면 먼저 닿은 글이 앞 번호를 받아 순서가 바뀐다 */
    private fun postNext() {
        val post = outbox.removeFirstOrNull()
        posting = post != null
        post?.invoke()
    }

    private fun push(m: ChatMessage, done: Done<ChatMessage>) {
        val id = m.local?.id.orEmpty()
        val body = LinkedHashMap<String, Any?>()
        body["text"] = m.text
        if (m.replyTo != null) body["replyTo"] = m.replyTo
        if (m.files.isNotEmpty()) body["files"] = m.files.map(ChatParsing::fileBody)
        if (m.mentions.isNotEmpty()) body["mentions"] = m.mentions
        if (m.data != null) body["data"] = m.data
        if (m.poll != null) body["poll"] = ChatParsing.pollBody(m.poll)
        body["clientId"] = id
        setMessages(messages + m)

        // null 이면 서버가 받아 두기만 했다
        fun post(fresh: Boolean, end: Done<ChatMessage?>) = token.get(fresh) { t ->
            t.fold({ value ->
                api.request("POST", "/rooms/${encode(info.id)}/messages", body = body, token = value, done = end) { it.obj("message")?.let(ChatParsing::message) }
            }, { end(Result.failure(it)) })
        }

        fun finish(r: Result<ChatMessage>) {
            r.onSuccess { saved ->
                setMessages(mergeMessages(messages.filter { it.local?.id != id }, listOf(saved)))
                // 글을 쓰면 서버도 거기까지 읽은 것으로 친다
                readSent = maxOf(readSent, saved.seq)
                readAt = maxOf(readAt, saved.seq)
            }.onFailure { e ->
                setMessages(messages.map { if (it.local?.id == id) it.copy(local = ChatLocal(id, ChatSendState.FAILED, e.asChat())) else it })
            }
            done(r)
        }

        // 받아 두기만 했으면 저장될 때까지 같은 clientId 로 다시 묻는다. 두 번 저장되지 않는다
        fun ask(wait: Long) {
            fun answer(r: Result<ChatMessage?>) {
                val saved = r.getOrNull()
                val error = r.exceptionOrNull()?.asChat()
                if (saved != null) return finish(Result.success(saved))
                if (error != null && (wait == 0L || error.isFinal)) return finish(Result.failure(error))
                val next = if (wait == 0L) QUEUED_WAIT_MS else wait * 2
                if (next > QUEUED_WAIT_MAX_MS) return finish(Result.failure(ChatException(503, "CHAT_QUEUED", "보냈는지 아직 확인하지 못했습니다")))
                ui.postDelayed(next) { ask(next) }
            }
            // 받아 두기만 했어도 차례는 정해졌다
            fun end(r: Result<ChatMessage?>) {
                answer(r)
                if (wait == 0L) postNext()
            }
            post(fresh = false) { r ->
                if ((r.exceptionOrNull() as? ChatException)?.status == 401) post(fresh = true, end = ::end) else end(r)
            }
        }
        outbox.addLast { ask(0L) }
        if (!posting) postNext()
    }

    /** 내 글을 고친다 */
    @JvmOverloads
    public fun edit(seq: Long, text: String, callback: ChatCallback<ChatMessage>? = null): Unit = ui.post {
        req("PATCH", "/messages/$seq", body = mapOf("text" to text), done = { r: Result<ChatMessage> ->
            r.onSuccess { saved -> if (messages.any { it.seq == seq }) setMessages(mergeMessages(messages, listOf(saved))) }
            callback.done()(r)
        }) { ChatParsing.message(it.obj("message").orEmpty()) }
    }

    /** 글을 지운다 */
    @JvmOverloads
    public fun remove(seq: Long, callback: ChatCallback<Unit>? = null): Unit = ui.post {
        act("DELETE", "/messages/$seq") { r ->
            r.onSuccess { setMessages(messages.filter { it.seq != seq }) }
            callback.done()(r)
        }
    }

    /** 반응을 누르거나 뗀다. 바로 보이고, 거절되면 되돌린다 */
    @JvmOverloads
    public fun react(seq: Long, key: String, on: Boolean = true, callback: ChatCallback<Unit>? = null): Unit = ui.post {
        val changed = showReaction(seq, key, on)
        act(if (on) "PUT" else "DELETE", "/messages/$seq/reactions/${encode(key)}") { r ->
            if (r.isFailure && changed) showReaction(seq, key, !on)
            callback.done()(r)
        }
    }

    private fun showReaction(seq: Long, key: String, on: Boolean): Boolean {
        val m = messages.firstOrNull { it.seq == seq } ?: return false
        if ((key in m.mine) == on) return false
        val count = (m.reactions[key] ?: 0) + if (on) 1 else -1
        val next = m.copy(
            reactions = if (count > 0) m.reactions + (key to count) else m.reactions - key,
            mine = if (on) m.mine + key else m.mine - key,
        )
        setMessages(messages.map { if (it.seq == seq) next else it })
        return true
    }

    /**
     * 투표한다. 보낸 것이 내 선택의 전부다 — 빈 목록이면 취소한다. 끝난 투표면 409 POLL_CLOSED
     * @param options 고른 보기의 번호 (0부터)
     */
    @JvmOverloads
    public fun vote(seq: Long, options: List<Int>, callback: ChatCallback<ChatPoll>? = null): Unit = ui.post {
        req("PUT", "/messages/$seq/votes", body = mapOf("options" to options), done = { r: Result<Pair<ChatPoll, List<Int>>> ->
            r.onSuccess { (poll, voted) -> setMessages(messages.map { if (it.seq == seq) it.copy(poll = poll, voted = voted) else it }) }
            callback.done()(r.map { it.first })
        }) { ChatParsing.poll(it.obj("poll").orEmpty()) to it.ints("voted") }
    }

    /** 투표를 끝낸다 (만든 사람과 글을 관리하는 사람). 다시 열 수 없다 */
    @JvmOverloads
    public fun closePoll(seq: Long, callback: ChatCallback<ChatMessage>? = null): Unit = ui.post {
        req("POST", "/messages/$seq/poll/close", done = { r: Result<ChatMessage> ->
            r.onSuccess { saved -> if (messages.any { it.seq == seq }) setMessages(mergeMessages(messages, listOf(saved))) }
            callback.done()(r)
        }) { ChatParsing.message(it.obj("message").orEmpty()) }
    }

    /**
     * 이 채널의 글을 다른 채널로 전달한다
     * @param seqs 한 번에 10개까지
     * @param channelId 받을 채널의 ID
     */
    @JvmOverloads
    public fun forward(seqs: List<Long>, channelId: String, callback: ChatCallback<ChatForwardResult>? = null): Unit = ui.post {
        api.request("POST", "/channels/${encode(channelId)}/forwards", body = mapOf("channelId" to info.id, "seqs" to seqs), done = callback.done()) { m ->
            ChatForwardResult(m.objects("messages").map(ChatParsing::message), m.int("skipped") ?: 0)
        }
    }

    /** 고정하거나 푼다 (운영자) */
    @JvmOverloads
    public fun pin(seq: Long, on: Boolean = true, callback: ChatCallback<Unit>? = null): Unit =
        ui.post { act(if (on) "PUT" else "DELETE", "/messages/$seq/pin", done = callback.done()) }

    /** 글을 신고한다 */
    @JvmOverloads
    public fun report(seq: Long, reason: String, callback: ChatCallback<Unit>? = null): Unit =
        ui.post { act("POST", "/reports", mapOf("seq" to seq, "reason" to reason), callback.done()) }

    /** 사람을 신고한다 */
    @JvmOverloads
    public fun reportUser(userId: String, reason: String, callback: ChatCallback<Unit>? = null): Unit =
        ui.post { act("POST", "/reports", mapOf("userId" to userId, "reason" to reason), callback.done()) }

    // ───────── 읽음 · 입력 중 ─────────

    /** 여기까지 읽었다. 번호를 주지 않으면 마지막 글까지다. 잇달아 불러도 모아서 한 번만 보낸다 */
    @JvmOverloads
    public fun markRead(seq: Long? = null): Unit = ui.post {
        val to = seq ?: maxOf(last, gone)
        if (to > readAt && info.my != null) {
            readAt = to
            info = info.copy(seq = maxOf(info.seq, last, gone)).readTo(to)
            listeners.emit { it.onInfoChanged(this, info) }
            onInfo()
            if (readTimer == null) readTimer = ui.postDelayed(READ_DELAY_MS) { flushRead() }
        }
    }

    private fun flushRead() {
        val timer = readTimer ?: return
        timer.cancel()
        readTimer = null
        val seq = readAt
        act("POST", "/read", mapOf("seq" to seq)) { r ->
            // 실패하면 다음 markRead() 가 다시 보낸다
            if (r.isSuccess) readSent = maxOf(readSent, seq) else if (readAt == seq) readAt = readSent
        }
    }

    /** 글을 쓰는 동안 글자마다 불러도 된다 */
    public fun sendTyping(): Unit = ui.post {
        val now = platform.clock.now()
        if (now - typingAt >= TYPING_SEND_MS && status == ChatConnectionStatus.OPEN) {
            typingAt = now
            token.get { t ->
                t.onSuccess { api.request("POST", "/rooms/${encode(info.id)}/typing", body = emptyMap(), token = it, done = { _: Result<Unit> -> }) { } }
            }
        }
    }

    // ───────── 멤버 · 설정 ─────────

    /** 멤버를 1,000명까지 불러온다 */
    @JvmOverloads
    public fun loadMembers(callback: ChatCallback<List<ChatMember>>? = null): Unit = ui.post {
        val all = ArrayList<ChatMember>()
        fun next(cursor: String?) {
            req("GET", "/members", mapOf("limit" to 100, "cursor" to cursor), done = { r: Result<ChatPage<ChatMember>> ->
                r.onSuccess { p ->
                    all.addAll(p.items)
                    if (p.nextCursor != null && all.size < 1_000) return@onSuccess next(p.nextCursor)
                    members = all.toList()
                    reads = reads + all.associate { it.id to maxOf(reads[it.id] ?: 0L, it.readSeq) }
                    listeners.emit { it.onMembersChanged(this, members) }
                    callback.done()(Result.success(members))
                }.onFailure { callback.done()(Result.failure(it)) }
            }) { m -> ChatPage(m.objects("items").map(ChatParsing::member), m.str("nextCursor")) }
        }
        next(null)
    }

    /** 글을 번역한다. 언어는 [ChatMe.translateLanguages] 가운데 하나 */
    public fun translate(seqs: List<Long>, target: String, callback: ChatCallback<List<ChatTranslation>>): Unit = ui.post {
        req("POST", "/translations", body = mapOf("seqs" to seqs, "target" to target), done = callback.done()) { r ->
            r.objects("items").map { ChatTranslation(it.long("seq") ?: 0L, it.str("text").orEmpty(), it.str("source")) }
        }
    }

    /** 초대한다. 새로 들어온 사람의 ID 를 돌려준다 */
    @JvmOverloads
    public fun invite(userIds: List<String>, callback: ChatCallback<List<String>>? = null): Unit =
        ui.post { req("POST", "/members", body = mapOf("userIds" to userIds), done = callback.done()) { it.strings("added") } }

    /** 내보낸다 (운영자) */
    @JvmOverloads
    public fun removeMember(userId: String, callback: ChatCallback<Unit>? = null): Unit =
        ui.post { act("DELETE", "/members/${encode(userId)}", done = callback.done()) }

    /** 역할을 바꾼다. 내 역할보다 권한이 많은 역할은 줄 수 없다 */
    @JvmOverloads
    public fun setRole(userId: String, role: ChatRole, callback: ChatCallback<Unit>? = null): Unit =
        ui.post { act("PATCH", "/members/${encode(userId)}", mapOf("role" to role.key), callback.done()) }

    /** 이 채널의 알림을 끄거나 켠다 */
    @JvmOverloads
    public fun mute(muted: Boolean, callback: ChatCallback<Unit>? = null): Unit = setMine("muted", muted, callback) { it.copy(muted = muted) }

    /** 내 목록 맨 위에 고정하거나 푼다 */
    @JvmOverloads
    public fun star(on: Boolean = true, callback: ChatCallback<Unit>? = null): Unit = setMine("starred", on, callback) { it.copy(starred = on) }

    /** 내 목록에서 감추거나 되돌린다. 감춘 채널은 [ChatClient.archivedChannels] 에 있고 새 글이 오면 돌아온다. 알림을 끈 채널은 그대로 둔다 */
    @JvmOverloads
    public fun archive(on: Boolean = true, callback: ChatCallback<Unit>? = null): Unit = setMine("archived", on, callback) { it.copy(archived = on) }

    private fun setMine(key: String, value: Boolean, callback: ChatCallback<Unit>?, change: (ChatMembership) -> ChatMembership) = ui.post {
        act("PATCH", "/members/${encode(me().id)}", mapOf(key to value)) { r ->
            r.onSuccess { info.my?.let { setInfo(info.copy(my = change(it))) } }
            callback.done()(r)
        }
    }

    /** 나간다 */
    @JvmOverloads
    public fun leave(callback: ChatCallback<Unit>? = null): Unit = ui.post { act("POST", "/leave", done = callback.done()) }

    /** 채널과 글을 모두 지운다 (운영자) */
    @JvmOverloads
    public fun delete(callback: ChatCallback<Unit>? = null): Unit = ui.post { act("DELETE", "", done = callback.done()) }

    /** 채널 정보를 고친다 (운영자) */
    @JvmOverloads
    public fun update(change: ChatChannelUpdate, callback: ChatCallback<ChatChannelInfo>? = null): Unit = ui.post {
        val body = linkedMapOf(
            "name" to change.name,
            "description" to change.description,
            "metadata" to change.metadata,
            "joinable" to change.joinable,
            "slowModeSec" to change.slowModeSec,
            "frozen" to change.frozen,
        ).filterValues { it != null }.toMutableMap()
        if (change.coverUrl != null) body["coverUrl"] = change.coverUrl.ifEmpty { null }
        req("PATCH", "", body = body, done = saved(callback), read = ChatParsing::channel)
    }

    /** 잠시 말하지 못하게 한다 (운영자) */
    @JvmOverloads
    public fun muteMember(userId: String, seconds: Int, callback: ChatCallback<Unit>? = null): Unit =
        moderate(mapOf("action" to "mute", "userId" to userId, "seconds" to seconds), callback)

    /** 내보내고 다시 들어오지 못하게 한다 (운영자) */
    @JvmOverloads
    public fun ban(userId: String, deleteMessages: Boolean = false, callback: ChatCallback<Unit>? = null): Unit =
        moderate(mapOf("action" to "ban", "userId" to userId, "deleteMessages" to deleteMessages), callback)

    /** 다시 말하고 들어올 수 있게 푼다 (운영자) */
    @JvmOverloads
    public fun unban(userId: String, callback: ChatCallback<Unit>? = null): Unit =
        moderate(mapOf("action" to "unban", "userId" to userId), callback)

    /** 글을 모두 지운다 (운영자) */
    @JvmOverloads
    public fun clear(callback: ChatCallback<Unit>? = null): Unit = moderate(mapOf("action" to "clear"), callback)

    private fun moderate(body: Map<String, Any?>, callback: ChatCallback<Unit>?) =
        ui.post { act("POST", "/moderation", body, callback.done()) }

    // ───────── 파일 ─────────

    /** 올리고, [send] 의 files 에 넣을 값을 돌려준다. onProgress 는 0 에서 1 까지, 메인 스레드에서 온다 */
    @JvmOverloads
    public fun upload(file: ChatUpload, onProgress: ((Double) -> Unit)? = null, callback: ChatCallback<ChatFile>): Unit = ui.post {
        api.upload("/channels/${encode(info.id)}/files", file, onProgress, callback.done())
    }

    /** 올린 파일을 볼 수 있는 주소 (잠시 동안만 열린다) */
    public fun fileUrl(file: ChatFile, callback: ChatCallback<String>): Unit = ui.post {
        urls.get("/channels/${encode(info.id)}/files", file, callback.done())
    }

    private companion object {
        const val PAGE = 50

        /** 화면에 두는 글 수. 이보다 많이 넘치면 오래된 것부터 뺀다 (다시 불러올 수 있다) */
        const val KEEP = 500
        const val TYPING_SHOW_MS = 6_000L
        const val TYPING_SEND_MS = 3_000L
        const val READ_DELAY_MS = 400L

        /** 받아 두기만 한 글을 다시 묻는 간격 — 2 · 4 · 8 · 16초 */
        const val QUEUED_WAIT_MS = 2_000L
        const val QUEUED_WAIT_MAX_MS = 16_000L
    }
}
