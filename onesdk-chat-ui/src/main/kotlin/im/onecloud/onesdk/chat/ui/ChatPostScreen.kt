package im.onecloud.onesdk.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import im.onecloud.onesdk.chat.ChatClient
import im.onecloud.onesdk.chat.ChatComment
import im.onecloud.onesdk.chat.ChatCommentChange
import im.onecloud.onesdk.chat.ChatCommentQuery
import im.onecloud.onesdk.chat.ChatCommentSort
import im.onecloud.onesdk.chat.ChatCreateComment
import im.onecloud.onesdk.chat.ChatException
import im.onecloud.onesdk.chat.ChatFeed
import im.onecloud.onesdk.chat.ChatFeedsListener
import im.onecloud.onesdk.chat.ChatNotice
import im.onecloud.onesdk.chat.ChatPost
import im.onecloud.onesdk.chat.ChatUser

/** 댓글에 붙일 수 있는 파일 수 */
private const val COMMENT_FILES = 5

/** 글 하나와 댓글. 푸시 알림이나 링크에서 바로 열 때 쓴다 */
@Composable
public fun ChatPostScreen(client: ChatClient, postId: String, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, onUser: ((ChatUser) -> Unit)? = null, insets: WindowInsets = WindowInsets.safeDrawing) {
    Frame(modifier, insets) { Linked(client, onBack) { PostPage(client, postId, null, onBack, onUser) } }
}

/** 내 소식. onOpen 은 누른 소식이고, 글이 있으면 [ChatNotice.postId] 가 있다 */
@Composable
public fun ChatNoticesScreen(client: ChatClient, onOpen: (ChatNotice) -> Unit, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, insets: WindowInsets = WindowInsets.safeDrawing) {
    Frame(modifier, insets) { Linked(client, onBack) { Notices(client, onBack, onOpen) } }
}

@Composable
private fun Linked(client: ChatClient, onBack: (() -> Unit)?, content: @Composable () -> Unit) {
    val link = connected(client)
    if (link.done) return content()
    Column {
        Header("", onBack)
        if (link.error != null) Notice(LocalHost.current.error(link.error), retry = link.retry) else Notice(stringResource(R.string.onesdk_chat_loading))
    }
}

/** 글 하나와 댓글 */
@Composable
internal fun PostPage(client: ChatClient, postId: String, feed: ChatFeed?, onBack: (() -> Unit)?, onUser: ((ChatUser) -> Unit)?) {
    val feeds = client.feeds
    val host = LocalHost.current
    var post by remember(postId) { mutableStateOf<ChatPost?>(null) }
    var gone by remember(postId) { mutableStateOf(false) }
    var tree by remember(postId) { mutableStateOf(CommentTree()) }
    var failed by remember(postId) { mutableStateOf<ChatException?>(null) }
    var turn by remember(postId) { mutableIntStateOf(0) }
    /** 답글을 다는 댓글 */
    var parent by remember(postId) { mutableStateOf<ChatComment?>(null) }
    val draft = rememberDraft("post:$postId")

    val load = { parentId: String?, cursor: String? ->
        feeds.comments(postId, ChatCommentQuery(parentId, ChatCommentSort.OLDEST, cursor)) { r, e ->
            if (r != null) tree = tree.page(parentId, r, cursor != null) else if (parentId == null && cursor == null) failed = e else host.check(e)
        }
    }
    DisposableEffect(postId, turn) {
        val l = object : ChatFeedsListener() {
            override fun onPostChanged(changed: ChatPost) {
                if (changed.id == postId) post = changed
            }

            override fun onPostDeleted(id: String) {
                if (id == postId) gone = true
            }

            override fun onCommentCreated(comment: ChatComment) {
                if (comment.postId == postId) tree = tree.add(comment)
            }

            override fun onCommentUpdated(change: ChatCommentChange) {
                if (change.postId == postId) tree = tree.change(change)
            }

            override fun onCommentDeleted(id: String, commentId: String) {
                if (id == postId) tree = tree.remove(commentId)
            }
        }
        feeds.addListener(l)
        feeds.getPost(postId) { p, e -> if (p != null) post = p else failed = e }
        load(null, null)
        onDispose { feeds.removeListener(l) }
    }

    Column(Modifier.fillMaxSize()) {
        Header(stringResource(R.string.onesdk_chat_comment), onBack)
        val shown = post
        if (gone) return@Column Notice(stringResource(R.string.onesdk_chat_gone))
        if (shown == null) {
            if (failed == null) return@Column Notice(stringResource(R.string.onesdk_chat_loading))
            return@Column Notice(host.error(failed)) {
                failed = null
                turn++
            }
        }
        val canModerate = shown.user.id == client.userId || feed?.canManage == true
        val translated = remember(postId) { mutableStateMapOf<String, String>() }
        val rows = remember(tree) { tree.rows() }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            item("post") { PostCard(client, shown, false, feed, onUser) { } }
            items(rows, { it.key }, { it::class }) { row ->
                // 좁은 화면에서도 읽을 수 있게 들여쓰기는 두 번까지만
                val indent = Modifier.padding(start = scale.space4 + scale.space6 * minOf(row.level(), 2))
                when (row) {
                    is CommentRow.Item -> CommentLine(client, row.comment, canModerate, translated, indent, onUser) {
                        parent = row.comment
                        if (!tree.isOpen(row.comment.id) && row.comment.replies > 0) load(row.comment.id, null)
                    }
                    is CommentRow.Replies -> Button(stringResource(R.string.onesdk_chat_replies, row.count), indent) { load(row.parentId, null) }
                    is CommentRow.More -> Button(stringResource(R.string.onesdk_chat_more), indent) { load(row.parentId, row.cursor) }
                }
            }
            item("foot") {
                if (failed != null) {
                    Notice(host.error(failed)) {
                        failed = null
                        turn++
                    }
                } else if (!tree.isLoaded) {
                    Notice(stringResource(R.string.onesdk_chat_loading))
                } else if (tree.isEmpty) {
                    Notice(stringResource(R.string.onesdk_chat_no_comments))
                }
            }
        }
        Line()
        val to = parent
        if (to != null) {
            Row(Modifier.padding(start = scale.space4), verticalAlignment = Alignment.CenterVertically) {
                Quiet("${stringResource(R.string.onesdk_chat_reply)} · ${to.user?.name.orEmpty()}  ${to.text}", Modifier.weight(1f), maxLines = 1, size = scale.textSm)
                IconButton(Icons.CLOSE, stringResource(R.string.onesdk_chat_cancel)) { parent = null }
            }
        }
        val attach = filePicker(client.me, draft, COMMENT_FILES) { f, done -> feeds.upload(f, null, done) }
        Write(draft, stringResource(R.string.onesdk_chat_write_comment), stringResource(R.string.onesdk_chat_comment), client.me?.feeds?.commentMax ?: 0, Modifier.padding(scale.space2), attach) { d, done ->
            feeds.comment(postId, ChatCreateComment(d.text.trim(), to?.id, d.ready, clientId = d.id)) { _, e ->
                host.check(e)
                if (e == null) {
                    parent = null
                    // 접혀 있던 답글은 펼쳐서 방금 쓴 글을 보인다
                    if (to != null && !tree.isOpen(to.id)) load(to.id, null)
                }
                done(e == null)
            }
        }
    }
}

private fun CommentRow.level(): Int = when (this) {
    is CommentRow.Item -> level
    is CommentRow.Replies -> level
    is CommentRow.More -> level
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CommentLine(
    client: ChatClient,
    c: ChatComment,
    canModerate: Boolean,
    translated: MutableMap<String, String>,
    modifier: Modifier,
    onUser: ((ChatUser) -> Unit)?,
    reply: () -> Unit,
) {
    if (c.deleted) return Quiet(stringResource(R.string.onesdk_chat_deleted_comment), modifier.fillMaxWidth().padding(vertical = scale.space3), size = scale.textSm)
    val feeds = client.feeds
    val host = LocalHost.current
    val clipboard = LocalClipboardManager.current
    val target = translateTo(client.me?.translateLanguages.orEmpty(), locale().toLanguageTag())
    val mine = c.user?.id == client.userId
    var menu by remember { mutableStateOf(false) }
    var editing by remember(c.id) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Who(c.user ?: ChatUser("", ""), c.createdAt, c.editedAt != null, 28.dp, Modifier.weight(1f), onUser)
            Box {
                IconButton(Icons.MORE, stringResource(R.string.onesdk_chat_message_menu), tint = colors.text3) { menu = true }
                val items = listOfNotNull(
                    if (target != null && !mine && c.text.isNotEmpty()) MenuItem(host.text(if (c.id in translated) R.string.onesdk_chat_original else R.string.onesdk_chat_translate)) {
                        if (translated.remove(c.id) == null) feeds.translate(c.postId, target, c.id) { r, e ->
                            host.check(e)
                            if (r != null) translated[c.id] = r.text
                        }
                    } else null,
                    if (c.text.isNotEmpty()) MenuItem(host.text(R.string.onesdk_chat_copy)) { clipboard.setText(AnnotatedString(c.text)) } else null,
                    if (mine) MenuItem(host.text(R.string.onesdk_chat_edit)) { editing = true } else null,
                    if (!mine) MenuItem(host.text(R.string.onesdk_chat_report)) { host.report(client, c.postId, c.id) } else null,
                    if (mine || canModerate) MenuItem(host.text(R.string.onesdk_chat_remove), danger = true) {
                        host.ask = Ask(host.text(R.string.onesdk_chat_remove_ask), host.text(R.string.onesdk_chat_remove), danger = true) { feeds.deleteComment(c.postId, c.id) { _, e -> host.check(e) } }
                    } else null,
                )
                Menu(menu, { menu = false }, items)
            }
        }
        Column(Modifier.padding(start = 38.dp, end = scale.space4)) {
            if (editing) {
                val draft = remember(c.id) { DraftState(Draft(c.text)) }
                Write(draft, stringResource(R.string.onesdk_chat_write_comment), stringResource(R.string.onesdk_chat_save), client.me?.feeds?.commentMax ?: 0, cancel = { editing = false }) { d, done ->
                    feeds.editComment(c.postId, c.id, d.text.trim()) { _, e ->
                        host.check(e)
                        done(false)
                        if (e == null) editing = false
                    }
                }
            } else if (c.text.isNotEmpty()) {
                Body(c.text)
            }
            translated[c.id]?.let { Translated(it) }
            for (f in c.files) FileView(f) { feeds.fileUrl(c.postId, f, it) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(scale.space1), verticalArrangement = Arrangement.Center) {
                val react = { key: String -> feeds.reactComment(c, key, key !in c.mine) { _, e -> host.check(e) } }
                CountButton(Icons.HEART, stringResource(R.string.onesdk_chat_like), c.reactions[LIKE] ?: 0, LIKE in c.mine) { react(LIKE) }
                for ((key, n) in c.reactions) if (key != LIKE) ReactionChip(key, n, key in c.mine) { react(key) }
                if (c.depth < DEPTH_MAX) CountButton(Icons.REPLY, stringResource(R.string.onesdk_chat_reply), 0, onClick = reply)
            }
        }
    }
}

// ───────── 내 소식 ─────────

@Composable
internal fun Notices(client: ChatClient, onBack: (() -> Unit)?, onOpen: (ChatNotice) -> Unit) {
    val feeds = client.feeds
    val host = LocalHost.current
    var items by remember { mutableStateOf<List<ChatNotice>?>(null) }
    var next by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf<ChatException?>(null) }
    val load = { cursor: String? ->
        failed = null
        feeds.notices(cursor, 30) { r, e ->
            failed = e
            if (r != null) {
                items = ((if (cursor == null) emptyList() else items.orEmpty()) + r.items).distinctBy { it.id }
                next = r.nextCursor
            }
        }
    }
    LaunchedEffect(client) { load(null) }
    Column(Modifier.fillMaxSize()) {
        Header(stringResource(R.string.onesdk_chat_notices), onBack) {
            if (items.orEmpty().any { !it.read }) {
                Button(stringResource(R.string.onesdk_chat_read_all)) {
                    feeds.readNotices { _, e -> if (e == null) items = items?.map { it.copy(read = true) } else host.check(e) }
                }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(items.orEmpty(), { it.id }) { n ->
                NoticeLine(client, n) {
                    if (!n.read) {
                        items = items?.map { if (it.id == n.id) it.copy(read = true) else it }
                        feeds.readNotices(listOf(n.id))
                    }
                    onOpen(n)
                }
            }
            item("foot") {
                val cursor = next
                if (failed != null) {
                    Notice(host.error(failed)) { load(cursor) }
                } else if (items == null) {
                    Notice(stringResource(R.string.onesdk_chat_loading))
                } else if (items.orEmpty().isEmpty()) {
                    Notice(stringResource(R.string.onesdk_chat_no_notices))
                } else if (cursor != null) {
                    Box(Modifier.fillMaxWidth().padding(scale.space3), Alignment.Center) { Button(stringResource(R.string.onesdk_chat_more)) { load(cursor) } }
                }
            }
        }
    }
}

@Composable
private fun NoticeLine(client: ChatClient, n: ChatNotice, open: () -> Unit) {
    val host = LocalHost.current
    val who = n.users.firstOrNull()
    val name = who?.name.orEmpty()
    val by = if (n.count > 1) stringResource(R.string.onesdk_chat_who_n, name, n.count - 1) else stringResource(R.string.onesdk_chat_who_1, name)
    var approved by remember(n.id) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(if (n.read) colors.canvas else colors.accentSoft).heightIn(min = 64.dp).clickable(role = Role.Button, onClick = open).padding(scale.space4, scale.space2),
        Arrangement.spacedBy(scale.space3), Alignment.CenterVertically,
    ) {
        if (who != null) Avatar(who, 36.dp)
        Column(Modifier.weight(1f)) {
            Text(noticeText(n.type)?.let { stringResource(it, by) } ?: name)
            n.text?.takeIf { it.isNotEmpty() }?.let { Quiet(it, maxLines = 2, size = scale.textSm) }
            Quiet(dates().full(n.at))
        }
        val feed = n.feed
        if (n.type == "follow_request" && feed != null && who != null && n.count == 1) {
            Button(stringResource(if (approved) R.string.onesdk_chat_approved else R.string.onesdk_chat_approve), enabled = !approved) {
                approved = true
                client.feeds.setFollower(feed, who.id, accept = true) { _, e ->
                    approved = e == null
                    host.check(e)
                }
            }
        }
    }
}
