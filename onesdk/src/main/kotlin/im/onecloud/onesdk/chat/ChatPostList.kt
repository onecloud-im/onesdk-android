package im.onecloud.onesdk.chat

import im.onecloud.onesdk.internal.Json
import im.onecloud.onesdk.internal.chat.ChatApi
import im.onecloud.onesdk.internal.chat.ChatParsing
import im.onecloud.onesdk.internal.chat.ChatTokens
import im.onecloud.onesdk.internal.chat.Done
import im.onecloud.onesdk.internal.chat.JsonMap
import im.onecloud.onesdk.internal.chat.Listeners
import im.onecloud.onesdk.internal.chat.RoomSocket
import im.onecloud.onesdk.internal.chat.Token
import im.onecloud.onesdk.internal.chat.TokenCache
import im.onecloud.onesdk.internal.chat.done
import im.onecloud.onesdk.internal.chat.encode
import im.onecloud.onesdk.internal.chat.objects
import im.onecloud.onesdk.internal.list
import im.onecloud.onesdk.internal.obj
import im.onecloud.onesdk.internal.str

/**
 * 글 목록 하나 — 타임라인 · 둘러보기 · 피드의 글. [ChatFeeds] 에서 얻고, [load] 하면 받기 시작한다.
 * 화면을 나갈 때 [close] 한다. 목록은 바뀔 때마다 새로 만들므로 그대로 화면에 넘겨도 된다.
 */
public class ChatPostList internal constructor(
    private val feeds: ChatFeeds,
    private val api: ChatApi,
    private val kind: Kind,
    /** 이 목록의 피드. 타임라인과 둘러보기는 null */
    public val feedId: String?,
    public val query: ChatPostQuery,
) {
    internal enum class Kind { TIMELINE, EXPLORE, FEED }

    private class Page(val items: List<ChatPost>, val groups: List<ChatPostGroup>?, val pinned: List<ChatPost>, val next: String?)

    @Volatile
    public var items: List<ChatPost> = emptyList()
        private set

    /** 비슷한 글을 묶은 목록. 묶는 피드이면 [items] 는 비어 있고 여기에 들어온다 */
    @Volatile
    public var groups: List<ChatPostGroup> = emptyList()
        private set

    /** 피드에 고정한 글. [items] 에도 그대로 있다 */
    @Volatile
    public var pinned: List<ChatPost> = emptyList()
        private set

    /** 아직 보이지 않는 새 글 수. [refresh] 하면 0 이 된다 */
    @Volatile
    public var fresh: Int = 0
        private set

    @Volatile
    public var status: ChatConnectionStatus = ChatConnectionStatus.IDLE
        private set

    /** 첫 쪽을 받았다 */
    @Volatile
    public var isLoaded: Boolean = false
        private set

    @Volatile
    private var next: String? = null

    /** 더 불러올 지난 글이 있다 */
    public val hasMore: Boolean get() = next != null

    private val ui = api.platform.ui
    private val listeners = Listeners<ChatPostListListener>()
    private var opened = false
    private var grouped = false
    private var socket: RoomSocket? = null
    private var room = ""

    /** 끊긴 적이 있어 다시 붙으면 첫 쪽을 새로 받아야 한다 */
    private var missed = false

    /** 첫 쪽을 바꿀 때마다 오른다. 그 전에 물은 다음 쪽은 버린다 */
    private var turn = 0
    private var first: MutableList<Done<Unit>>? = null
    private var replace = false
    private var more: MutableList<Done<Unit>>? = null

    /** 보이지 않는 새 글의 ID */
    private val news = LinkedHashSet<String>()

    /** 첫 쪽을 받는 동안 온 글과 지워진 글 — 받은 쪽에는 아직 없거나 남아 있다 */
    private val arrived = ArrayList<ChatPost>()
    private val gone = HashSet<String>()

    public fun addListener(listener: ChatPostListListener): Unit = listeners.add(listener)

    public fun removeListener(listener: ChatPostListListener): Unit = listeners.remove(listener)

    private fun changed() {
        fresh = news.size
        listeners.emit { it.onChanged(this) }
    }

    // ───────── 받기 ─────────

    /** 첫 쪽을 받는다. 피드 하나의 목록이면 새 글 · 고침 · 지움도 실시간으로 받는다. 두 번 불러도 한 번만 받는다 */
    @JvmOverloads
    public fun load(callback: ChatCallback<Unit>? = null): Unit = ui.post {
        start()
        if (isLoaded) callback.done()(Result.success(Unit)) else head(true, callback.done())
    }

    /** 처음부터 다시 받는다. 실패하면 가진 목록을 그대로 둔다 */
    @JvmOverloads
    public fun refresh(callback: ChatCallback<Unit>? = null): Unit = ui.post {
        start()
        head(true, callback.done())
    }

    /** 지난 글을 더 받는다. 받는 중에 또 불러도 요청은 하나다 */
    @JvmOverloads
    public fun loadMore(callback: ChatCallback<Unit>? = null): Unit = ui.post {
        val cursor = next
        val waiting = more
        if (waiting != null) {
            waiting.add(callback.done())
        } else if (cursor == null || first != null) {
            callback.done()(Result.success(Unit))
        } else {
            val all = mutableListOf(callback.done())
            more = all
            val mine = turn
            page(cursor) { r ->
                more = null
                r.onSuccess {
                    if (mine == turn) {
                        next = it.next
                        items = (items + it.items.filter { p -> p.id !in gone }).distinctBy { p -> p.id }
                        groups = (groups + it.groups.orEmpty()).distinctBy { g -> g.key }
                        changed()
                    }
                }
                for (d in all) d(r.map { })
            }
        }
    }

    /** 새 글을 그만 받는다. 다시 [load] 할 수 있다 */
    public fun close(): Unit = ui.post { shut() }

    private fun start() {
        if (opened) return
        opened = true
        feeds.attach(this)
        if (feedId != null) listen(feedId)
    }

    internal fun shut() {
        if (!opened) return
        opened = false
        isLoaded = false
        turn++
        feeds.detach(this)
        val s = socket
        socket = null
        s?.stop()
        val all = first
        first = null
        all?.forEach { it(Result.failure(ChatException(0, "CLOSED", "목록을 닫았습니다"))) }
    }

    /** @param whole 목록을 통째로 바꾼다. 아니면 첫 쪽만 바꾸고 이미 불러온 지난 글은 남긴다 */
    private fun head(whole: Boolean, done: Done<Unit>) {
        val waiting = first
        if (waiting != null) {
            replace = replace || whole
            waiting.add(done)
            return
        }
        val all = mutableListOf(done)
        first = all
        replace = whole
        arrived.clear()
        gone.clear()
        page(null) { r ->
            // 닫은 뒤에 온 답
            if (first !== all) return@page
            first = null
            r.onSuccess(::show)
            for (d in all) d(r.map { })
        }
    }

    private fun show(p: Page) {
        val got = (arrived.asReversed() + p.items).filter { it.id !in gone }.distinctBy { it.id }
        // 받은 쪽의 마지막 글이 이미 있으면 그 뒤는 이어져 있다
        val at = if (replace) -1 else p.items.lastOrNull()?.let { last -> items.indexOfFirst { it.id == last.id } } ?: -1
        if (at < 0) {
            turn++
            next = p.next
            items = got
        } else {
            items = (got + items.drop(at + 1)).distinctBy { it.id }
        }
        grouped = p.groups != null
        groups = p.groups.orEmpty()
        pinned = p.pinned
        news.clear()
        isLoaded = true
        changed()
    }

    private fun page(cursor: String?, done: Done<Page>) {
        val path = when (kind) {
            Kind.TIMELINE -> "/timeline"
            Kind.EXPLORE -> "/posts"
            Kind.FEED -> "/feeds/${encode(feedId.orEmpty())}/posts"
        }
        val q = linkedMapOf(
            "sort" to query.sort.name.lowercase(),
            // 다른 목록에는 없는 값이라 서버가 거절한다
            "group" to query.group.takeIf { kind == Kind.TIMELINE },
            "type" to query.types.joinToString(",").ifEmpty { null },
            "tag" to query.tags.joinToString(",").ifEmpty { null },
            "userId" to query.userId,
            "q" to query.q,
            "since" to query.since,
            "until" to query.until,
            "where" to query.where.takeIf { it.isNotEmpty() }?.let(Json::stringify),
            "aggregate" to query.aggregate?.key,
            "cursor" to cursor,
            "limit" to query.limit,
        )
        api.request("GET", path, q, done = done) { m ->
            Page(
                items = m.objects("items").map(ChatParsing::post),
                groups = if (m.list("groups") == null) null else m.objects("groups").map(ChatParsing::postGroup),
                pinned = m.objects("pinned").map(ChatParsing::post),
                next = m.str("nextCursor"),
            )
        }
    }

    // ───────── 실시간 ─────────

    private fun listen(feed: String) {
        val token = TokenCache(api.platform.clock) { done ->
            api.request("POST", "/feeds/${encode(feed)}/watch", done = { r: Result<Pair<String, Token>> ->
                r.onSuccess { room = it.first }
                done(r.map { it.second })
            }) { m -> m.str("roomId").orEmpty() to Token(m.str("token").orEmpty(), ChatTokens.isoToMillis(m.str("expiresAt"))) }
        }
        val s = RoomSocket(api.platform, { "${api.base}/rooms/${encode(room)}" }, object : RoomSocket.Listener {
            override fun token(fresh: Boolean, done: Done<String>) = token.get(fresh, done)
            override fun after(): Long = 0L
            override fun onStatus(status: ChatConnectionStatus) {
                if (status == ChatConnectionStatus.RETRYING) missed = true
                this@ChatPostList.status = status
                listeners.emit { it.onStatusChanged(this@ChatPostList, status) }
            }

            override fun onFrame(event: String, data: JsonMap, id: String?) {
                when (event) {
                    "init" -> if (missed) {
                        missed = false
                        head(false) { }
                    }
                    "feed" -> receive(data)
                }
            }

            override fun onStop(error: ChatException) {
                socket = null
                listeners.emit { it.onClosed(this@ChatPostList, error) }
            }
        })
        missed = false
        socket = s
        s.start()
    }

    internal fun wake() {
        socket?.wake()
    }

    private fun receive(d: JsonMap) {
        when (d.str("type")) {
            "post.created" -> {
                val post = d.obj("post")?.let(ChatParsing::post) ?: return
                if (!feeds.isAway(post.user.id)) arrive(post)
            }
            "post.updated" -> feeds.updated(d)
            "post.deleted" -> {
                val id = d.str("postId") ?: return
                remove(id)
                feeds.listeners.emit { it.onPostDeleted(id) }
            }
            "comment.created", "comment.updated", "comment.deleted" -> feeds.commented(d)
            "pins" -> head(false) { }
            "feed.updated" -> feeds.listeners.emit { it.onFeedChanged(feedId.orEmpty()) }
            "feed.deleted" -> {
                shut()
                listeners.emit { it.onClosed(this, ChatException(404, "FEED_DELETED", "피드가 지워졌습니다")) }
            }
        }
    }

    /** 새 글. 거르지 않은 최신 순서면 맨 위에 넣고, 아니면 새 글 수만 올린다 */
    private fun arrive(post: ChatPost) {
        val was = find(post.id)
        if (was != null) return put(post.copy(mine = if (post.mine == ChatPostMine()) was.mine else post.mine))
        if (first != null) arrived.add(post)
        if (!isLoaded) return
        if (query.isPlain && !grouped) items = listOf(post) + items else news.add(post.id)
        changed()
    }

    /** 내가 쓴 글 */
    internal fun wrote(post: ChatPost, userId: String) {
        val here = when (kind) {
            Kind.FEED -> feedId in post.feeds
            Kind.EXPLORE -> post.isPublic
            // 다른 피드는 내가 팔로우하는지 여기서 알 수 없다
            Kind.TIMELINE -> "${query.group ?: "user"}:$userId" in post.feeds
        }
        if (here) arrive(post)
    }

    /** 팔로우한 피드에 새 글이 있다 */
    internal fun announce(feed: String, postId: String) {
        if (kind != Kind.TIMELINE || !isLoaded || find(postId) != null) return
        if (query.group != null && feed.substringBefore(':') != query.group) return
        if (news.add(postId)) changed()
    }

    /** 알림함이 끊긴 동안 올라온 글이 있는지 본다. 읽던 목록은 움직이지 않는다 */
    internal fun check() {
        if (kind != Kind.TIMELINE || !isLoaded || query.sort != ChatPostSort.LATEST || first != null) return
        val mine = turn
        page(null) { r ->
            r.onSuccess { p ->
                if (mine != turn || !opened) return@onSuccess
                val got = p.items + p.groups.orEmpty().flatMap { it.posts }
                // 가진 글이 나오면 그 뒤는 이미 본 것이다
                news.addAll(got.takeWhile { find(it.id) == null }.map { it.id })
                for (post in p.items) if (find(post.id) != null) put(post, quiet = true)
                changed()
            }
        }
    }

    // ───────── 글 하나 ─────────

    internal fun find(id: String): ChatPost? =
        items.firstOrNull { it.id == id } ?: pinned.firstOrNull { it.id == id } ?: groups.firstNotNullOfOrNull { g -> g.posts.firstOrNull { it.id == id } }

    /** 가지고 있는 글을 바꾼다 */
    internal fun put(post: ChatPost, quiet: Boolean = false) {
        if (find(post.id) == null) return
        edit { list -> list.map { if (it.id == post.id) post else it } }
        if (!quiet) changed()
    }

    internal fun remove(id: String) {
        gone.add(id)
        arrived.removeAll { it.id == id }
        news.remove(id)
        edit { list ->
            list.filter { it.id != id }.map { p -> if (p.repostOf?.id == id) p.copy(repostOf = ChatRepost(id, null)) else p }
        }
        changed()
    }

    private fun edit(change: (List<ChatPost>) -> List<ChatPost>) {
        items = change(items)
        pinned = change(pinned)
        groups = groups.map { it.copy(posts = change(it.posts)) }.filter { it.posts.isNotEmpty() }
    }
}
