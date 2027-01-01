package im.onecloud.onesdk.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 활동 피드 — 목록 · 글 · 반응 · 댓글 · 실시간 · 내 소식 */
class ChatFeedsTest {
    private val p = FakeChatPlatform()

    private fun user(id: String) = mapOf("id" to id, "name" to id, "avatarUrl" to null)

    private fun post(id: String, text: String = "글 $id", by: String = "lee", likes: Int = 0, liked: Boolean = false, more: Map<String, Any?> = emptyMap()): Map<String, Any?> = mapOf(
        "id" to id, "type" to "post", "user" to user(by), "text" to text, "files" to listOf<Any>(), "data" to emptyMap<String, Any?>(), "tags" to listOf<String>(),
        "createdAt" to "2027-01-01T00:00:00.000Z", "editedAt" to null, "feeds" to listOf("user:$by"), "public" to true, "mentions" to listOf<String>(), "repostOf" to null,
        "counts" to mapOf<String, Any?>("reactions" to (if (likes > 0) mapOf("👍" to likes) else emptyMap<String, Int>()), "reactionTotal" to likes, "comments" to 0, "reposts" to 0, "bookmarks" to 0, "views" to 0),
        "mine" to mapOf("reactions" to (if (liked) listOf("👍") else emptyList()), "bookmarked" to false, "seen" to false), "hidden" to false, "expiresAt" to null,
    ) + more

    private fun comment(id: String, text: String = "댓글", by: String = "lee") =
        mapOf("id" to id, "postId" to "p1", "parentId" to null, "depth" to 0, "user" to user(by), "text" to text, "reactions" to mapOf("👍" to 1), "mine" to listOf<String>(), "replies" to 0, "deleted" to false, "createdAt" to "2027-01-01T00:00:00.000Z")

    private fun page(vararg items: Map<String, Any?>, next: String? = null, more: Map<String, Any?> = emptyMap()) = mapOf("items" to items.toList(), "nextCursor" to next) + more

    private fun ChatPostList.ids() = items.map { it.id }

    /** 피드 하나를 열고 방에 붙는다 */
    private fun watching(vararg items: Map<String, Any?>, query: ChatPostQuery = ChatPostQuery()): Pair<ChatClient, ChatPostList> {
        val c = p.connected()
        p.routes["GET /feeds/group%3Ahiking/posts"] = { page(*items, more = mapOf("pinned" to listOf<Any>())) }
        p.routes["POST /feeds/group%3Ahiking/watch"] = {
            mapOf("roomId" to "room9", "token" to "w${p.at("POST /feeds/group%3Ahiking/watch").size}", "expiresAt" to "2027-01-01T01:00:00.000Z")
        }
        val list = c.feeds.posts("group:hiking", query)
        list.load()
        p.last("room9").init()
        return c to list
    }

    private fun live(type: String, more: Map<String, Any?> = emptyMap()) = p.last("room9").event("feed", mapOf("type" to type, "feed" to "group:hiking") + more)

    private fun counts(likes: Int, comments: Int = 0) = mapOf("reactions" to mapOf("👍" to likes), "reactionTotal" to likes, "comments" to comments, "reposts" to 0, "bookmarks" to 0, "views" to 0)

    // ───────── 설정 · 주소 ─────────

    @Test
    fun meFeedsIsOffOnOlderServers() {
        assertEquals(ChatFeedSettings(false, 0, 0), p.connected().me?.feeds)
        val old = p.routes["GET /me"]!!
        p.routes["GET /me"] = { call -> (old(call) as Map<*, *>) + ("feeds" to mapOf("enabled" to true, "postMax" to 5000, "commentMax" to 2000)) }
        assertEquals(ChatFeedSettings(true, 5000, 2000), p.connected().me?.feeds)
    }

    @Test
    fun percentEncodesFeedIds() {
        val c = p.connected()
        c.feeds.follow("user:김 하늘?")
        assertEquals("/feeds/user%3A%EA%B9%80%20%ED%95%98%EB%8A%98%3F/follow", p.calls.last().path)
        c.feeds.pin("news:a+b", "p1")
        assertEquals("/feeds/news%3Aa%2Bb/pins/p1", p.calls.last().path)
    }

    // ───────── 목록 ─────────

    @Test
    fun listsAndLoadsMoreOnce() {
        val c = p.connected()
        p.routes["GET /timeline?sort=foryou&type=photo%2Cpost&limit=2"] = { page(post("a"), post("b"), next = "n1") }
        p.routes["GET /timeline?sort=foryou&type=photo%2Cpost&cursor=n1&limit=2"] = { page(post("b"), post("c")) }
        val list = c.feeds.timeline(ChatPostQuery(ChatPostSort.FORYOU, types = listOf("photo", "post"), limit = 2))
        list.load()
        list.load()
        assertEquals(listOf("a", "b"), list.ids())
        assertTrue(list.hasMore)
        p.hold = true
        val got = Got<Unit>()
        list.loadMore(got)
        list.loadMore(got)
        p.release()
        assertEquals(2, got.count)
        assertEquals(listOf("a", "b", "c"), list.ids())
        assertFalse(list.hasMore)
        assertEquals(2, p.calls.count { it.path.startsWith("/timeline") })
    }

    @Test
    fun refreshDropsOldNextPageAndFailureKeepsList() {
        val c = p.connected()
        p.routes["GET /posts"] = { page(post("a"), next = "n1") }
        val list = c.feeds.explore()
        list.load()
        p.hold = true
        list.loadMore()
        list.refresh()
        p.release()
        assertEquals(listOf("a"), list.ids())
        p.routes["GET /posts"] = { p.refuse(409, "FEEDS_OFF") }
        val got = Got<Unit>()
        list.refresh(got)
        assertEquals("FEEDS_OFF", got.error?.code)
        assertEquals(listOf("a"), list.ids())
    }

    @Test
    fun closingEndsWaitingLoad() {
        val c = p.connected()
        p.routes["GET /timeline"] = { page(post("a")) }
        val list = c.feeds.timeline()
        val got = Got<Unit>()
        p.hold = true
        list.load(got)
        list.close()
        p.release()
        assertEquals("CLOSED", got.error?.code)
        assertEquals(1, got.count)
        assertTrue(list.items.isEmpty())
        list.load()
        assertEquals(listOf("a"), list.ids())
    }

    @Test
    fun readsAggregatedGroupsEvenWhenNotAsked() {
        val (c, list) = watching()
        // 콘솔에서 묶기로 한 종류의 피드는 aggregate 를 넣지 않아도 묶여 온다
        p.routes["GET /feeds/group%3Ahiking/posts"] = {
            mapOf("groups" to listOf(mapOf("key" to "photo:lee:2027-01-01", "count" to 7, "users" to listOf(user("lee")), "posts" to listOf(post("a"), post("b")))), "nextCursor" to "b", "pinned" to listOf<Any>())
        }
        list.refresh()
        assertEquals(7, list.groups.single().count)
        assertTrue(list.items.isEmpty())
        assertTrue(list.hasMore)
        c.feeds.react(list.groups[0].posts[0], "👍")
        assertEquals(listOf("👍"), list.groups[0].posts[0].mine.reactions)
        // 묶은 목록에는 끼워 넣지 않는다
        live("post.created", mapOf("post" to post("z")))
        assertEquals(1, list.fresh)
        live("post.deleted", mapOf("postId" to "a"))
        assertEquals(listOf("b"), list.groups[0].posts.map { it.id })
    }

    @Test
    fun toleratesUnknownAndMissingFields() {
        val c = p.connected()
        p.routes["GET /posts/x"] = { mapOf("id" to "x", "repostOf" to mapOf("id" to "o", "post" to null), "future" to 1, "counts" to mapOf("reactions" to mapOf("👍" to 2, "bad" to "x"))) }
        val got = Got<ChatPost>()
        c.feeds.getPost("x", got)
        assertEquals(ChatRepost("o", null), got.value?.repostOf)
        assertEquals(2, got.value?.counts?.reactionTotal)
        p.routes["GET /feeds/user%3Alee"] = { mapOf("id" to "user:lee", "visibility" to "future", "following" to "pending", "role" to "guide") }
        val feed = Got<ChatFeed>()
        c.feeds.feed("user:lee", feed)
        assertEquals(ChatFeedVisibility.PRIVATE, feed.value?.visibility)
        assertEquals(ChatFollowStatus.PENDING, feed.value?.following)
        assertEquals("guide", feed.value?.role)
        assertEquals(false, feed.value?.canPost)
    }

    // ───────── 글 ─────────

    @Test
    fun createdPostShowsInOpenLists() {
        val c = p.connected()
        p.routes["GET /timeline"] = { page(post("a")) }
        val mine = c.feeds.timeline().also { it.load() }
        val story = c.feeds.timeline(ChatPostQuery(group = "story")).also { it.load() }
        p.routes["POST /posts"] = { post("b", it.body?.get("text") as String, "kim") }
        val got = Got<ChatPost>()
        c.feeds.post(ChatCreatePost("안녕", tags = listOf("커피")), got)
        assertEquals("b", got.value?.id)
        assertEquals(listOf("b", "a"), mine.ids())
        assertEquals(listOf("a"), story.ids())
        assertEquals(setOf("text", "tags", "clientId"), p.at("POST /posts").single().body?.keys)
        // 다시 보낼 때는 앱이 정한 값을 그대로 쓴다
        c.feeds.post(ChatCreatePost("안녕", clientId = "d1"))
        assertEquals("d1", p.at("POST /posts").last().body?.get("clientId"))
        assertEquals(listOf("b", "a"), mine.ids())
    }

    @Test
    fun repostRefreshesOriginalCounts() {
        val c = p.connected()
        p.routes["GET /timeline"] = { page(post("a")) }
        val list = c.feeds.timeline().also { it.load() }
        p.routes["POST /posts"] = { post("b", "", "kim", more = mapOf("repostOf" to mapOf("id" to "a", "post" to post("a")))) }
        p.routes["GET /posts/a"] = { post("a", more = mapOf("counts" to counts(0) + ("reposts" to 1))) }
        c.feeds.post(ChatCreatePost(repostOf = "a"))
        assertEquals(1, list.items[1].counts.reposts)
        p.routes["DELETE /posts/a"] = { mapOf("ok" to true) }
        c.feeds.deletePost("a")
        assertEquals(listOf("b"), list.ids())
        assertNull(list.items[0].repostOf?.post)
    }

    @Test
    fun reactionAndBookmarkShowAtOnceAndRollBackWhenRefused() {
        val c = p.connected()
        p.routes["GET /timeline"] = { page(post("a", likes = 1)) }
        val list = c.feeds.timeline().also { it.load() }
        val heard = mutableListOf<Int>()
        c.feeds.addListener(object : ChatFeedsListener() {
            override fun onPostChanged(post: ChatPost) {
                heard.add(post.counts.reactionTotal)
            }
        })
        p.routes["PUT /posts/a/reactions/%F0%9F%91%8D"] = { p.refuse(403, "FEED_BANNED") }
        p.hold = true
        val got = Got<ChatPost>()
        c.feeds.react(list.items[0], "👍", callback = got)
        assertEquals(ChatPostMine(listOf("👍")), list.items[0].mine)
        assertEquals(mapOf("👍" to 2), list.items[0].counts.reactions)
        p.release()
        assertEquals("FEED_BANNED", got.error?.code)
        assertEquals(mapOf("👍" to 1), list.items[0].counts.reactions)
        assertEquals(ChatPostMine(), list.items[0].mine)
        assertEquals(listOf(2, 1), heard)

        c.feeds.bookmark(list.items[0], callback = got)
        assertEquals(true, got.value?.mine?.bookmarked)
        assertEquals(1, list.items[0].counts.bookmarks)
        p.routes["DELETE /posts/a/bookmark"] = { p.offline() }
        c.feeds.bookmark(list.items[0], false)
        assertTrue(list.items[0].mine.bookmarked)
        assertEquals(1, list.items[0].counts.bookmarks)
    }

    @Test
    fun seenPostsAreGathered() {
        val c = p.connected()
        p.routes["GET /timeline"] = { page(post("a"), post("b"), post("mine", by = "kim")) }
        val list = c.feeds.timeline().also { it.load() }
        c.feeds.markSeen(listOf(list.items[0]))
        c.feeds.markSeen(list.items)
        p.advance(1_000)
        assertEquals(listOf(listOf("a", "b")), p.at("POST /posts/views").map { it.body?.get("ids") })
        assertTrue(list.items[0].mine.seen)
        c.feeds.markSeen(list.items)
        p.advance(1_000)
        assertEquals(1, p.at("POST /posts/views").size)
    }

    // ───────── 댓글 ─────────

    @Test
    fun commentsAreListedWrittenAndRolledBack() {
        val c = p.connected()
        p.routes["GET /timeline"] = { page(post("p1")) }
        val list = c.feeds.timeline().also { it.load() }
        p.routes["GET /posts/p1/comments?parentId=c0&sort=oldest&limit=50"] = { page(comment("c1"), next = "c1") }
        val got = Got<ChatPage<ChatComment>>()
        c.feeds.comments("p1", ChatCommentQuery("c0", ChatCommentSort.OLDEST), got)
        assertEquals("c1", got.value?.nextCursor)
        val first = got.value!!.items.single()

        val changes = mutableListOf<ChatCommentChange>()
        val made = mutableListOf<String>()
        c.feeds.addListener(object : ChatFeedsListener() {
            override fun onCommentCreated(comment: ChatComment) {
                made.add(comment.text)
            }

            override fun onCommentUpdated(change: ChatCommentChange) {
                changes.add(change)
            }
        })
        p.routes["POST /posts/p1/comments"] = { comment("c2", it.body?.get("text") as String, "kim") }
        p.routes["GET /posts/p1"] = { post("p1", more = mapOf("counts" to counts(0, comments = 1))) }
        c.feeds.comment("p1", ChatCreateComment("저요", parentId = "c0"))
        assertEquals(listOf("저요"), made)
        assertEquals(setOf("text", "parentId", "clientId"), p.at("POST /posts/p1/comments").single().body?.keys)
        assertEquals(1, list.items[0].counts.comments)

        p.routes["PUT /posts/p1/comments/c1/reactions/%F0%9F%91%8D"] = { p.refuse(503) }
        c.feeds.reactComment(first, "👍")
        assertEquals(listOf(2, 1), changes.map { it.reactions["👍"] })
        assertEquals(listOf("👍"), changes[0].applyTo(first).mine)
        assertEquals(first, changes[1].applyTo(changes[0].applyTo(first)))
    }

    // ───────── 실시간 ─────────

    @Test
    fun followsLiveEvents() {
        val (c, list) = watching(post("a", likes = 1, liked = true))
        assertEquals(mapOf<String, Any?>("token" to "w1"), p.last("room9").sent.single())
        live("post.created", mapOf("post" to post("b") - "mine"))
        live("post.created", mapOf("post" to post("b") - "mine"))
        assertEquals(listOf("b", "a"), list.ids())
        live("post.updated", mapOf("postId" to "a", "text" to "글 a", "editedAt" to null, "counts" to counts(5, comments = 2)))
        assertEquals(5, list.items[1].counts.reactionTotal)
        assertEquals(2, list.items[1].counts.comments)
        assertEquals(listOf("👍"), list.items[1].mine.reactions)
        assertEquals(0, p.at("GET /posts/a").size)
        // 고친 글은 파일 · 태그까지 새로 받는다
        p.routes["GET /posts/a"] = { post("a", "고침", more = mapOf("tags" to listOf("산"), "editedAt" to "2027-01-01T00:01:00.000Z")) }
        live("post.updated", mapOf("postId" to "a", "text" to "고침", "editedAt" to "2027-01-01T00:01:00.000Z", "counts" to counts(5)))
        assertEquals(listOf("산"), list.items[1].tags)
        live("post.future", mapOf("postId" to "a"))
        live("post.deleted", mapOf("postId" to "a"))
        assertEquals(listOf("b"), list.ids())
        // 차단한 사람의 글은 끼워 넣지 않는다
        c.block("park")
        live("post.created", mapOf("post" to post("x", by = "park")))
        assertEquals(listOf("b"), list.ids())
        list.close()
        assertTrue(p.live("room9").isEmpty())
    }

    @Test
    fun liveCommentsAndFeedEvents() {
        val (c, list) = watching(post("p1"))
        val heard = mutableListOf<String>()
        c.feeds.addListener(object : ChatFeedsListener() {
            override fun onCommentCreated(comment: ChatComment) {
                heard.add("+${comment.id}")
            }

            override fun onCommentUpdated(change: ChatCommentChange) {
                heard.add("~${change.commentId}:${change.text}:${change.reactions}")
            }

            override fun onCommentDeleted(postId: String, commentId: String) {
                heard.add("-$commentId")
            }

            override fun onFeedChanged(feedId: String) {
                heard.add(feedId)
            }
        })
        val closed = mutableListOf<String>()
        list.addListener(object : ChatPostListListener() {
            override fun onClosed(list: ChatPostList, error: ChatException) {
                closed.add(error.code)
            }
        })
        live("comment.created", mapOf("postId" to "p1", "comment" to comment("c1") - "mine"))
        live("comment.updated", mapOf("postId" to "p1", "commentId" to "c1", "reactions" to mapOf("👍" to 3)))
        live("comment.deleted", mapOf("postId" to "p1", "commentId" to "c1"))
        live("feed.updated")
        assertEquals(listOf("+c1", "~c1:null:{👍=3}", "-c1", "group:hiking"), heard)
        p.routes["GET /feeds/group%3Ahiking/posts"] = { page(post("p1"), more = mapOf("pinned" to listOf(post("p1")))) }
        live("pins")
        assertEquals(listOf("p1"), list.pinned.map { it.id })
        live("feed.deleted")
        assertEquals(listOf("FEED_DELETED"), closed)
        assertTrue(p.live("room9").isEmpty())
    }

    @Test
    fun reconnectReloadsFirstPageAndKeepsOlderOnes() {
        val (_, list) = watching(post("d"), post("c"))
        p.routes["GET /feeds/group%3Ahiking/posts"] = { page(post("d"), post("c"), next = "c") }
        list.refresh()
        p.routes["GET /feeds/group%3Ahiking/posts?sort=latest&cursor=c&limit=20"] = { page(post("b"), post("a")) }
        list.loadMore()
        assertEquals(listOf("d", "c", "b", "a"), list.ids())
        // 끊긴 사이 d 가 지워지고 e 가 올라왔다
        p.routes["GET /feeds/group%3Ahiking/posts"] = { page(post("e"), post("c", "고침"), next = "c") }
        p.last("room9").lose()
        p.advance(500)
        p.last("room9").init()
        assertEquals(listOf("e", "c", "b", "a"), list.ids())
        assertEquals("고침", list.items[1].text)
        assertFalse(list.hasMore)
        // 사이가 비었으면 처음부터
        p.routes["GET /feeds/group%3Ahiking/posts"] = { page(post("z"), post("y"), next = "y") }
        p.last("room9").lose()
        p.advance(500)
        p.last("room9").init()
        assertEquals(listOf("z", "y"), list.ids())
        assertTrue(list.hasMore)
    }

    @Test
    fun watchesAgainWhenTokenExpired() {
        val (_, list) = watching(post("a"))
        p.last("room9").event("realtime-error", mapOf("status" to 401, "code" to "INVALID_VIEWER_TOKEN"))
        p.advance(500)
        p.last("room9").open()
        assertEquals("w2", p.last("room9").sent.single()["token"])
        // 내보내졌다
        p.routes["POST /feeds/group%3Ahiking/watch"] = { p.refuse(403, "FEED_BANNED") }
        p.last("room9").event("realtime-error", mapOf("status" to 401, "code" to "INVALID_VIEWER_TOKEN"))
        assertEquals(ChatConnectionStatus.STOPPED, list.status)
    }

    @Test
    fun postsArrivingWhileLoadingAreKept() {
        val (_, list) = watching(post("a"), post("b"))
        p.hold = true
        list.refresh()
        live("post.created", mapOf("post" to post("c")))
        live("post.deleted", mapOf("postId" to "b"))
        p.release()
        assertEquals(listOf("c", "a"), list.ids())
    }

    @Test
    fun filteredListOnlyCountsNewPosts() {
        val (_, list) = watching(post("a"), query = ChatPostQuery(ChatPostSort.POPULAR))
        live("post.created", mapOf("post" to post("b")))
        assertEquals(listOf("a"), list.ids())
        assertEquals(1, list.fresh)
    }

    @Test
    fun timelineCountsFreshPostsUntilRefresh() {
        val c = p.connected()
        p.routes["GET /timeline"] = { page(post("a")) }
        val all = c.feeds.timeline().also { it.load() }
        val group = c.feeds.timeline(ChatPostQuery(group = "group")).also { it.load() }
        fun tell(feed: String, id: String, user: String = "lee") =
            p.last("inbox1").event("feed", mapOf("type" to "timeline", "feed" to feed, "postId" to id, "userId" to user))
        tell("user:lee", "b")
        tell("user:lee", "b")
        tell("group:hiking", "c")
        c.muteUser("park")
        tell("user:park", "d", "park")
        assertEquals(2, all.fresh)
        assertEquals(1, group.fresh)
        assertEquals(listOf("a"), all.ids())
        p.routes["GET /timeline"] = { page(post("c"), post("b"), post("a")) }
        all.refresh()
        assertEquals(0, all.fresh)
        assertEquals(listOf("c", "b", "a"), all.ids())
        // 알림함이 끊긴 동안 올라온 글도 센다
        p.routes["GET /timeline"] = { page(post("e"), post("d"), post("c")) }
        p.last("inbox1").lose()
        p.advance(500)
        p.last("inbox1").init()
        assertEquals(2, all.fresh)
        assertEquals(listOf("c", "b", "a"), all.ids())
        // 끊으면 목록도 닫힌다
        c.disconnect()
        assertFalse(all.isLoaded)
    }

    // ───────── 내 소식 · 파일 ─────────

    @Test
    fun noticesKeepUnreadCount() {
        val c = p.connected()
        val unread = mutableListOf<Int>()
        val heard = mutableListOf<ChatNoticeEvent>()
        c.feeds.addListener(object : ChatFeedsListener() {
            override fun onNotice(notice: ChatNoticeEvent) {
                heard.add(notice)
            }

            override fun onUnreadNoticesChanged(count: Int) {
                unread.add(count)
            }
        })
        p.last("inbox1").event("feed", mapOf("type" to "notice", "notice" to "comment", "userId" to "lee", "postId" to "a"))
        assertEquals(listOf(ChatNoticeEvent("comment", "lee", "a", null)), heard)
        p.routes["GET /me/notices"] = {
            page(mapOf("id" to "reaction:a", "type" to "reaction", "users" to listOf(user("lee")), "count" to 4, "postId" to "a", "read" to false, "at" to "2027-01-01T00:00:00.000Z"), next = "1", more = mapOf("unread" to 3))
        }
        val got = Got<ChatNoticePage>()
        c.feeds.notices(callback = got)
        assertEquals(4, got.value?.items?.single()?.count)
        p.routes["POST /me/notices/read"] = { mapOf("unread" to if (it.body?.containsKey("ids") == true) 2 else 0) }
        c.feeds.readNotices(listOf("reaction:a"))
        c.feeds.readNotices()
        assertEquals(listOf(1, 3, 2, 0), unread)
        assertEquals(emptyMap<String, Any?>(), p.at("POST /me/notices/read").last().body)
    }

    @Test
    fun uploadsFeedFile() {
        val c = p.connected()
        p.routes["POST /feeds/files"] = { mapOf("file" to mapOf("key" to "chat/feeds/u/a.jpg", "name" to "a.jpg"), "upload" to mapOf("url" to "https://bucket.test/a")) }
        val got = Got<ChatFile>()
        c.feeds.upload(ChatUpload("a.jpg", "image/jpeg", 3) { byteArrayOf(1).inputStream() }, callback = got)
        assertEquals("chat/feeds/u/a.jpg", got.value?.key)
        p.routes["GET /posts/p1/files"] = { mapOf("url" to "https://bucket.test/view", "expiresIn" to 100) }
        val url = Got<String>()
        repeat(2) { c.feeds.fileUrl("p1", got.value!!, url) }
        assertEquals("https://bucket.test/view", url.value)
        assertEquals(1, p.at("GET /posts/p1/files?key=chat%2Ffeeds%2Fu%2Fa.jpg").size)
    }

    @Test
    fun followersAndInterests() {
        val c = p.connected()
        p.routes["PUT /feeds/story%3Alee/follow"] = { mapOf("status" to "pending") }
        val status = Got<ChatFollowStatus>()
        c.feeds.follow("story:lee", status)
        assertEquals(ChatFollowStatus.PENDING, status.value)
        c.feeds.setFollower("story:kim", "lee", accept = true)
        assertEquals(mapOf<String, Any?>("status" to "active"), p.at("PATCH /feeds/story%3Akim/followers/lee").single().body)
        c.feeds.setInterests(hidden = emptyList())
        assertEquals(mapOf<String, Any?>("hidden" to emptyList<String>()), p.at("PUT /me/interests").single().body)
        c.feeds.update("group:hiking", ChatFeedUpdate(name = "산", coverUrl = ""))
        assertEquals(mapOf("name" to "산", "coverUrl" to null), p.at("PATCH /feeds/group%3Ahiking").single().body)
    }
}
