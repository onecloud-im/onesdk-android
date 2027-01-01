package im.onecloud.onesdk.chat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import im.onecloud.onesdk.chat.ChatClient
import im.onecloud.onesdk.chat.ChatConnectionStatus
import im.onecloud.onesdk.chat.ChatCreatePost
import im.onecloud.onesdk.chat.ChatException
import im.onecloud.onesdk.chat.ChatFeed
import im.onecloud.onesdk.chat.ChatFeedsListener
import im.onecloud.onesdk.chat.ChatFollowStatus
import im.onecloud.onesdk.chat.ChatPost
import im.onecloud.onesdk.chat.ChatPostGroup
import im.onecloud.onesdk.chat.ChatPostList
import im.onecloud.onesdk.chat.ChatPostListListener
import im.onecloud.onesdk.chat.ChatPostQuery
import im.onecloud.onesdk.chat.ChatPostSort
import im.onecloud.onesdk.chat.ChatUser
import kotlinx.coroutines.launch

private data class ListView(
    val items: List<ChatPost>,
    val groups: List<ChatPostGroup>,
    val pinned: List<ChatPost>,
    val fresh: Int,
    val more: Boolean,
    val loaded: Boolean,
    val status: ChatConnectionStatus,
)

@Composable
private fun watch(list: ChatPostList): ListView = watched(list, { ListView(list.items, list.groups, list.pinned, list.fresh, list.hasMore, list.isLoaded, list.status) }) { changed ->
    val l = object : ChatPostListListener() {
        override fun onChanged(list: ChatPostList) = changed()
        override fun onStatusChanged(list: ChatPostList, status: ChatConnectionStatus) = changed()
    }
    list.addListener(l)
    val off = { list.removeListener(l) }
    off
}

/** 안 읽은 소식 수 */
@Composable
internal fun unreadNotices(client: ChatClient): Int = watched(client, { client.feeds.unreadNotices }) { changed ->
    val l = object : ChatFeedsListener() {
        override fun onUnreadNoticesChanged(unread: Int) = changed()
    }
    client.feeds.addListener(l)
    val off = { client.feeds.removeListener(l) }
    off
}

/**
 * 활동 피드 — 글쓰기 · 글 · 반응 · 댓글 · 공유 · 저장 · 내 소식. 붙어 있지 않으면 [ChatClient.connect] 도 부른다.
 * @param feedId 이 피드 하나만 본다. 넣지 않으면 내 타임라인(최신 · 추천)
 * @param onUser 이름이나 사진을 눌렀을 때
 */
@Composable
public fun ChatFeedScreen(
    client: ChatClient,
    modifier: Modifier = Modifier,
    feedId: String? = null,
    onBack: (() -> Unit)? = null,
    onUser: ((ChatUser) -> Unit)? = null,
    insets: WindowInsets = WindowInsets.safeDrawing,
) {
    Frame(modifier, insets) {
        val host = LocalHost.current
        val link = connected(client)
        if (!link.done) {
            Column {
                Header("", onBack)
                if (link.error != null) Notice(host.error(link.error), retry = link.retry) else Notice(stringResource(R.string.onesdk_chat_loading))
            }
        } else if (client.me?.feeds?.enabled != true) {
            Column {
                Header("", onBack)
                Notice(stringResource(R.string.onesdk_chat_feeds_off))
            }
        } else {
            FeedPages(client, feedId, onBack, onUser)
        }
    }
}

/** 목록 위에 내 소식과 글 하나를 쌓는다. 돌아오면 보던 자리 그대로다 */
@Composable
private fun FeedPages(client: ChatClient, feedId: String?, onBack: (() -> Unit)?, onUser: ((ChatUser) -> Unit)?) {
    val host = LocalHost.current
    // "notices" 또는 "post:<id>"
    var pages by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val pop = { pages = pages.dropLast(1) }
    val open = { id: String -> pages = pages + "post:$id" }
    var forYou by rememberSaveable { mutableStateOf(false) }
    var info by remember(feedId) { mutableStateOf<ChatFeed?>(null) }
    var turn by remember(feedId) { mutableIntStateOf(0) }
    var failed by remember(feedId, forYou) { mutableStateOf<ChatException?>(null) }
    val list = remember(client, feedId, forYou, turn) {
        if (feedId != null) client.feeds.posts(feedId) else client.feeds.timeline(ChatPostQuery(if (forYou) ChatPostSort.FORYOU else ChatPostSort.LATEST))
    }
    val scroll = remember(list) { LazyListState() }
    val draft = rememberDraft("feed:$feedId")
    val again: () -> Unit = {
        failed = null
        turn++
    }
    val about = { if (feedId != null) client.feeds.feed(feedId) { f, e -> if (f != null) info = f else if (info == null) failed = e } }

    LaunchedEffect(client) { client.feeds.notices(limit = 1) { _, _ -> } }
    DisposableEffect(list) {
        about()
        list.load { _, e -> if (e != null && e.code != "CLOSED") failed = e }
        val l = object : ChatPostListListener() {
            override fun onClosed(list: ChatPostList, error: ChatException) {
                failed = error
            }
        }
        val f = object : ChatFeedsListener() {
            override fun onFeedChanged(feedId: String) {
                about()
            }
        }
        list.addListener(l)
        client.feeds.addListener(f)
        onDispose {
            list.removeListener(l)
            client.feeds.removeListener(f)
            list.close()
        }
    }

    BackHandler(pages.isNotEmpty()) { pop() }
    val top = pages.lastOrNull()
    if (top == "notices") return Notices(client, pop) { n -> n.postId?.let(open) }
    if (top != null) return PostPage(client, top.removePrefix("post:"), info, pop, onUser)

    Column(Modifier.fillMaxSize()) {
        val feed = info
        Header(feed?.name.orEmpty(), onBack, feed?.let { stringResource(R.string.onesdk_chat_followers_n, it.followers) }.orEmpty()) {
            if (feedId == null) {
                Tab(stringResource(R.string.onesdk_chat_latest), !forYou) { forYou = false }
                Tab(stringResource(R.string.onesdk_chat_recommended), forYou) { forYou = true }
            } else if (feed != null && feed.role != "owner") {
                Follow(feed) { on ->
                    // 볼 수 있는 글과 쓸 수 있는지가 함께 바뀐다
                    if (on) client.feeds.follow(feed.id) { _, e -> if (e == null) again() else host.check(e) } else client.feeds.unfollow(feed.id) { _, e -> if (e == null) again() else host.check(e) }
                }
            }
            Bell(client) { pages = pages + "notices" }
        }
        Posts(client, list, scroll, feed, failed, if (feedId == null || feed?.canPost == true) draft else null, again, onUser, open)
    }
}

@Composable
private fun Tab(text: String, on: Boolean, select: () -> Unit) {
    val line = colors.accentText
    Box(
        Modifier.selectable(on, role = Role.Tab, onClick = select).padding(horizontal = scale.space3).drawBehind {
            if (on) drawLine(line, Offset(0f, size.height), Offset(size.width, size.height), 2.dp.toPx())
        }.padding(vertical = 14.dp),
        Alignment.Center,
    ) { Text(text, color = if (on) colors.text else colors.text3, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal) }
}

@Composable
private fun Follow(feed: ChatFeed, change: (Boolean) -> Unit) {
    val text = when (feed.following) {
        ChatFollowStatus.ACTIVE -> R.string.onesdk_chat_following
        ChatFollowStatus.PENDING -> R.string.onesdk_chat_requested
        null -> R.string.onesdk_chat_follow
    }
    Button(stringResource(text), primary = feed.following == null) { change(feed.following == null) }
}

@Composable
private fun Bell(client: ChatClient, open: () -> Unit) {
    val n = unreadNotices(client)
    val label = stringResource(R.string.onesdk_chat_notices)
    Box {
        IconButton(Icons.BELL, if (n > 0) "$label $n" else label, onClick = open)
        if (n > 0) Box(Modifier.align(Alignment.TopEnd).offset((-2).dp, 4.dp).clearAndSetSemantics { }) { Badge(n.toLong(), label = "") }
    }
}

@Composable
private fun Posts(
    client: ChatClient,
    list: ChatPostList,
    scroll: LazyListState,
    feed: ChatFeed?,
    failed: ChatException?,
    draft: DraftState?,
    again: () -> Unit,
    onUser: ((ChatUser) -> Unit)?,
    open: (String) -> Unit,
) {
    val host = LocalHost.current
    val scope = rememberCoroutineScope()
    val view = watch(list)
    val rows = remember(view.items, view.groups, view.pinned) { postRows(view.items, view.groups, view.pinned) }
    var loading by remember(list) { mutableStateOf(false) }
    var broken by remember(list) { mutableStateOf<ChatException?>(null) }
    val more = {
        loading = true
        broken = null
        list.loadMore { _, e ->
            loading = false
            broken = e
        }
    }
    val refresh = { list.refresh { _, e -> if (e == null) scope.launch { scroll.scrollToItem(0) } else host.check(e) } }
    val nearEnd by remember(scroll) { derivedStateOf { (scroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= scroll.layoutInfo.totalItemsCount - 5 } }
    if (view.loaded && nearEnd && view.more && !loading && broken == null) LaunchedEffect(rows.size) { more() }
    // 보인 글은 추천 순서에서 낮아진다
    LaunchedEffect(scroll, rows) {
        val posts = rows.filterIsInstance<PostRow.Post>().associate { it.key to it.post }
        snapshotFlow { scroll.layoutInfo.visibleItemsInfo.map { it.key } }.collect { keys -> client.feeds.markSeen(keys.mapNotNull { posts[it] }) }
    }
    if (view.status == ChatConnectionStatus.RETRYING) Offline()
    // 쓰던 글을 가리지 않게 목록 위에 자리를 둔다
    if (view.fresh > 0) Box(Modifier.fillMaxWidth().padding(scale.space2), Alignment.Center) { Button(stringResource(R.string.onesdk_chat_new_posts, view.fresh), primary = true) { refresh() } }
    LazyColumn(Modifier.fillMaxSize(), scroll) {
        if (draft != null) {
            item("write") {
                val attach = filePicker(client.me, draft) { f, done -> client.feeds.upload(f, null, done) }
                Write(draft, stringResource(R.string.onesdk_chat_write_post), stringResource(R.string.onesdk_chat_post), client.me?.feeds?.postMax ?: 0, Modifier.padding(scale.space4), attach) { d, done ->
                    client.feeds.post(ChatCreatePost(d.text.trim(), feeds = listOfNotNull(list.feedId), files = d.ready, clientId = d.id)) { _, e ->
                        host.check(e)
                        done(e == null)
                    }
                }
                Line()
            }
        }
        items(rows, { it.key }, { it::class }) { row ->
            when (row) {
                is PostRow.Post -> PostCard(client, row.post, row.pinned, feed, onUser) { open(row.post.id) }
                is PostRow.Rest -> Quiet(stringResource(R.string.onesdk_chat_similar, row.count), Modifier.fillMaxWidth().padding(scale.space4, scale.space3), size = scale.textSm)
            }
        }
        item("foot") {
            if (failed != null) {
                Notice(host.error(failed), retry = again)
            } else if (broken != null) {
                Notice(host.error(broken)) { more() }
            } else if (!view.loaded || loading) {
                Notice(stringResource(R.string.onesdk_chat_loading))
            } else if (rows.isEmpty()) {
                Notice(stringResource(R.string.onesdk_chat_no_posts))
            }
        }
    }
}
