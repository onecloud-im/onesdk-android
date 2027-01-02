package im.onecloud.onesdk.chat

import android.content.Context
import im.onecloud.onesdk.internal.Cancelable
import im.onecloud.onesdk.internal.android.AndroidChatPlatform
import im.onecloud.onesdk.internal.bool
import im.onecloud.onesdk.internal.chat.ChatApi
import im.onecloud.onesdk.internal.chat.ChatParsing
import im.onecloud.onesdk.internal.chat.ChatPlatform
import im.onecloud.onesdk.internal.chat.ChatTokens
import im.onecloud.onesdk.internal.chat.Done
import im.onecloud.onesdk.internal.chat.JsonMap
import im.onecloud.onesdk.internal.chat.Listeners
import im.onecloud.onesdk.internal.chat.RoomSocket
import im.onecloud.onesdk.internal.chat.done
import im.onecloud.onesdk.internal.chat.encode
import im.onecloud.onesdk.internal.chat.objects
import im.onecloud.onesdk.internal.chat.readTo
import im.onecloud.onesdk.internal.long
import im.onecloud.onesdk.internal.obj
import im.onecloud.onesdk.internal.str

/**
 * 한 사용자의 채팅. [connect] 하면 채널 목록과 새 소식을 받는다. `OneSDK.init` 과 따로 쓴다.
 *
 * 메서드는 어느 스레드에서 불러도 되고, 콜백과 리스너는 메인 스레드에서 온다.
 * 끊기면 스스로 다시 붙고, 앱이 앞으로 나오거나 네트워크가 돌아오면 기다리지 않고 바로 붙는다.
 */
public class ChatClient internal constructor(
    private val platform: ChatPlatform,
    /** 로그인한 사용자의 ID */
    public val userId: String,
    source: ChatTokenProvider,
    renewable: Boolean,
    host: String,
) {
    /**
     * @param userId 로그인한 사용자의 ID. 토큰이 다른 사람의 것이면 [connect] 가 실패한다
     * @param tokenProvider 새 토큰을 가져온다. 끝나기 전에 스스로 다시 부른다
     */
    @JvmOverloads
    public constructor(context: Context, userId: String, tokenProvider: ChatTokenProvider, host: String = DEFAULT_HOST) :
        this(AndroidChatPlatform(context), userId, tokenProvider, true, host)

    /** 고정된 토큰으로. 사용자 토큰은 끝나면 다시 받지 못하므로 시험할 때만 쓰는 것이 좋다 */
    @JvmOverloads
    public constructor(context: Context, userId: String, token: String, host: String = DEFAULT_HOST) :
        this(AndroidChatPlatform(context), userId, ChatTokenProvider { token }, ChatTokens.isCustomerToken(token), host)

    init {
        require(userId.isNotEmpty()) { "userId 가 필요합니다" }
    }

    @Volatile
    public var me: ChatMe? = null
        private set

    /** 내 채널. 위에 고정한 것이 먼저이고 그다음은 최근 글 순서다. 보관한 채널은 [archivedChannels] 에 있다 */
    @Volatile
    public var channels: List<ChatChannel> = emptyList()
        private set

    @Volatile
    public var status: ChatConnectionStatus = ChatConnectionStatus.IDLE
        private set

    @Volatile
    private var next: String? = null

    private val ui = platform.ui
    private val api = ChatApi(platform, host, userId, source, renewable)
    private val listeners = Listeners<ChatClientListener>()

    /** 활동 피드. `me.feeds.enabled` 가 켜져 있을 때만 쓴다 */
    public val feeds: ChatFeeds = ChatFeeds(api, userId) { me }
    private val known = HashMap<String, ChatChannel>()
    private val inboxSeq = HashMap<String, Long>()
    private val rung = HashSet<String>()
    private var inbox: RoomSocket? = null
    private var watcher: Cancelable? = null
    private var queued = false

    /** 0 이면 끊은 것이다. 붙을 때마다 바뀌어, 끊은 뒤에 온 답을 버린다 */
    private var session = 0
    private var sessions = 0
    private var ready = false
    private var connecting = ArrayList<Done<ChatMe>>()

    /** 안 읽은 채널 수와 글 수. 알림을 끈 채널의 글은 세지 않는다 */
    public val unread: ChatUnread
        get() {
            var count = 0
            var messages = 0L
            for (c in channels) {
                val my = c.info.my ?: continue
                if (my.unread <= 0) continue
                count++
                if (!my.muted) messages += my.unread
            }
            return ChatUnread(count, messages)
        }

    public val hasMoreChannels: Boolean get() = next != null

    public fun addListener(listener: ChatClientListener): Unit = listeners.add(listener)

    public fun removeListener(listener: ChatClientListener): Unit = listeners.remove(listener)

    /** 내 정보와 채널 목록을 받고, 새 소식을 받기 시작한다. 두 번 불러도 한 번만 붙는다 */
    @JvmOverloads
    public fun connect(callback: ChatCallback<ChatMe>? = null): Unit = ui.post {
        val now = me
        if (ready && now != null) {
            callback.done()(Result.success(now))
        } else {
            connecting.add(callback.done())
            if (session == 0) start()
        }
    }

    private fun start() {
        val mine = ++sessions
        session = mine
        api.request("GET", "/me", done = { r: Result<ChatMe> ->
            if (mine == session) {
                r.fold({ got ->
                    if (got.id == userId) {
                        me = got
                        listen(mine, got)
                    } else {
                        shut(ChatException(403, "USER_MISMATCH", "토큰의 사용자(${got.id})가 userId 와 다릅니다"))
                    }
                }, { shut(it as ChatException) })
            }
        }, read = ChatParsing::me)
    }

    private fun listen(mine: Int, me: ChatMe) {
        val socket = RoomSocket(platform, { "${api.base}/rooms/${encode(me.inbox)}" }, object : RoomSocket.Listener {
            override fun token(fresh: Boolean, done: Done<String>) = api.userToken.get(fresh, done)
            override fun after(): Long = 0L
            override fun onStatus(status: ChatConnectionStatus) {
                this@ChatClient.status = status
                listeners.emit { it.onStatusChanged(status) }
            }

            override fun onStop(error: ChatException) {
                shut(error)
                listeners.emit { it.onClosed(error) }
            }

            override fun onFrame(event: String, data: JsonMap, id: String?) {
                when (event) {
                    // 끊긴 동안 놓친 것이 있을 수 있어 다시 붙을 때마다 목록을 새로 받는다
                    "init" -> {
                        reload(mine)
                        feeds.resumed()
                    }
                    "inbox" -> notice(data)
                    "feed" -> feeds.inbox(data)
                }
            }
        })
        inbox = socket
        watcher = platform.watch { reconnect() }
        socket.start()
    }

    /** 모든 연결을 끊는다 (로그아웃할 때) */
    public fun disconnect(): Unit = ui.post { shut(ChatException(0, "DISCONNECTED", "연결을 끊었습니다")) }

    private fun shut(reason: ChatException) {
        session = 0
        ready = false
        watcher?.cancel()
        watcher = null
        val socket = inbox
        inbox = null
        for (c in known.values.toList()) c.shut(all = true)
        feeds.shut()
        socket?.stop()
        end(Result.failure(reason))
    }

    private fun end(result: Result<ChatMe>) {
        val all = connecting
        connecting = ArrayList()
        for (d in all) d(result)
    }

    /** 끊겨 있으면 기다리지 않고 바로 다시 붙는다. 앱이 앞으로 나오거나 네트워크가 돌아오면 스스로 부른다 */
    public fun reconnect(): Unit = ui.post {
        inbox?.wake()
        for (c in known.values.toList()) c.wake()
        feeds.wake()
    }

    /** 같은 채널은 늘 같은 객체다 */
    private fun adopt(info: ChatChannelInfo): ChatChannel {
        known[info.id]?.let {
            it.setInfo(info)
            return it
        }
        return ChatChannel(api, info, { me?.let { ChatUser(it.id, it.name, it.avatarUrl) } ?: ChatUser(userId, "") }, ::changed).also { known[info.id] = it }
    }

    /** 잇달아 바뀌어도 한 번만 알린다 */
    private fun changed() {
        if (queued) return
        queued = true
        ui.postDelayed(0L) {
            queued = false
            // 시각은 모두 같은 모양의 UTC 라 글자로 견줘도 된다
            channels = channels.filter { it.info.my?.archived != true }
                .sortedWith(compareByDescending<ChatChannel> { it.info.my?.starred == true }.thenByDescending { it.info.lastAt ?: it.info.createdAt })
            val list = channels
            val count = unread
            listeners.emit { it.onChannelsChanged(list) }
            listeners.emit { it.onUnreadChanged(count) }
        }
    }

    private fun list(query: Map<String, Any?>, done: Done<ChatPage<ChatChannelInfo>>) =
        api.request("GET", "/channels", query, done = done) { m ->
            ChatPage(m.objects("items").map(ChatParsing::channel), m.str("nextCursor"))
        }

    private fun reload(mine: Int) = list(mapOf("limit" to PAGE)) { r ->
        if (mine == session) {
            r.onSuccess { p ->
                next = p.nextCursor
                channels = p.items.map(::adopt)
                changed()
                ready = true
                me?.let { end(Result.success(it)) }
                // 연결이 끊긴 사이나 앱을 열기 전에 걸려 온 전화
                for (i in p.items) i.call?.ringing?.let { rang(ChatIncomingCall(i.id, i.call.id, it.video, it.from)) }
            }.onFailure {
                // 처음이면 connect() 가 실패한 것이고, 다시 붙은 것이면 가진 목록을 그대로 쓴다
                if (!ready) shut(it as ChatException)
            }
        }
    }

    private fun rang(call: ChatIncomingCall) {
        if (rung.add(call.callId)) listeners.emit { it.onCall(call) }
    }

    /** 채널 목록을 50개 더 불러온다 */
    @JvmOverloads
    public fun loadMoreChannels(callback: ChatCallback<Unit>? = null): Unit = ui.post {
        val cursor = next
        if (cursor == null) {
            callback.done()(Result.success(Unit))
        } else {
            list(mapOf("limit" to PAGE, "cursor" to cursor)) { r ->
                r.onSuccess { p ->
                    next = p.nextCursor
                    channels = (channels + p.items.map(::adopt)).distinct()
                    changed()
                }
                callback.done()(r.map { })
            }
        }
    }

    private fun put(c: ChatChannel) {
        if (c !in channels) channels = listOf(c) + channels
        changed()
    }

    private fun notice(d: JsonMap) {
        val id = d.str("channelId") ?: return
        val c = known[id]
        when (d.str("reason")) {
            "message" -> {
                val seq = d.long("seq") ?: return
                if (seq <= (inboxSeq[id] ?: 0L) || seq < (c?.info?.seq ?: 0L)) return
                inboxSeq[id] = seq
                val message = d.obj("lastMessage")?.let(ChatParsing::lastMessage)
                val mentioned = d.bool("mentioned") ?: false
                val mine = message?.userId == userId
                if (c == null || c !in channels) {
                    fetch(id) { r ->
                        r.onSuccess { got ->
                            put(got)
                            if (!mine) listeners.emit { it.onNotification(got, mentioned) }
                        }
                    }
                    return
                }
                val info = c.info.readTo(d.long("readSeq") ?: 0L)
                val head = seq
                var changed = info.copy(
                    seq = head,
                    lastMessage = message ?: info.lastMessage,
                    lastAt = message?.at ?: info.lastAt,
                    my = info.my?.let { it.copy(unread = maxOf(0L, head - it.readSeq), mentioned = it.mentioned || mentioned) },
                )
                // 내가 다른 기기에서 쓴 글이면 거기까지 읽은 것이다
                if (mine) changed = changed.readTo(seq)
                c.setInfo(changed)
                if (!mine) listeners.emit { it.onNotification(c, mentioned) }
            }
            // my: 다른 기기에서 고정 · 보관 · 알림을 바꿨다
            "joined", "my" -> fetch(id) { r -> r.onSuccess(::put) }
            "left", "deleted" -> {
                inboxSeq.remove(id)
                channels = channels.filter { it.id != id }
                changed()
            }
            // 다른 기기에서 읽었다
            "read" -> d.long("seq")?.let { seq -> c?.setInfo(c.info.readTo(seq)) }
            "call" -> rang(ChatIncomingCall(id, d.str("callId").orEmpty(), d.bool("video") ?: false, ChatParsing.user(d.obj("from").orEmpty())))
            "call-ended" -> listeners.emit { it.onCallEnded(id, d.str("callId").orEmpty()) }
            "call-declined" -> listeners.emit { it.onCallDeclined(id, d.str("callId").orEmpty(), d.str("userId").orEmpty()) }
        }
    }

    // ───────── 채널 ─────────

    private fun one(method: String, path: String, body: Map<String, Any?>? = null, done: Done<ChatChannel>) =
        api.request(method, path, body = body, done = { r: Result<ChatChannelInfo> -> done(r.map(::adopt)) }, read = ChatParsing::channel)

    private fun fetch(id: String, done: Done<ChatChannel>) = one("GET", "/channels/${encode(id)}", done = done)

    /** 채널 하나를 가져온다 */
    public fun channel(id: String, callback: ChatCallback<ChatChannel>): Unit = ui.post { fetch(id, callback.done()) }

    /** key 로 찾는다. 볼 수 있는 채널이 없으면 값도 오류도 null 이다 */
    public fun channelByKey(key: String, callback: ChatCallback<ChatChannel>): Unit = ui.post {
        fun find(open: Boolean) {
            list(mapOf("key" to key, "limit" to 1, "type" to if (open) "open" else null)) { r ->
                r.onSuccess { p ->
                    val found = p.items.firstOrNull()?.let(::adopt)
                    if (found == null && !open) find(open = true) else callback.onResult(found, null)
                }.onFailure { callback.done()(Result.failure(it)) }
            }
        }
        // 내 채널에서 먼저 찾고, 없으면 공개 채널에서 찾는다
        find(open = false)
    }

    /** 내 목록에서 감춘 채널. 50개씩 온다 */
    @JvmOverloads
    public fun archivedChannels(cursor: String? = null, callback: ChatCallback<ChatPage<ChatChannel>>): Unit = ui.post {
        list(mapOf("archived" to true, "limit" to PAGE, "cursor" to cursor)) { r ->
            callback.done()(r.map { ChatPage(it.items.map(::adopt), it.nextCursor) })
        }
    }

    /**
     * 내 대화 전체에서 글을 찾는다. 채널 하나에서만 찾으려면 [ChatChannel.search]
     * @param q 두 글자부터
     */
    @JvmOverloads
    public fun search(q: String, cursor: String? = null, callback: ChatCallback<ChatSearchResult>): Unit = ui.post {
        api.request("GET", "/me/search", mapOf("q" to q, "cursor" to cursor), done = { r: Result<Found> ->
            callback.done()(r.map { f -> ChatSearchResult(f.hits.map { (info, messages, more) -> ChatSearchHit(adopt(info), messages, more) }, f.next, f.partial) })
        }) { m ->
            Found(
                m.objects("items").map { Triple(ChatParsing.channel(it.obj("channel").orEmpty()), it.objects("messages").map(ChatParsing::message), it.bool("hasMore") ?: false) },
                m.str("nextCursor"), m.bool("partial") ?: false,
            )
        }
    }

    private class Found(val hits: List<Triple<ChatChannelInfo, List<ChatMessage>, Boolean>>, val next: String?, val partial: Boolean)

    /** 만든다. 같은 두 사람의 1:1 대화가 이미 있으면 그것을 돌려준다 */
    public fun createChannel(options: ChatCreateChannel, callback: ChatCallback<ChatChannel>): Unit = ui.post {
        val body = linkedMapOf(
            "type" to options.type.name.lowercase(),
            "name" to options.name,
            "description" to options.description,
            "key" to options.key,
            "userIds" to options.userIds.ifEmpty { null },
            "operatorIds" to options.operatorIds.ifEmpty { null },
            "metadata" to options.metadata,
            "coverUrl" to options.coverUrl,
            "joinable" to options.joinable,
            "slowModeSec" to options.slowModeSec,
        ).filterValues { it != null }
        one("POST", "/channels", body) { r ->
            r.onSuccess(::put)
            callback.done()(r)
        }
    }

    /** 이 사람과의 1:1 대화 */
    public fun direct(userId: String, callback: ChatCallback<ChatChannel>): Unit =
        createChannel(ChatCreateChannel(ChatChannelType.DIRECT, userIds = listOf(userId)), callback)

    /** 누구나 볼 수 있는 공개 채널을 찾는다 */
    @JvmOverloads
    public fun openChannels(q: String? = null, cursor: String? = null, limit: Int? = null, callback: ChatCallback<ChatPage<ChatChannel>>): Unit = ui.post {
        list(mapOf("type" to "open", "q" to q, "cursor" to cursor, "limit" to limit)) { r ->
            callback.done()(r.map { ChatPage(it.items.map(::adopt), it.nextCursor) })
        }
    }

    /** 참여할 수 있는 채널에 들어간다 */
    public fun join(channelId: String, callback: ChatCallback<ChatChannel>): Unit =
        ui.post { one("POST", "/channels/${encode(channelId)}/join", done = callback.done()) }

    // ───────── 나 · 다른 사람 ─────────

    /** 내 이름과 사진을 바꾼다. 넣은 것만 바뀌고, avatarUrl 이 빈 문자열이면 사진을 뺀다 */
    @JvmOverloads
    public fun updateMe(name: String? = null, avatarUrl: String? = null, callback: ChatCallback<ChatMe>? = null): Unit = ui.post {
        val body = LinkedHashMap<String, Any?>()
        if (name != null) body["name"] = name
        if (avatarUrl != null) body["avatarUrl"] = avatarUrl.ifEmpty { null }
        api.request("PATCH", "/me", body = body, done = { r: Result<ChatUser> ->
            r.onSuccess { u -> me = me?.copy(name = u.name, avatarUrl = u.avatarUrl) }
            val now = me
            if (r.isSuccess && now == null) {
                callback.done()(Result.failure(ChatException(0, "DISCONNECTED", "연결한 뒤에 부르세요")))
            } else {
                callback.done()(r.map { now!! })
            }
        }, read = ChatParsing::user)
    }

    /** 지금 접속해 있는지. 사람 → 접속 여부 */
    public fun presence(userIds: List<String>, callback: ChatCallback<Map<String, Boolean>>): Unit = ui.post {
        api.request("GET", "/users/status", mapOf("ids" to userIds.joinToString(",")), done = callback.done()) { m ->
            m.objects("items").associate { it.str("id").orEmpty() to (it.bool("online") ?: false) }
        }
    }

    private fun act(method: String, path: String, body: Map<String, Any?>?, callback: ChatCallback<Unit>?, change: (ChatMe) -> ChatMe) = ui.post {
        api.request(method, path, body = body, done = { r: Result<Unit> ->
            r.onSuccess { me = me?.let(change) }
            callback.done()(r)
        }) { }
    }

    /** 차단한다. 1:1 대화를 주고받을 수 없다 */
    @JvmOverloads
    public fun block(userId: String, callback: ChatCallback<Unit>? = null): Unit =
        act("POST", "/me/blocks", mapOf("userId" to userId), callback) { it.copy(blocked = it.blocked - userId + userId) }

    @JvmOverloads
    public fun unblock(userId: String, callback: ChatCallback<Unit>? = null): Unit =
        act("DELETE", "/me/blocks/${encode(userId)}", null, callback) { it.copy(blocked = it.blocked - userId) }

    /** 그 사람의 글은 알림을 받지 않는다. 글은 그대로 오므로, 가리려면 me.mutes 를 보고 화면에서 가린다 */
    @JvmOverloads
    public fun muteUser(userId: String, callback: ChatCallback<Unit>? = null): Unit =
        act("POST", "/me/mutes", mapOf("userId" to userId), callback) { it.copy(mutes = it.mutes - userId + userId) }

    @JvmOverloads
    public fun unmuteUser(userId: String, callback: ChatCallback<Unit>? = null): Unit =
        act("DELETE", "/me/mutes/${encode(userId)}", null, callback) { it.copy(mutes = it.mutes - userId) }

    public companion object {
        public const val DEFAULT_HOST: String = "https://dash.onecloud.im"
        private const val PAGE = 50

        /**
         * 회사 · 소셜 계정의 ID 토큰으로 들어온다.
         * @param app 프로젝트 ID
         * @param idToken 로그인 서비스에서 ID 토큰을 가져온다. 백그라운드 스레드에서 부른다
         */
        @JvmStatic
        @JvmOverloads
        public fun ssoToken(context: Context, app: String, idToken: ChatTokenProvider, host: String = DEFAULT_HOST): ChatTokenProvider {
            val platform = AndroidChatPlatform(context)
            return ChatTokenProvider { userId ->
                ChatApi.exchange(platform, ChatApi.baseOf(host), "/auth/sso", mapOf("app" to app, "idToken" to idToken.fetchToken(userId)))
            }
        }
    }
}
