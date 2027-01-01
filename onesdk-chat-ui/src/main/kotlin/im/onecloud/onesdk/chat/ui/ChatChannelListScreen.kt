package im.onecloud.onesdk.chat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import im.onecloud.onesdk.chat.ChatUnread
import im.onecloud.onesdk.chat.ChatUser

/** 채널 객체는 늘 같으므로 바뀌는 것을 따로 담아 견준다 */
private data class ChannelItem(val channel: ChatChannel, val info: ChatChannelInfo, val title: String)

private data class ClientView(val ready: Boolean, val channels: List<ChannelItem>, val more: Boolean, val status: ChatConnectionStatus)

private fun ChatClient.view() = ClientView(me != null, channels.map { ChannelItem(it, it.info, it.title) }, hasMoreChannels, status)

@Composable
private fun watch(client: ChatClient): ClientView = watched(client, { client.view() }) { changed ->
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

/**
 * 채널 목록. 붙어 있지 않으면 [ChatClient.connect] 도 부른다.
 * @param onOpen 고른 채널. [ChatConversationScreen] 으로 연다
 */
@Composable
public fun ChatChannelListScreen(client: ChatClient, onOpen: (ChatChannel) -> Unit, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, insets: WindowInsets = WindowInsets.safeDrawing) {
    Frame(modifier, insets) {
        val host = LocalHost.current
        val dates = dates()
        val link = connected(client)
        val view = watch(client)
        var q by rememberSaveable { mutableStateOf("") }
        val shown = remember(view.channels, q) { q.trim().let { want -> if (want.isEmpty()) view.channels else view.channels.filter { it.title.contains(want, ignoreCase = true) } } }
        Column {
            Header(stringResource(R.string.onesdk_chat_channels), onBack)
            if (view.status == ChatConnectionStatus.RETRYING) Offline()
            Field(q, { q = it }, stringResource(R.string.onesdk_chat_search_channels), Modifier.fillMaxWidth().padding(scale.space4, scale.space2))
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(shown, { it.channel.id }) { Row(it, client.userId, dates) { onOpen(it.channel) } }
                item("foot") {
                    if (link.error != null && !view.ready) {
                        Notice(host.error(link.error), retry = link.retry)
                    } else if (!link.done && shown.isEmpty()) {
                        Notice(stringResource(R.string.onesdk_chat_loading))
                    } else if (shown.isEmpty()) {
                        Notice(stringResource(R.string.onesdk_chat_no_channels))
                    } else if (view.more && q.isBlank()) {
                        Box(Modifier.fillMaxWidth().padding(scale.space3), Alignment.Center) {
                            Button(stringResource(R.string.onesdk_chat_more)) { client.loadMoreChannels { _, e -> host.check(e) } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Row(item: ChannelItem, me: String, dates: Dates, open: () -> Unit) {
    val info = item.info
    val last = info.lastMessage
    val direct = info.type == ChatChannelType.DIRECT
    val face = if (direct) info.users.firstOrNull { it.id != me } else null
    val text = when {
        info.call != null -> stringResource(R.string.onesdk_chat_call_now)
        last == null -> stringResource(R.string.onesdk_chat_no_messages)
        else -> last.text.ifEmpty { stringResource(R.string.onesdk_chat_file) }.let { if (!direct && last.name != null) "${last.name}: $it" else it }
    }
    val my = info.my
    val unread = my?.unread ?: 0L
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = open).padding(scale.space4, scale.space2),
        Arrangement.spacedBy(scale.space3), Alignment.CenterVertically,
    ) {
        Avatar(face ?: ChatUser(info.id, item.title, info.coverUrl), 44.dp)
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(scale.space2), verticalAlignment = Alignment.CenterVertically) {
                Text(item.title, Modifier.weight(1f), fontWeight = if (unread > 0) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (last != null) Quiet(dates.short(last.at))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(scale.space2), verticalAlignment = Alignment.CenterVertically) {
                Quiet(text, Modifier.weight(1f), maxLines = 1, size = scale.textSm, color = if (info.call != null) colors.success else colors.text3)
                if (unread > 0) Badge(unread, my?.muted == true && !my.mentioned, stringResource(R.string.onesdk_chat_unread, unread.toInt()))
            }
        }
    }
}
