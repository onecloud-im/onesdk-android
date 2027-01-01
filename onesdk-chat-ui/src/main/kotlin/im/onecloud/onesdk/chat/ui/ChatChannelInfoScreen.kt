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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import im.onecloud.onesdk.chat.ChatChannel
import im.onecloud.onesdk.chat.ChatChannelType
import im.onecloud.onesdk.chat.ChatClient
import im.onecloud.onesdk.chat.ChatException
import im.onecloud.onesdk.chat.ChatMember
import im.onecloud.onesdk.chat.ChatMessage
import im.onecloud.onesdk.chat.ChatPermission
import im.onecloud.onesdk.chat.ChatRole
import im.onecloud.onesdk.chat.ChatUser

/**
 * 채널 정보 — 알림 켜고 끄기, 고정한 글, 멤버, 나가기. 멤버를 누르면 1:1 대화 · 차단 · 신고 · 내보내기가 있다.
 * @param onOpen 멤버와의 1:1 대화를 열 때. 넣지 않으면 그 단추가 없다
 * @param onLeft 채널에서 나간 뒤. 목록으로 돌아간다
 */
@Composable
public fun ChatChannelInfoScreen(
    client: ChatClient,
    channel: ChatChannel,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    onOpen: ((ChatChannel) -> Unit)? = null,
    onLeft: () -> Unit = {},
    insets: WindowInsets = WindowInsets.safeDrawing,
) {
    Frame(modifier, insets) {
        val host = LocalHost.current
        val view = watch(channel)
        val info = view.info
        val listed = info.type != ChatChannelType.OPEN && channel.can(ChatPermission.MEMBER_LIST)
        var turn by remember(channel) { mutableIntStateOf(0) }
        var failed by remember(channel) { mutableStateOf<ChatException?>(null) }
        var blocked by remember(client) { mutableStateOf(client.me?.blocked.orEmpty()) }
        // 보는 동안 들어오고 나간 멤버와 바뀐 설정을 받는다
        DisposableEffect(channel) {
            channel.open()
            onDispose { channel.close() }
        }
        LaunchedEffect(channel, turn) {
            failed = null
            channel.refresh { _, e -> if (e != null) failed = e }
            if (listed) channel.loadMembers { _, e -> if (e != null) failed = e }
        }
        val pins = pinned(channel, info.pins)
        val members = remember(view.members, client.userId) { sortedMembers(view.members, client.userId) }

        Column {
            Header(stringResource(R.string.onesdk_chat_info), onBack)
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                item("head") { Head(client, channel, view) }
                info.my?.let { my ->
                    item("notify") { Toggle(stringResource(R.string.onesdk_chat_notify), !my.muted) { on -> channel.mute(!on) { _, e -> host.check(e) } } }
                }
                if (pins.isNotEmpty()) {
                    item("pins") { Section(stringResource(R.string.onesdk_chat_pins)) }
                    items(pins, { "pin:${it.seq}" }) { Pin(it) }
                }
                if (listed && members.isNotEmpty()) {
                    item("members") { Section(stringResource(R.string.onesdk_chat_members, info.members)) }
                    items(members, { "member:${it.id}" }) { m ->
                        val actions = memberActions(m.id, client.userId, m.id in blocked, direct = onOpen != null && info.type != ChatChannelType.DIRECT, kick = channel.can(ChatPermission.MEMBER_REMOVE))
                        Member(m, m.id == client.userId, m.id in blocked, actions) { action ->
                            when (action) {
                                MemberAction.DIRECT -> client.direct(m.id) { c, e -> if (c != null) onOpen?.invoke(c) else host.check(e) }
                                MemberAction.BLOCK -> host.ask = Ask(host.text(R.string.onesdk_chat_block_ask, m.name), host.text(R.string.onesdk_chat_block), danger = true) {
                                    client.block(m.id) { _, e -> if (e == null) blocked = blocked + m.id else host.check(e) }
                                }
                                MemberAction.UNBLOCK -> client.unblock(m.id) { _, e -> if (e == null) blocked = blocked - m.id else host.check(e) }
                                MemberAction.REPORT -> host.ask = Ask(host.text(R.string.onesdk_chat_report), host.text(R.string.onesdk_chat_report), label = host.text(R.string.onesdk_chat_report_reason), required = true) { reason ->
                                    channel.reportUser(m.id, reason) { _, e -> host.toast = if (e == null) host.text(R.string.onesdk_chat_reported) else host.error(e) }
                                }
                                MemberAction.KICK -> host.ask = Ask(host.text(R.string.onesdk_chat_kick_ask, m.name), host.text(R.string.onesdk_chat_kick), danger = true) {
                                    channel.removeMember(m.id) { _, e -> if (e == null) turn++ else host.check(e) }
                                }
                            }
                        }
                    }
                }
                item("foot") {
                    if (failed != null) Notice(host.error(failed)) { turn++ } else if (listed && members.isEmpty()) Notice(stringResource(R.string.onesdk_chat_loading))
                    if (info.my != null) {
                        Box(Modifier.fillMaxWidth().padding(scale.space4), Alignment.Center) {
                            Button(stringResource(R.string.onesdk_chat_leave), Modifier.fillMaxWidth()) {
                                host.ask = Ask(host.text(R.string.onesdk_chat_leave_ask), host.text(R.string.onesdk_chat_leave), danger = true) {
                                    channel.leave { _, e -> if (e == null) onLeft() else host.check(e) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 고정한 글. 화면에 없는 오래된 글은 받아 온다 */
@Composable
private fun pinned(channel: ChatChannel, seqs: List<Long>): List<ChatMessage> {
    var found by remember(channel) { mutableStateOf(emptyMap<Long, ChatMessage>()) }
    LaunchedEffect(channel, seqs) {
        for (seq in seqs - found.keys) {
            val here = channel.messages.firstOrNull { it.seq == seq }
            if (here != null) found = found + (seq to here) else channel.message(seq) { m, _ -> if (m != null) found = found + (seq to m) }
        }
    }
    return seqs.sortedDescending().mapNotNull { found[it] }
}

@Composable
private fun Head(client: ChatClient, channel: ChatChannel, view: ChannelView) {
    val info = view.info
    val other = if (info.type == ChatChannelType.DIRECT) info.users.firstOrNull { it.id != client.userId } else null
    Column(Modifier.fillMaxWidth().padding(scale.space6), Arrangement.spacedBy(scale.space2), Alignment.CenterHorizontally) {
        Avatar(other ?: ChatUser(info.id, channel.title, info.coverUrl), 72.dp)
        Text(channel.title, fontSize = scale.textLg * 1.25f, lineHeight = scale.textLg * 1.6f, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        if (info.description.isNotBlank()) Body(info.description, color = colors.text2)
    }
}

@Composable
private fun Section(title: String) {
    Line()
    Quiet(title, Modifier.fillMaxWidth().padding(start = scale.space4, end = scale.space4, top = scale.space4, bottom = scale.space1).semantics { heading() }, size = scale.textSm)
}

@Composable
private fun Toggle(label: String, on: Boolean, change: (Boolean) -> Unit) {
    Line()
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(on, role = Role.Switch, onValueChange = change).padding(horizontal = scale.space4), Arrangement.spacedBy(scale.space3), Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(
            on, null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.onAccent, checkedTrackColor = colors.accent, checkedBorderColor = colors.accent,
                uncheckedThumbColor = colors.text3, uncheckedTrackColor = colors.surface3, uncheckedBorderColor = colors.borderStrong,
            ),
        )
    }
}

@Composable
private fun Pin(m: ChatMessage) = Column(Modifier.fillMaxWidth().padding(scale.space4, scale.space2)) {
    Quiet("${m.user?.name.orEmpty()} · ${dates().full(m.at)}", maxLines = 1)
    Text(m.text.ifEmpty { stringResource(R.string.onesdk_chat_file) }, maxLines = 3, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Member(m: ChatMember, me: Boolean, blocked: Boolean, actions: List<MemberAction>, run: (MemberAction) -> Unit) {
    val host = LocalHost.current
    var menu by remember { mutableStateOf(false) }
    val about = listOfNotNull(
        if (me) stringResource(R.string.onesdk_chat_me) else null,
        if (m.role == ChatRole.OPERATOR) stringResource(R.string.onesdk_chat_operator) else null,
        if (blocked) stringResource(R.string.onesdk_chat_blocked_user) else null,
    ).joinToString(" · ")
    Box {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(actions.isNotEmpty(), role = Role.Button) { menu = true }.padding(scale.space4, scale.space2),
            Arrangement.spacedBy(scale.space3), Alignment.CenterVertically,
        ) {
            Avatar(ChatUser(m.id, m.name, m.avatarUrl), 36.dp)
            Column(Modifier.weight(1f)) {
                Text(m.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (about.isNotEmpty()) Quiet(about, maxLines = 1)
            }
            if (m.online) Quiet(stringResource(R.string.onesdk_chat_online), color = colors.success)
        }
        val items = actions.map { a ->
            val label = when (a) {
                MemberAction.DIRECT -> R.string.onesdk_chat_direct
                MemberAction.BLOCK -> R.string.onesdk_chat_block
                MemberAction.UNBLOCK -> R.string.onesdk_chat_unblock
                MemberAction.REPORT -> R.string.onesdk_chat_report
                MemberAction.KICK -> R.string.onesdk_chat_kick
            }
            MenuItem(host.text(label), danger = a == MemberAction.KICK || a == MemberAction.BLOCK) { run(a) }
        }
        Menu(menu, { menu = false }, items)
    }
}
