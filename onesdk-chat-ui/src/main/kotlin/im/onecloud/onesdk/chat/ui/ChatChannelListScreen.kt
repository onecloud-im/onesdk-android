package im.onecloud.onesdk.chat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import im.onecloud.onesdk.chat.ChatChannel
import im.onecloud.onesdk.chat.ChatChannelInfo
import im.onecloud.onesdk.chat.ChatChannelType
import im.onecloud.onesdk.chat.ChatClient
import im.onecloud.onesdk.chat.ChatClientListener
import im.onecloud.onesdk.chat.ChatConnectionStatus
import im.onecloud.onesdk.chat.ChatException
import im.onecloud.onesdk.chat.ChatMembership
import im.onecloud.onesdk.chat.ChatMessage
import im.onecloud.onesdk.chat.ChatSearchHit
import im.onecloud.onesdk.chat.ChatUnread
import im.onecloud.onesdk.chat.ChatUser
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** 채널 객체는 늘 같으므로 바뀌는 것을 따로 담아 견준다 */
internal data class ChannelItem(val channel: ChatChannel, val info: ChatChannelInfo, val title: String) {
    /** 목록에서 보일 사진과 이름. 1:1 대화면 상대다 */
    fun face(me: String): ChatUser = (if (info.type == ChatChannelType.DIRECT) info.users.firstOrNull { it.id != me } else null) ?: ChatUser(info.id, title, info.coverUrl)
}

internal fun itemOf(c: ChatChannel) = ChannelItem(c, c.info, c.title)

internal data class ClientView(val ready: Boolean, val channels: List<ChannelItem>, val more: Boolean, val status: ChatConnectionStatus)

private fun ChatClient.view() = ClientView(me != null, channels.map(::itemOf), hasMoreChannels, status)

@Composable
internal fun watch(client: ChatClient): ClientView = watched(client, { client.view() }) { changed ->
    val l = object : ChatClientListener() {
        override fun onChannelsChanged(channels: List<ChatChannel>) = changed()
        override fun onUnreadChanged(unread: ChatUnread) = changed()
        override fun onStatusChanged(status: ChatConnectionStatus) = changed()
    }
    client.addListener(l)
    val off = { client.removeListener(l) }
    off
}

/** 붙는 것을 기다린다. 이미 붙어 있으면 바로 끝난다 */
internal class Connection(val done: Boolean, val error: ChatException?, val retry: () -> Unit)

@Composable
internal fun connected(client: ChatClient): Connection {
    var turn by remember(client) { mutableIntStateOf(0) }
    var done by remember(client) { mutableStateOf(false) }
    var error by remember(client) { mutableStateOf<ChatException?>(null) }
    LaunchedEffect(client, turn) {
        client.connect { _, e ->
            error = e
            done = e == null
        }
    }
    return Connection(done, error) {
        error = null
        turn++
    }
}

/** 내 대화 전체에서 찾은 글. 찾는 말이 바뀌면 처음부터 다시 찾는다 */
private class Hits(val q: String, val items: List<ChatSearchHit>, val next: String?)

/** 서버에서 글을 찾는 가장 짧은 말 */
private const val SEARCH_MIN = 2

private const val ARCHIVED_MAX = 500

/** 보관한 채널을 모두 받는다 */
private suspend fun archivedOf(client: ChatClient): Pair<List<ChatChannel>, ChatException?> {
    val items = ArrayList<ChatChannel>()
    var cursor: String? = null
    do {
        val (page, error) = suspendCancellableCoroutine { c -> client.archivedChannels(cursor) { p, e -> if (c.isActive) c.resume(p to e) } }
        if (page == null) return items to error
        items += page.items
        cursor = page.nextCursor
    } while (cursor != null && items.size < ARCHIVED_MAX)
    return items.distinct() to null
}

/**
 * 채널 목록. 붙어 있지 않으면 [ChatClient.connect] 도 부른다.
 * @param onOpen 고른 채널. [ChatConversationScreen] 으로 연다
 * @param onOpenMessage 찾아서 누른 글과 그 채널. [ChatConversationScreen] 의 messageSeq 로 그 자리를 연다. 없으면 onOpen 을 부른다
 */
@Composable
public fun ChatChannelListScreen(
    client: ChatClient,
    onOpen: (ChatChannel) -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    insets: WindowInsets = WindowInsets.safeDrawing,
    onOpenMessage: ((ChatChannel, Long) -> Unit)? = null,
) {
    Frame(modifier, insets) {
        val host = LocalHost.current
        val dates = dates()
        val link = connected(client)
        val view = watch(client)
        var q by rememberSaveable { mutableStateOf("") }
        /** 보관한 대화를 보고 있다 */
        var away by rememberSaveable { mutableStateOf(false) }
        var archived by remember(client) { mutableStateOf<List<ChatChannel>?>(null) }
        var failed by remember(client) { mutableStateOf<ChatException?>(null) }
        /** 보관한 채널의 메뉴에서 바꾼 횟수 */
        var turn by remember(client) { mutableIntStateOf(0) }
        var hits by remember(client) { mutableStateOf<Hits?>(null) }
        val want = q.trim()
        val items = if (away) remember(archived, turn, view) { archived.orEmpty().filter { it.info.my?.archived == true }.map(::itemOf) } else view.channels
        val shown = remember(items, want) { if (want.isEmpty()) items else items.filter { it.title.contains(want, ignoreCase = true) } }

        fun find(more: Hits?) = client.search(want, more?.next) { r, e ->
            // 그 사이 찾는 말이 바뀌었으면 버린다
            if (q.trim() != want) return@search
            host.check(e)
            if (r != null) hits = Hits(want, more?.items.orEmpty() + r.items, r.nextCursor)
        }
        LaunchedEffect(client, want, view.ready) {
            if (hits?.q == want) return@LaunchedEffect
            hits = null
            if (!view.ready || want.codePointCount(0, want.length) < SEARCH_MIN) return@LaunchedEffect
            delay(300)
            find(null)
        }
        LaunchedEffect(client, away, view.ready, failed == null) {
            if (!away || !view.ready || archived != null || failed != null) return@LaunchedEffect
            val (got, e) = archivedOf(client)
            failed = e
            if (e == null) archived = got
        }
        val leave = {
            away = false
            archived = null
            failed = null
        }
        BackHandler(away, leave)

        Column {
            if (away) Header(stringResource(R.string.onesdk_chat_archived), leave) else Header(stringResource(R.string.onesdk_chat_channels), onBack)
            if (view.status == ChatConnectionStatus.RETRYING) Offline()
            Field(q, { q = it }, stringResource(R.string.onesdk_chat_search_channels), Modifier.fillMaxWidth().padding(scale.space4, scale.space2))
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(shown, { it.channel.id }) { item ->
                    Row(item, client.userId, dates, { e ->
                        host.check(e)
                        turn++
                    }) { onOpen(item.channel) }
                }
                val found = hits?.takeIf { it.q == want }
                val messages = found?.items.orEmpty().flatMap { h -> h.messages.map { h.channel to it } }.distinctBy { (c, m) -> c.id to m.seq }
                if (messages.isNotEmpty()) {
                    item("messages") { Quiet(stringResource(R.string.onesdk_chat_messages), Modifier.padding(scale.space4, scale.space2).semantics { heading() }, size = scale.textSm) }
                    items(messages, { (c, m) -> "${c.id}:${m.seq}" }) { (c, m) ->
                        HitRow(itemOf(c), m, client.userId, dates) { if (onOpenMessage != null) onOpenMessage(c, m.seq) else onOpen(c) }
                    }
                }
                item("foot") {
                    if (link.error != null && !view.ready) {
                        Notice(host.error(link.error), retry = link.retry)
                    } else if (failed != null) {
                        Notice(host.error(failed)) { failed = null }
                    } else if ((!link.done && shown.isEmpty()) || (away && archived == null)) {
                        Notice(stringResource(R.string.onesdk_chat_loading))
                    } else if (shown.isEmpty() && messages.isEmpty()) {
                        Notice(stringResource(if (want.isEmpty()) R.string.onesdk_chat_no_channels else R.string.onesdk_chat_no_results))
                    } else if (found?.next != null) {
                        More { find(found) }
                    } else if (view.more && want.isEmpty() && !away) {
                        More { client.loadMoreChannels { _, e -> host.check(e) } }
                    }
                }
                if (view.ready && want.isEmpty() && !away) {
                    item("archived") {
                        Box(Modifier.fillMaxWidth().heightIn(min = Touch).clickable(role = Role.Button) { away = true }.padding(scale.space4, scale.space3)) {
                            Quiet(stringResource(R.string.onesdk_chat_archived), size = scale.textSm, color = colors.text2)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun More(load: () -> Unit) = Box(Modifier.fillMaxWidth().padding(scale.space3), Alignment.Center) { Button(stringResource(R.string.onesdk_chat_more), onClick = load) }

/** 찾은 글 하나 */
@Composable
private fun HitRow(item: ChannelItem, m: ChatMessage, me: String, dates: Dates, open: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = open).padding(scale.space4, scale.space2),
    Arrangement.spacedBy(scale.space3), Alignment.CenterVertically,
) {
    Avatar(item.face(me), 32.dp)
    Column(Modifier.weight(1f)) {
        Row(horizontalArrangement = Arrangement.spacedBy(scale.space2), verticalAlignment = Alignment.CenterVertically) {
            Text(item.title, Modifier.weight(1f), fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Quiet(dates.short(m.at))
        }
        Quiet((m.user?.name?.let { "$it: " } ?: "") + m.text, maxLines = 2, size = scale.textSm)
    }
}

/** @param changed 고정 · 알림 · 보관을 바꾼 뒤 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Row(item: ChannelItem, me: String, dates: Dates, changed: (ChatException?) -> Unit, open: () -> Unit) {
    val info = item.info
    val last = info.lastMessage
    val direct = info.type == ChatChannelType.DIRECT
    val text = when {
        info.call != null -> stringResource(R.string.onesdk_chat_call_now)
        last == null -> stringResource(R.string.onesdk_chat_no_messages)
        else -> last.text.ifEmpty { stringResource(R.string.onesdk_chat_file) }.let { if (!direct && last.name != null) "${last.name}: $it" else it }
    }
    val my = info.my
    val unread = my?.unread ?: 0L
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).combinedClickable(
                role = Role.Button, onLongClickLabel = stringResource(R.string.onesdk_chat_chat_menu),
                onLongClick = if (my != null) ({ menu = true }) else null, onClick = open,
            ).padding(scale.space4, scale.space2),
            Arrangement.spacedBy(scale.space3), Alignment.CenterVertically,
        ) {
            Avatar(item.face(me), 44.dp)
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(scale.space2), verticalAlignment = Alignment.CenterVertically) {
                    Text(item.title, Modifier.weight(1f), fontWeight = if (unread > 0) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (my?.starred == true) Icon(Icons.PIN.image, stringResource(R.string.onesdk_chat_star), Modifier.size(14.dp), colors.text3)
                    if (last != null) Quiet(dates.short(last.at))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(scale.space2), verticalAlignment = Alignment.CenterVertically) {
                    Quiet(text, Modifier.weight(1f), maxLines = 1, size = scale.textSm, color = if (info.call != null) colors.success else colors.text3)
                    if (unread > 0) Badge(unread, my?.muted == true && !my.mentioned, stringResource(R.string.onesdk_chat_unread, unread.toInt()))
                }
            }
        }
        if (my != null) Menu(menu, { menu = false }, channelMenu(item.channel, my, changed))
    }
}

/** 내 목록에서의 고정 · 알림 · 보관 */
@Composable
private fun channelMenu(c: ChatChannel, my: ChatMembership, changed: (ChatException?) -> Unit): List<MenuItem> = listOf(
    MenuItem(stringResource(if (my.starred) R.string.onesdk_chat_unstar else R.string.onesdk_chat_star)) { c.star(!my.starred) { _, e -> changed(e) } },
    MenuItem(stringResource(if (my.muted) R.string.onesdk_chat_unmute_chat else R.string.onesdk_chat_mute_chat)) { c.mute(!my.muted) { _, e -> changed(e) } },
    MenuItem(stringResource(if (my.archived) R.string.onesdk_chat_unarchive else R.string.onesdk_chat_archive)) { c.archive(!my.archived) { _, e -> changed(e) } },
)
