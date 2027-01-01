package im.onecloud.onesdk.chat.ui

import im.onecloud.onesdk.chat.ChatComment
import im.onecloud.onesdk.chat.ChatCommentChange
import im.onecloud.onesdk.chat.ChatPage
import im.onecloud.onesdk.chat.ChatPost
import im.onecloud.onesdk.chat.ChatPostGroup

/** 답글은 여기까지만 달 수 있다 */
internal const val DEPTH_MAX = 5

/** 피드 화면의 한 줄 */
internal sealed interface PostRow {
    val key: String

    data class Post(override val key: String, val post: ChatPost, val pinned: Boolean) : PostRow

    /** 묶인 글 가운데 보이지 않는 수 */
    data class Rest(override val key: String, val count: Int) : PostRow
}

/** 고정한 글을 먼저, 같은 글은 한 번만 */
internal fun postRows(items: List<ChatPost>, groups: List<ChatPostGroup>, pinned: List<ChatPost>): List<PostRow> {
    val used = pinned.mapTo(HashSet()) { it.id }
    val out = ArrayList<PostRow>()
    for (p in pinned) out.add(PostRow.Post("pin:${p.id}", p, true))
    for (p in items) if (used.add(p.id)) out.add(PostRow.Post(p.id, p, false))
    for (g in groups) {
        for (p in g.posts) if (used.add(p.id)) out.add(PostRow.Post(p.id, p, false))
        if (g.count > g.posts.size) out.add(PostRow.Rest("rest:${g.key}", g.count - g.posts.size))
    }
    return out
}

internal enum class PostAction { TRANSLATE, COPY, EDIT, PIN, TAKE_OUT, REPORT, REMOVE }

/** 이 글에 할 수 있는 일. manage 는 보고 있는 피드의 주인이나 운영자인지 */
internal fun postActions(p: ChatPost, me: String, manage: Boolean, translate: Boolean): List<PostAction> {
    val mine = p.user.id == me
    return listOf(
        PostAction.TRANSLATE to (translate && !mine && p.text.isNotEmpty()),
        PostAction.COPY to p.text.isNotEmpty(),
        PostAction.EDIT to mine,
        PostAction.PIN to manage,
        PostAction.TAKE_OUT to (manage && !mine),
        PostAction.REPORT to !mine,
        PostAction.REMOVE to mine,
    ).filter { it.second }.map { it.first }
}

/** 하나뿐인 피드에서 빼면 서버가 글을 지운다. 그때는 먼저 물어본다 */
internal fun takeOutRemoves(p: ChatPost): Boolean = p.feeds.size <= 1

/** 말없이 공유한 글을 다시 공유하면 원래 글을 공유한다 */
internal fun repostTarget(p: ChatPost): String = p.repostOf?.takeIf { p.text.isEmpty() && p.files.isEmpty() }?.id ?: p.id

/** 모르는 종류면 null 이고, 이름만 보인다 */
internal fun noticeText(type: String): Int? = when (type) {
    "follow" -> R.string.onesdk_chat_n_follow
    "follow_request" -> R.string.onesdk_chat_n_follow_request
    "follow_accepted" -> R.string.onesdk_chat_n_follow_accepted
    "reaction" -> R.string.onesdk_chat_n_reaction
    "comment" -> R.string.onesdk_chat_n_comment
    "reply" -> R.string.onesdk_chat_n_reply
    "mention" -> R.string.onesdk_chat_n_mention
    "repost" -> R.string.onesdk_chat_n_repost
    else -> null
}

// ───────── 댓글 ─────────

internal sealed interface CommentRow {
    val key: String

    data class Item(val comment: ChatComment, val level: Int) : CommentRow {
        override val key: String get() = comment.id
    }

    /** 접힌 답글을 펼친다 */
    data class Replies(val parentId: String, val count: Int, val level: Int) : CommentRow {
        override val key: String get() = "replies:$parentId"
    }

    /** 다음 쪽을 받는다 */
    data class More(val parentId: String?, val cursor: String, val level: Int) : CommentRow {
        override val key: String get() = "more:$parentId"
    }
}

/** 글 하나의 댓글과 펼친 답글. 오래된 것부터 보인다 */
internal data class CommentTree(
    private val threads: Map<String?, Thread> = emptyMap(),
    /** 이미 센 댓글 — 내가 쓴 댓글은 실시간으로도 한 번 더 온다 */
    private val seen: Set<String> = emptySet(),
) {
    data class Thread(val items: List<ChatComment>, val next: String?)

    val isLoaded: Boolean get() = null in threads
    val isEmpty: Boolean get() = threads[null]?.items.isNullOrEmpty()

    fun isOpen(id: String): Boolean = id in threads

    fun find(id: String): ChatComment? = threads.values.firstNotNullOfOrNull { t -> t.items.firstOrNull { it.id == id } }

    /** @param more 이어서 받은 쪽인가. 아니면 처음부터 다시 받은 것이다 */
    fun page(parentId: String?, page: ChatPage<ChatComment>, more: Boolean): CommentTree {
        val had = if (more) threads[parentId]?.items.orEmpty() else emptyList()
        val items = (had + page.items).associateBy { it.id }.values.sortedBy { it.createdAt }
        return copy(threads = threads + (parentId to Thread(items, page.nextCursor)), seen = seen + page.items.map { it.id })
    }

    fun add(c: ChatComment): CommentTree {
        if (c.id in seen) return this
        val parent = c.parentId
        val counted = if (parent == null) this else edit(parent) { it.copy(replies = it.replies + 1) }
        val t = counted.threads[parent] ?: return counted.copy(seen = seen + c.id)
        return CommentTree(counted.threads + (parent to t.copy(items = t.items + c)), seen + c.id)
    }

    fun change(c: ChatCommentChange): CommentTree = edit(c.commentId, c::applyTo)

    /** 답글이 남아 있으면 자리만 남긴다 */
    fun remove(id: String): CommentTree {
        val c = find(id) ?: return this
        if (c.deleted) return this
        if (c.replies > 0) return edit(id) { it.copy(deleted = true, text = "", files = emptyList()) }
        val without = copy(threads = threads.mapValues { (_, t) -> t.copy(items = t.items.filter { it.id != id }) } - id)
        return if (c.parentId == null) without else without.edit(c.parentId!!) { it.copy(replies = maxOf(0, it.replies - 1)) }
    }

    private fun edit(id: String, change: (ChatComment) -> ChatComment): CommentTree {
        if (find(id) == null) return this
        return copy(threads = threads.mapValues { (_, t) -> t.copy(items = t.items.map { if (it.id == id) change(it) else it }) })
    }

    fun rows(): List<CommentRow> = ArrayList<CommentRow>().also { walk(null, 0, it) }

    private fun walk(parentId: String?, level: Int, out: MutableList<CommentRow>) {
        val t = threads[parentId] ?: return
        for (c in t.items) {
            out.add(CommentRow.Item(c, level))
            if (isOpen(c.id)) walk(c.id, level + 1, out) else if (c.replies > 0) out.add(CommentRow.Replies(c.id, c.replies, level + 1))
        }
        if (t.next != null) out.add(CommentRow.More(parentId, t.next, level))
    }
}
