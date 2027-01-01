package im.onecloud.onesdk.chat

import im.onecloud.onesdk.internal.Cancelable
import im.onecloud.onesdk.internal.chat.ChatApi
import im.onecloud.onesdk.internal.chat.ChatParsing
import im.onecloud.onesdk.internal.chat.Done
import im.onecloud.onesdk.internal.chat.FileUrls
import im.onecloud.onesdk.internal.chat.JsonMap
import im.onecloud.onesdk.internal.chat.Listeners
import im.onecloud.onesdk.internal.chat.done
import im.onecloud.onesdk.internal.chat.encode
import im.onecloud.onesdk.internal.chat.objects
import im.onecloud.onesdk.internal.chat.strings
import im.onecloud.onesdk.internal.int
import im.onecloud.onesdk.internal.obj
import im.onecloud.onesdk.internal.str

/**
 * 활동 피드 — 글 · 댓글 · 반응 · 저장 · 팔로우 · 내 소식. [ChatClient.feeds] 로 얻는다.
 *
 * `client.me.feeds.enabled` 가 켜져 있을 때만 쓴다. 피드 ID 는 `종류:ID` 모양이다 (`user:kim`, `group:hiking`).
 * 메서드는 어느 스레드에서 불러도 되고, 콜백과 리스너는 메인 스레드에서 온다.
 */
public class ChatFeeds internal constructor(
    private val api: ChatApi,
    private val userId: String,
    private val me: () -> ChatMe?,
) {
    private val ui = api.platform.ui
    private val urls = FileUrls(api)
    internal val listeners = Listeners<ChatFeedsListener>()

    /** 받고 있는 목록 */
    private var lists: List<ChatPostList> = emptyList()
    private val seen = LinkedHashSet<String>()
    private var seenTimer: Cancelable? = null

    /** 안 읽은 소식 수. [notices] 나 [readNotices] 를 부르면 서버의 수로 맞춘다 */
    @Volatile
    public var unreadNotices: Int = 0
        private set

    public fun addListener(listener: ChatFeedsListener): Unit = listeners.add(listener)

    public fun removeListener(listener: ChatFeedsListener): Unit = listeners.remove(listener)

    internal fun attach(list: ChatPostList) {
        lists = lists + list
    }

    internal fun detach(list: ChatPostList) {
        lists = lists - list
    }

    internal fun shut() = lists.forEach { it.shut() }

    internal fun wake() = lists.forEach { it.wake() }

    /** 알림함에 다시 붙었다 */
    internal fun resumed() = lists.forEach { it.check() }

    /** 차단했거나 알림을 끈 사람 — 서버도 목록에서 뺀다 */
    internal fun isAway(user: String): Boolean = me()?.let { user in it.blocked || user in it.mutes } ?: false

    private fun path(feedId: String, rest: String = "") = "/feeds/${encode(feedId)}$rest"

    private fun postPath(id: String, rest: String = "") = "/posts/${encode(id)}$rest"

    private fun <T> req(method: String, path: String, query: Map<String, Any?> = emptyMap(), body: Map<String, Any?>? = null, done: Done<T>, read: (JsonMap) -> T) =
        api.request(method, path, query, body, null, done, read)

    /** 돌려줄 값이 없는 요청 */
    private fun act(method: String, path: String, query: Map<String, Any?> = emptyMap(), body: Map<String, Any?>? = null, done: Done<Unit>) =
        req(method, path, query, body, done) { }

    private fun <T> items(m: JsonMap, read: (JsonMap) -> T) = ChatPage(m.objects("items").map(read), m.str("nextCursor"))

    // ───────── 목록 ─────────

    /** 팔로우한 피드와 내 피드의 글. 새 글이 오면 `fresh` 가 오르고, `refresh()` 하면 보인다 */
    @JvmOverloads
    public fun timeline(query: ChatPostQuery = ChatPostQuery()): ChatPostList = ChatPostList(this, api, ChatPostList.Kind.TIMELINE, null, query)

    /** 둘러보기 — 누구나 볼 수 있는 글 */
    @JvmOverloads
    public fun explore(query: ChatPostQuery = ChatPostQuery()): ChatPostList = ChatPostList(this, api, ChatPostList.Kind.EXPLORE, null, query)

    /** 피드 하나의 글. `load()` 하면 새 글 · 고침 · 지움을 실시간으로 받는다 */
    @JvmOverloads
    public fun posts(feedId: String, query: ChatPostQuery = ChatPostQuery()): ChatPostList = ChatPostList(this, api, ChatPostList.Kind.FEED, feedId, query)

    // ───────── 피드 ─────────

    public fun feed(feedId: String, callback: ChatCallback<ChatFeed>): Unit =
        ui.post { req("GET", path(feedId), done = callback.done(), read = ChatParsing::feed) }

    /** 피드를 찾는다. userId 를 넣으면 그 사람이 주인인 피드만 */
    @JvmOverloads
    public fun list(group: String? = null, q: String? = null, userId: String? = null, cursor: String? = null, limit: Int? = null, callback: ChatCallback<ChatPage<ChatFeed>>): Unit = ui.post {
        req("GET", "/feeds", mapOf("group" to group, "q" to q, "userId" to userId, "cursor" to cursor, "limit" to limit), done = callback.done()) { items(it, ChatParsing::feed) }
    }

    /** 만든다. 같은 ID 가 있으면 409 FEED_EXISTS */
    @JvmOverloads
    public fun create(options: ChatCreateFeed, callback: ChatCallback<ChatFeed>? = null): Unit = ui.post {
        val body = linkedMapOf(
            "group" to options.group,
            "id" to options.id,
            "name" to options.name,
            "description" to options.description,
            "coverUrl" to options.coverUrl,
            "metadata" to options.metadata,
            "visibility" to options.visibility?.name?.lowercase(),
            "post" to options.post?.name?.lowercase(),
        ).filterValues { it != null }
        req("POST", "/feeds", body = body, done = callback.done(), read = ChatParsing::feed)
    }

    /** 피드 정보를 고친다 (주인 · 운영자) */
    @JvmOverloads
    public fun update(feedId: String, change: ChatFeedUpdate, callback: ChatCallback<ChatFeed>? = null): Unit = ui.post {
        val body = linkedMapOf(
            "name" to change.name,
            "metadata" to change.metadata,
            "visibility" to change.visibility?.name?.lowercase(),
            "post" to change.post?.name?.lowercase(),
        ).filterValues { it != null }.toMutableMap()
        if (change.description != null) body["description"] = change.description.ifEmpty { null }
        if (change.coverUrl != null) body["coverUrl"] = change.coverUrl.ifEmpty { null }
        req("PATCH", path(feedId), body = body, done = callback.done(), read = ChatParsing::feed)
    }

    /** 피드와 글을 모두 지운다 (주인) */
    @JvmOverloads
    public fun remove(feedId: String, callback: ChatCallback<Unit>? = null): Unit = ui.post { act("DELETE", path(feedId), done = callback.done()) }

    /** 팔로우한다. 받아 주어야 하는 피드면 PENDING 이다 */
    @JvmOverloads
    public fun follow(feedId: String, callback: ChatCallback<ChatFollowStatus>? = null): Unit = ui.post {
        req("PUT", path(feedId, "/follow"), done = callback.done()) { ChatParsing.followStatus(it.str("status")) ?: ChatFollowStatus.ACTIVE }
    }

    /** 팔로우를 끊는다. 기다리던 요청도 없앤다 */
    @JvmOverloads
    public fun unfollow(feedId: String, callback: ChatCallback<Unit>? = null): Unit = ui.post { act("DELETE", path(feedId, "/follow"), done = callback.done()) }

    /** 팔로워. PENDING 은 주인과 운영자만 볼 수 있다 */
    @JvmOverloads
    public fun followers(feedId: String, status: ChatFollowStatus = ChatFollowStatus.ACTIVE, cursor: String? = null, limit: Int? = null, callback: ChatCallback<ChatPage<ChatFollower>>): Unit = ui.post {
        req("GET", path(feedId, "/followers"), mapOf("status" to status.name.lowercase(), "cursor" to cursor, "limit" to limit), done = callback.done()) { items(it, ChatParsing::follower) }
    }

    /** 기다리지 않고 바로 팔로워로 넣는다 (주인 · 운영자). role 은 member 또는 operator */
    @JvmOverloads
    public fun addFollowers(feedId: String, userIds: List<String>, role: String = "member", callback: ChatCallback<Unit>? = null): Unit =
        ui.post { act("POST", path(feedId, "/followers"), body = mapOf("userIds" to userIds, "role" to role), done = callback.done()) }

    /**
     * 팔로우 요청을 받아 주거나 역할을 바꾼다.
     * @param accept 기다리는 요청을 받아 준다
     * @param role member 또는 operator. 바꾸는 것은 주인만 할 수 있다
     */
    @JvmOverloads
    public fun setFollower(feedId: String, userId: String, accept: Boolean, role: String? = null, callback: ChatCallback<Unit>? = null): Unit = ui.post {
        val body = linkedMapOf("status" to if (accept) "active" else null, "role" to role).filterValues { it != null }
        act("PATCH", path(feedId, "/followers/${encode(userId)}"), body = body, done = callback.done())
    }

    /** 팔로워를 내보내거나 요청을 거절한다 (주인 · 운영자) */
    @JvmOverloads
    public fun removeFollower(feedId: String, userId: String, callback: ChatCallback<Unit>? = null): Unit =
        ui.post { act("DELETE", path(feedId, "/followers/${encode(userId)}"), done = callback.done()) }

    /** 피드에서 글을 뺀다 (주인 · 운영자). 다른 피드에도 있으면 거기에는 남는다 */
    @JvmOverloads
    public fun removeFromFeed(feedId: String, postId: String, callback: ChatCallback<Unit>? = null): Unit = ui.post {
        act("DELETE", path(feedId, postPath(postId))) { r ->
            r.onSuccess { for (l in lists) if (l.feedId == feedId) l.remove(postId) }
            callback.done()(r)
        }
    }

    /** 피드의 맨 위에 고정하거나 푼다 (주인 · 운영자). 20개까지 */
    @JvmOverloads
    public fun pin(feedId: String, postId: String, on: Boolean = true, callback: ChatCallback<Unit>? = null): Unit =
        ui.post { act(if (on) "PUT" else "DELETE", path(feedId, "/pins/${encode(postId)}"), done = callback.done()) }

    // ───────── 글 ─────────

    /** 글을 쓰거나 공유한다. 받고 있는 목록에도 보인다 */
    @JvmOverloads
    public fun post(options: ChatCreatePost, callback: ChatCallback<ChatPost>? = null): Unit = ui.post {
        val body = linkedMapOf(
            "feeds" to options.feeds.ifEmpty { null },
            "type" to options.type,
            "text" to options.text.ifEmpty { null },
            "files" to options.files.ifEmpty { null }?.map(ChatParsing::fileBody),
            "data" to options.data,
            "tags" to options.tags.ifEmpty { null },
            "mentions" to options.mentions.ifEmpty { null },
            "repostOf" to options.repostOf,
            "expiresInHours" to options.expiresInHours,
            "clientId" to (options.clientId ?: api.clientId()),
        ).filterValues { it != null }
        req("POST", "/posts", body = body, done = { r: Result<ChatPost> ->
            r.onSuccess { p ->
                for (l in lists) l.wrote(p, userId)
                p.repostOf?.let { reload(it.id) }
            }
            callback.done()(r)
        }, read = ChatParsing::post)
    }

    public fun getPost(postId: String, callback: ChatCallback<ChatPost>): Unit = ui.post { fetch(postId, callback.done()) }

    private fun fetch(id: String, done: Done<ChatPost>) = req("GET", postPath(id), done = { r: Result<ChatPost> ->
        r.onSuccess(::put)
        done(r)
    }, read = ChatParsing::post)

    /** 실시간으로는 일부만 오거나 오지 않는 것을 맞춘다 */
    private fun reload(id: String) = fetch(id) { }

    /** 내 글을 고친다 */
    @JvmOverloads
    public fun editPost(postId: String, change: ChatPostUpdate, callback: ChatCallback<ChatPost>? = null): Unit = ui.post {
        val body = linkedMapOf(
            "text" to change.text,
            "files" to change.files?.map(ChatParsing::fileBody),
            "data" to change.data,
            "tags" to change.tags,
            "mentions" to change.mentions,
        ).filterValues { it != null }
        req("PATCH", postPath(postId), body = body, done = { r: Result<ChatPost> ->
            r.onSuccess(::put)
            callback.done()(r)
        }, read = ChatParsing::post)
    }

    /** 내 글을 지운다 */
    @JvmOverloads
    public fun deletePost(postId: String, callback: ChatCallback<Unit>? = null): Unit = ui.post {
        act("DELETE", postPath(postId)) { r ->
            r.onSuccess {
                for (l in lists) l.remove(postId)
                listeners.emit { it.onPostDeleted(postId) }
            }
            callback.done()(r)
        }
    }

    /** 글이나 댓글을 신고한다 */
    @JvmOverloads
    public fun report(postId: String, reason: String, commentId: String? = null, callback: ChatCallback<Unit>? = null): Unit =
        ui.post { act("POST", postPath(postId, "/reports"), body = linkedMapOf("reason" to reason, "commentId" to commentId).filterValues { it != null }, done = callback.done()) }

    /** 글이나 댓글을 번역한다. 언어는 [ChatMe.translateLanguages] 가운데 하나 */
    @JvmOverloads
    public fun translate(postId: String, target: String, commentId: String? = null, callback: ChatCallback<ChatPostTranslation>): Unit = ui.post {
        req("POST", postPath(postId, "/translations"), body = linkedMapOf("target" to target, "commentId" to commentId).filterValues { it != null }, done = callback.done()) {
            ChatPostTranslation(it.str("target") ?: target, it.str("text").orEmpty(), it.str("source"))
        }
    }

    /** 가지고 있는 것 가운데 가장 새것 */
    private fun now(post: ChatPost): ChatPost = lists.firstNotNullOfOrNull { it.find(post.id) } ?: post

    private fun put(post: ChatPost) {
        for (l in lists) l.put(post)
        listeners.emit { it.onPostChanged(post) }
    }

    /** 먼저 바꾸어 보이고, 실패하면 되돌린다 */
    private fun toggle(post: ChatPost, on: Boolean, path: String, callback: ChatCallback<ChatPost>?, flip: (ChatPost, Boolean) -> ChatPost) {
        val was = now(post)
        val next = flip(was, on)
        if (next !== was) put(next)
        act(if (on) "PUT" else "DELETE", path) { r ->
            if (r.isFailure && next !== was) put(flip(now(next), !on))
            callback.done()(r.map { now(next) })
        }
    }

    /** 반응을 누르거나 뗀다. 바로 보이고, 거절되면 되돌린다 */
    @JvmOverloads
    public fun react(post: ChatPost, key: String, on: Boolean = true, callback: ChatCallback<ChatPost>? = null): Unit = ui.post {
        toggle(post, on, postPath(post.id, "/reactions/${encode(key)}"), callback) { p, v ->
            if ((key in p.mine.reactions) == v) return@toggle p
            val by = if (v) 1 else -1
            p.copy(
                counts = p.counts.copy(reactions = counted(p.counts.reactions, key, by), reactionTotal = maxOf(0, p.counts.reactionTotal + by)),
                mine = p.mine.copy(reactions = if (v) p.mine.reactions + key else p.mine.reactions - key),
            )
        }
    }

    private fun counted(all: Map<String, Int>, key: String, by: Int): Map<String, Int> {
        val n = (all[key] ?: 0) + by
        return if (n > 0) all + (key to n) else all - key
    }

    /** 저장하거나 푼다. 바로 보이고, 거절되면 되돌린다 */
    @JvmOverloads
    public fun bookmark(post: ChatPost, on: Boolean = true, callback: ChatCallback<ChatPost>? = null): Unit = ui.post {
        toggle(post, on, postPath(post.id, "/bookmark"), callback) { p, v ->
            if (p.mine.bookmarked == v) return@toggle p
            p.copy(counts = p.counts.copy(bookmarks = maxOf(0, p.counts.bookmarks + if (v) 1 else -1)), mine = p.mine.copy(bookmarked = v))
        }
    }

    /** 화면에 보인 글. 추천 순서에서 낮아진다. 잇달아 불러도 모아서 보낸다 */
    public fun markSeen(posts: List<ChatPost>): Unit = ui.post {
        for (p in posts) if (!p.mine.seen && p.user.id != userId) seen.add(p.id)
        if (seen.isNotEmpty() && seenTimer == null) {
            seenTimer = ui.postDelayed(SEEN_DELAY_MS) {
                seenTimer = null
                val ids = seen.toList()
                seen.clear()
                for (part in ids.chunked(SEEN_MAX)) {
                    act("POST", "/posts/views", body = mapOf("ids" to part)) { r ->
                        r.onSuccess {
                            for (id in part) lists.firstNotNullOfOrNull { it.find(id) }?.let { put(it.copy(mine = it.mine.copy(seen = true))) }
                        }
                    }
                }
            }
        }
    }

    // ───────── 댓글 ─────────

    /** 글에 달린 댓글. 답글은 `parentId` 로 따로 받는다 */
    @JvmOverloads
    public fun comments(postId: String, query: ChatCommentQuery = ChatCommentQuery(), callback: ChatCallback<ChatPage<ChatComment>>): Unit = ui.post {
        val q = linkedMapOf("parentId" to query.parentId, "sort" to query.sort.name.lowercase(), "cursor" to query.cursor, "limit" to query.limit)
        req("GET", postPath(postId, "/comments"), q, done = callback.done()) { items(it, ChatParsing::comment) }
    }

    /** 댓글이나 답글을 단다 */
    @JvmOverloads
    public fun comment(postId: String, options: ChatCreateComment, callback: ChatCallback<ChatComment>? = null): Unit = ui.post {
        val body = linkedMapOf(
            "text" to options.text,
            "parentId" to options.parentId,
            "files" to options.files.ifEmpty { null }?.map(ChatParsing::fileBody),
            "mentions" to options.mentions.ifEmpty { null },
            "clientId" to (options.clientId ?: api.clientId()),
        ).filterValues { it != null }
        req("POST", postPath(postId, "/comments"), body = body, done = { r: Result<ChatComment> ->
            r.onSuccess { c ->
                listeners.emit { it.onCommentCreated(c) }
                reload(postId)
            }
            callback.done()(r)
        }, read = ChatParsing::comment)
    }

    private fun change(c: ChatComment) =
        listeners.emit { it.onCommentUpdated(ChatCommentChange(c.postId, c.id, c.text, c.editedAt, c.reactions, c.mine)) }

    /** 내 댓글을 고친다 */
    @JvmOverloads
    public fun editComment(postId: String, commentId: String, text: String, callback: ChatCallback<ChatComment>? = null): Unit = ui.post {
        req("PATCH", postPath(postId, "/comments/${encode(commentId)}"), body = mapOf("text" to text), done = { r: Result<ChatComment> ->
            r.onSuccess(::change)
            callback.done()(r)
        }, read = ChatParsing::comment)
    }

    /** 댓글을 지운다 (쓴 사람 · 글 쓴 사람 · 피드의 주인과 운영자) */
    @JvmOverloads
    public fun deleteComment(postId: String, commentId: String, callback: ChatCallback<Unit>? = null): Unit = ui.post {
        act("DELETE", postPath(postId, "/comments/${encode(commentId)}")) { r ->
            r.onSuccess {
                listeners.emit { it.onCommentDeleted(postId, commentId) }
                reload(postId)
            }
            callback.done()(r)
        }
    }

    /** 댓글에 반응한다. [ChatFeedsListener.onCommentUpdated] 로 바로 알리고, 거절되면 되돌린다 */
    @JvmOverloads
    public fun reactComment(comment: ChatComment, key: String, on: Boolean = true, callback: ChatCallback<ChatComment>? = null): Unit = ui.post {
        val next = if ((key in comment.mine) == on) comment else comment.copy(
            reactions = counted(comment.reactions, key, if (on) 1 else -1),
            mine = if (on) comment.mine + key else comment.mine - key,
        )
        if (next !== comment) change(next)
        act(if (on) "PUT" else "DELETE", postPath(comment.postId, "/comments/${encode(comment.id)}/reactions/${encode(key)}")) { r ->
            if (r.isFailure && next !== comment) change(comment)
            callback.done()(r.map { next })
        }
    }

    // ───────── 파일 ─────────

    /** 올리고, 글이나 댓글의 files 에 넣을 값을 돌려준다. onProgress 는 0 에서 1 까지, 메인 스레드에서 온다 */
    @JvmOverloads
    public fun upload(file: ChatUpload, onProgress: ((Double) -> Unit)? = null, callback: ChatCallback<ChatFile>): Unit =
        ui.post { api.upload("/feeds/files", file, onProgress, callback.done()) }

    /** 글이나 댓글에 붙은 파일을 볼 수 있는 주소 (잠시 동안만 열린다) */
    public fun fileUrl(postId: String, file: ChatFile, callback: ChatCallback<String>): Unit =
        ui.post { urls.get(postPath(postId, "/files"), file, callback.done()) }

    // ───────── 내 것 ─────────

    /** 내가 팔로우하는 피드. 기다리는 것도 있다 */
    @JvmOverloads
    public fun following(cursor: String? = null, limit: Int? = null, callback: ChatCallback<ChatPage<ChatFeed>>): Unit =
        ui.post { req("GET", "/me/following", mapOf("cursor" to cursor, "limit" to limit), done = callback.done()) { items(it, ChatParsing::feed) } }

    /** 저장한 글 (최근에 저장한 순서) */
    @JvmOverloads
    public fun bookmarks(cursor: String? = null, limit: Int? = null, callback: ChatCallback<ChatPage<ChatPost>>): Unit =
        ui.post { req("GET", "/me/bookmarks", mapOf("cursor" to cursor, "limit" to limit), done = callback.done()) { items(it, ChatParsing::post) } }

    public fun interests(callback: ChatCallback<ChatInterests>): Unit =
        ui.post { req("GET", "/me/interests", done = callback.done(), read = ::interestsOf) }

    /** 좋아하는 태그와 보지 않을 태그를 정한다. 넣은 것만 바뀐다 */
    @JvmOverloads
    public fun setInterests(liked: List<String>? = null, hidden: List<String>? = null, callback: ChatCallback<ChatInterests>? = null): Unit = ui.post {
        val body = linkedMapOf("liked" to liked, "hidden" to hidden).filterValues { it != null }
        req("PUT", "/me/interests", body = body, done = callback.done(), read = ::interestsOf)
    }

    private fun interestsOf(m: JsonMap) = ChatInterests(m.strings("liked"), m.strings("hidden"), m.strings("learned"))

    /** 내 소식. 받아도 읽은 것이 되지는 않는다 */
    @JvmOverloads
    public fun notices(cursor: String? = null, limit: Int? = null, callback: ChatCallback<ChatNoticePage>): Unit = ui.post {
        req("GET", "/me/notices", mapOf("cursor" to cursor, "limit" to limit), done = { r: Result<ChatNoticePage> ->
            r.onSuccess { unread(it.unread) }
            callback.done()(r)
        }) { m -> ChatNoticePage(m.objects("items").map(ChatParsing::notice), m.str("nextCursor"), m.int("unread") ?: 0) }
    }

    /** 읽은 것으로 한다. ids 를 넣지 않으면 모두다. 남은 안 읽은 수를 돌려준다 */
    @JvmOverloads
    public fun readNotices(ids: List<String>? = null, callback: ChatCallback<Int>? = null): Unit = ui.post {
        req("POST", "/me/notices/read", body = if (ids == null) emptyMap() else mapOf("ids" to ids), done = { r: Result<Int> ->
            r.onSuccess(::unread)
            callback.done()(r)
        }) { it.int("unread") ?: 0 }
    }

    private fun unread(n: Int) {
        if (n == unreadNotices) return
        unreadNotices = n
        listeners.emit { it.onUnreadNoticesChanged(n) }
    }

    // ───────── 실시간 ─────────

    /** 내 알림함에 온 것 */
    internal fun inbox(d: JsonMap) {
        when (d.str("type")) {
            "timeline" -> {
                val feed = d.str("feed") ?: return
                val post = d.str("postId") ?: return
                val user = d.str("userId").orEmpty()
                if (isAway(user)) return
                for (l in lists) l.announce(feed, post)
                listeners.emit { it.onTimeline(feed, post, user) }
            }
            "notice" -> {
                val notice = ChatNoticeEvent(d.str("notice").orEmpty(), d.str("userId").orEmpty(), d.str("postId"), d.str("feed"))
                listeners.emit { it.onNotice(notice) }
                unread(unreadNotices + 1)
            }
        }
    }

    internal fun updated(d: JsonMap) {
        val id = d.str("postId") ?: return
        val old = lists.firstNotNullOfOrNull { it.find(id) } ?: return
        val editedAt = d.str("editedAt")
        put(old.copy(text = d.str("text") ?: old.text, editedAt = editedAt, counts = d.obj("counts")?.let(ChatParsing::postCounts) ?: old.counts))
        // 고친 글이면 파일 · 태그도 바뀌었을 수 있다
        if (editedAt != old.editedAt) reload(id)
    }

    internal fun commented(d: JsonMap) {
        val post = d.str("postId") ?: return
        if (d.str("type") == "comment.created") {
            val c = d.obj("comment")?.let(ChatParsing::comment) ?: return
            if (c.user?.let { isAway(it.id) } != true) listeners.emit { it.onCommentCreated(c) }
            return
        }
        val id = d.str("commentId") ?: return
        if (d.str("type") == "comment.deleted") {
            listeners.emit { it.onCommentDeleted(post, id) }
        } else {
            val change = ChatCommentChange(post, id, d.str("text"), d.str("editedAt"), ChatParsing.reactions(d.obj("reactions")), null)
            listeners.emit { it.onCommentUpdated(change) }
        }
    }

    private companion object {
        const val SEEN_DELAY_MS = 1_000L

        /** 한 번에 보낼 수 있는 수 */
        const val SEEN_MAX = 100
    }
}
