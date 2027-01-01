package im.onecloud.onesdk.chat.ui

import im.onecloud.onesdk.chat.ChatComment
import im.onecloud.onesdk.chat.ChatCommentChange
import im.onecloud.onesdk.chat.ChatPage
import im.onecloud.onesdk.chat.ChatPost
import im.onecloud.onesdk.chat.ChatPostGroup
import im.onecloud.onesdk.chat.ChatRepost
import im.onecloud.onesdk.chat.ChatUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedLogicTest {
    private fun post(id: String, by: String = "lee", text: String = "글") = ChatPost(id, "post", ChatUser(by, by), text)

    private fun c(id: String, parent: String? = null, replies: Int = 0) =
        ChatComment(id, "p", parent, if (parent == null) 0 else 1, ChatUser("lee", "lee"), "댓글 $id", replies = replies, createdAt = "2027-01-01T00:00:0$id.000Z")

    private fun page(vararg items: ChatComment, next: String? = null) = ChatPage(items.toList(), next)

    private fun CommentTree.brief() = rows().map {
        when (it) {
            is CommentRow.Item -> "${"-".repeat(it.level)}${it.comment.id}${if (it.comment.deleted) "x" else ""}"
            is CommentRow.Replies -> "${"-".repeat(it.level)}답글${it.count}"
            is CommentRow.More -> "${"-".repeat(it.level)}더"
        }
    }

    @Test
    fun pinnedPostsComeFirstAndOnce() {
        val rows = postRows(listOf(post("a"), post("b")), emptyList(), listOf(post("b")))
        assertEquals(listOf("pin:b", "a"), rows.map { it.key })
        assertTrue((rows[0] as PostRow.Post).pinned)
    }

    @Test
    fun groupedPostsTellHowManyAreHidden() {
        val group = ChatPostGroup("photo", 7, listOf(ChatUser("lee", "lee")), listOf(post("a"), post("b")))
        val rows = postRows(emptyList(), listOf(group, group.copy(key = "post", count = 1, posts = listOf(post("c")))), emptyList())
        assertEquals(listOf("a", "b", "rest:photo", "c"), rows.map { it.key })
        assertEquals(5, (rows[2] as PostRow.Rest).count)
    }

    @Test
    fun postActionsFollowOwnerAndManager() {
        assertEquals(listOf(PostAction.COPY, PostAction.EDIT, PostAction.REMOVE), postActions(post("a", "kim"), "kim", manage = false, translate = true))
        assertEquals(listOf(PostAction.TRANSLATE, PostAction.COPY, PostAction.REPORT), postActions(post("a"), "kim", manage = false, translate = true))
        assertEquals(listOf(PostAction.PIN, PostAction.TAKE_OUT, PostAction.REPORT), postActions(post("a", text = ""), "kim", manage = true, translate = true))
    }

    @Test
    fun takingOutOfOnlyFeedAsksFirst() {
        assertTrue(takeOutRemoves(post("a").copy(feeds = listOf("group:a"))))
        assertTrue(takeOutRemoves(post("a")))
        assertFalse(takeOutRemoves(post("a").copy(feeds = listOf("group:a", "user:lee"))))
    }

    @Test
    fun repostingPlainRepostSharesOriginal() {
        val origin = ChatRepost("o", null)
        assertEquals("o", repostTarget(post("a", text = "").copy(repostOf = origin)))
        assertEquals("a", repostTarget(post("a").copy(repostOf = origin)))
        assertEquals("a", repostTarget(post("a", text = "")))
    }

    @Test
    fun unknownNoticeHasNoSentence() {
        assertEquals(R.string.onesdk_chat_n_follow_request, noticeText("follow_request"))
        assertNull(noticeText("future"))
    }

    // ───────── 댓글 ─────────

    @Test
    fun opensRepliesUnderTheirComment() {
        var t = CommentTree()
        assertFalse(t.isLoaded)
        t = t.page(null, page(c("1", replies = 2), c("2"), next = "n"), more = false)
        assertEquals(listOf("1", "-답글2", "2", "더"), t.brief())
        t = t.page("1", page(c("3", "1"), next = "m"), more = false)
        assertEquals(listOf("1", "-3", "-더", "2", "더"), t.brief())
        t = t.page("1", page(c("4", "1")), more = true).page(null, page(c("2"), c("5")), more = true)
        assertEquals(listOf("1", "-3", "-4", "2", "5"), t.brief())
    }

    @Test
    fun sameCommentIsCountedOnce() {
        var t = CommentTree().page(null, page(c("1")), more = false)
        // 접힌 댓글의 답글은 수만 오른다. 내가 쓴 것은 실시간으로 한 번 더 온다
        t = t.add(c("2", "1")).add(c("2", "1"))
        assertEquals(listOf("1", "-답글1"), t.brief())
        t = t.page("1", page(c("2", "1")), more = false).add(c("3", "1")).add(c("3", "1"))
        assertEquals(listOf("1", "-2", "-3"), t.brief())
        assertEquals(2, t.find("1")?.replies)
        t = t.add(c("4"))
        assertEquals(listOf("1", "-2", "-3", "4"), t.brief())
    }

    @Test
    fun deletedCommentKeepsPlaceWhileItHasReplies() {
        var t = CommentTree().page(null, page(c("1", replies = 1), c("4")), more = false).page("1", page(c("2", "1")), more = false)
        assertEquals(listOf("1x", "-2", "4"), t.remove("1").brief())
        assertEquals("", t.remove("1").find("1")?.text)
        t = t.remove("2")
        assertEquals(0, t.find("1")?.replies)
        assertEquals(listOf("4"), t.remove("1").brief())
        assertEquals(t, t.remove("9"))
        assertTrue(t.remove("1").remove("4").isEmpty)
    }

    @Test
    fun appliesChangesAtAnyDepth() {
        val t = CommentTree().page(null, page(c("1", replies = 1)), more = false).page("1", page(c("2", "1")), more = false)
            .change(ChatCommentChange("p", "2", null, null, mapOf(LIKE to 3), listOf(LIKE)))
        assertEquals("댓글 2", t.find("2")?.text)
        assertEquals(mapOf(LIKE to 3), t.find("2")?.reactions)
        assertEquals(listOf(LIKE), t.find("2")?.mine)
    }
}
