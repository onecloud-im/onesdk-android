package im.onecloud.onesdk.chat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import im.onecloud.onesdk.chat.ChatChannel
import im.onecloud.onesdk.chat.ChatChannelInfo
import im.onecloud.onesdk.chat.ChatChannelListener
import im.onecloud.onesdk.chat.ChatChannelType
import im.onecloud.onesdk.chat.ChatClient
import im.onecloud.onesdk.chat.ChatConnectionStatus
import im.onecloud.onesdk.chat.ChatException
import im.onecloud.onesdk.chat.ChatMember
import im.onecloud.onesdk.chat.ChatMessage
import im.onecloud.onesdk.chat.ChatPermission
import im.onecloud.onesdk.chat.ChatSendOptions
import im.onecloud.onesdk.chat.ChatSendState
import im.onecloud.onesdk.chat.ChatUser
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal data class ChannelView(
    val info: ChatChannelInfo,
    val messages: List<ChatMessage>,
    val members: List<ChatMember>,
    val typing: List<ChatUser>,
    val reads: Map<String, Long>,
    val online: Int,
    val status: ChatConnectionStatus,
    val more: Boolean,
    val banned: Boolean,
)

@Composable
internal fun watch(c: ChatChannel): ChannelView = watched(c, { ChannelView(c.info, c.messages, c.members, c.typing, c.reads, c.online, c.status, c.hasMore, c.isBanned) }) { changed ->
    val l = object : ChatChannelListener() {
        override fun onMessagesChanged(channel: ChatChannel, messages: List<ChatMessage>) = changed()
        override fun onInfoChanged(channel: ChatChannel, info: ChatChannelInfo) = changed()
        override fun onMembersChanged(channel: ChatChannel, members: List<ChatMember>) = changed()
        override fun onTypingChanged(channel: ChatChannel, users: List<ChatUser>) = changed()
        override fun onRead(channel: ChatChannel, userId: String, seq: Long) = changed()
        override fun onOnlineChanged(channel: ChatChannel, online: Int) = changed()
        override fun onStatusChanged(channel: ChatChannel, status: ChatConnectionStatus) = changed()
        override fun onAccessChanged(channel: ChatChannel, banned: Boolean, until: String?) = changed()
        override fun onClosed(channel: ChatChannel, error: ChatException) = changed()
    }
    c.addListener(l)
    val off = { c.removeListener(l) }
    off
}

/** 대화 하나에서 화면의 줄들이 함께 쓰는 것 */
private class Talk(val client: ChatClient, val channel: ChatChannel, val host: Host, val users: Map<String, ChatUser>, val target: String?, val copy: (String) -> Unit) {
    val me: String get() = client.userId
    val translated = mutableStateMapOf<Long, String>()

    /** 찾아온 글. 잠깐 바탕을 칠한다 */
    var marked by mutableStateOf<Long?>(null)

    /** 전달하려고 고른 글 */
    var forwarding by mutableStateOf<ChatMessage?>(null)

    fun forward(m: ChatMessage, to: ChatChannel) = channel.forward(listOf(m.seq), to.id) { r, e ->
        host.toast = if (r != null && r.messages.isNotEmpty()) host.text(R.string.onesdk_chat_forward_done, to.title) else host.error(e)
    }

    /** @param changed 바뀐 글 */
    fun endPoll(m: ChatMessage, changed: (ChatMessage) -> Unit) {
        host.ask = Ask(host.text(R.string.onesdk_chat_end_poll_ask), host.text(R.string.onesdk_chat_end_poll)) {
            channel.closePoll(m.seq) { saved, e ->
                host.check(e)
                if (saved != null) changed(saved.copy(mine = m.mine, voted = m.voted))
            }
        }
    }

    fun translate(m: ChatMessage) {
        if (translated.remove(m.seq) != null || target == null) return
        channel.translate(listOf(m.seq), target) { r, e ->
            host.check(e)
            r?.firstOrNull()?.let { translated[m.seq] = it.text }
        }
    }

    fun report(m: ChatMessage) {
        host.ask = Ask(host.text(R.string.onesdk_chat_report), host.text(R.string.onesdk_chat_report), label = host.text(R.string.onesdk_chat_report_reason), required = true) { reason ->
            channel.report(m.seq, reason) { _, e -> host.toast = if (e == null) host.text(R.string.onesdk_chat_reported) else host.error(e) }
        }
    }

    fun remove(m: ChatMessage, done: () -> Unit) {
        host.ask = Ask(host.text(R.string.onesdk_chat_remove_ask), host.text(R.string.onesdk_chat_remove), danger = true) {
            channel.remove(m.seq) { _, e -> if (e == null) done() else host.check(e) }
        }
    }
}

/**
 * 대화 하나. 화면이 보이는 동안 채널을 열어 두고, 나가면 닫는다.
 * @param onInfo 넣으면 제목 옆에 정보 단추가 생긴다. [ChatChannelInfoScreen] 을 연다
 * @param messageSeq 이 번호의 글로 가서 잠깐 표시한다 (찾은 글을 눌렀을 때 등). 아주 오래된 글이면 그 글만 따로 보인다
 * @param actions 제목 옆에 둘 단추 (통화 · 설정 등)
 */
@Composable
public fun ChatConversationScreen(
    client: ChatClient,
    channel: ChatChannel,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    insets: WindowInsets = WindowInsets.safeDrawing,
    onInfo: (() -> Unit)? = null,
    messageSeq: Long? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    var seq by rememberSaveable(channel.id, messageSeq) { mutableStateOf(messageSeq) }
    Conversation(client, channel, modifier, onBack, insets, onInfo, seq, { seq = null }, actions)
}

/** 찾은 글이 목록에 없을 때 이전 글을 더 받아 보는 횟수 */
private const val REVEAL_PAGES = 10

/**
 * @param seq 찾아갈 글
 * @param revealed 그 글로 갔다. seq 를 비운다
 */
@Composable
internal fun Conversation(
    client: ChatClient,
    channel: ChatChannel,
    modifier: Modifier,
    onBack: (() -> Unit)?,
    insets: WindowInsets,
    onInfo: (() -> Unit)?,
    seq: Long?,
    revealed: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    Frame(modifier, insets) {
        val host = LocalHost.current
        val view = watch(channel)
        val clipboard = LocalClipboardManager.current
        val tag = locale().toLanguageTag()
        val users = remember(view.info.users, view.members) { view.info.users.associateBy { it.id } + view.members.associate { it.id to ChatUser(it.id, it.name, it.avatarUrl) } }
        val talk = remember(channel, host, users, tag) {
            Talk(client, channel, host, users, translateTo(client.me?.translateLanguages.orEmpty(), tag)) { clipboard.setText(AnnotatedString(it)) }
        }
        val draft = rememberDraft(channel.id)
        val list = rememberLazyListState()
        // 열 때 어디까지 읽었는지. 읽음으로 바뀐 뒤에도 "새 메시지" 자리는 그대로다
        val readTo = rememberSaveable(channel.id) { channel.info.my?.takeIf { it.unread > 0 }?.readSeq ?: -1L }
        var turn by remember(channel) { mutableIntStateOf(0) }
        var opened by remember(channel) { mutableStateOf(false) }
        var failed by remember(channel) { mutableStateOf<ChatException?>(null) }
        var root by rememberSaveable(channel.id) { mutableStateOf<Long?>(null) }

        DisposableEffect(channel, turn) {
            channel.open { _, e ->
                failed = e
                opened = e == null
                if (e == null && channel.info.type != ChatChannelType.OPEN && channel.can(ChatPermission.MEMBER_LIST)) channel.loadMembers()
            }
            onDispose { channel.close() }
        }

        LaunchedEffect(seq, opened) {
            if (seq == null || !opened) return@LaunchedEffect
            root = null
            var pages = 0
            while (channel.hasMore && pages++ < REVEAL_PAGES && channel.messages.none { it.seq in 1..seq }) {
                val e = suspendCancellableCoroutine { c -> channel.loadOlder { _, e -> if (c.isActive) c.resume(e) } }
                if (e != null) break
            }
            if (channel.messages.any { it.seq == seq }) {
                talk.marked = seq
            } else {
                host.toast = host.text(R.string.onesdk_chat_not_loaded)
                root = seq
            }
            revealed()
        }
        talk.forwarding?.let { m -> ForwardDialog(client, { talk.forwarding = null }) { talk.forward(m, it) } }

        val thread = root
        if (thread != null) {
            BackHandler { root = null }
            ThreadPage(talk, thread, view) { root = null }
        } else {
            Column(Modifier.fillMaxSize()) {
                Header(channel.title, onBack, subtitle(view)) {
                    actions()
                    if (onInfo != null) IconButton(Icons.INFO, stringResource(R.string.onesdk_chat_info), onClick = onInfo)
                }
                if (view.status == ChatConnectionStatus.RETRYING) Offline()
                val error = failed
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (view.messages.isEmpty()) {
                        when {
                            error != null -> Notice(errorMessage(error) ?: stringResource(R.string.onesdk_chat_closed)) {
                                failed = null
                                turn++
                            }
                            !opened -> Notice(stringResource(R.string.onesdk_chat_loading))
                            else -> Notice(stringResource(R.string.onesdk_chat_no_messages))
                        }
                    } else {
                        Log(talk, view, list, readTo.takeIf { it >= 0 }, draft) { root = it }
                    }
                }
                Bar(talk, view, draft, null)
            }
        }
    }
}

@Composable
private fun subtitle(v: ChannelView): String = when (v.info.type) {
    ChatChannelType.DIRECT -> ""
    ChatChannelType.OPEN -> if (v.online > 0) "${stringResource(R.string.onesdk_chat_online)} ${v.online}" else ""
    ChatChannelType.GROUP -> stringResource(R.string.onesdk_chat_members, v.info.members)
}

@Composable
private fun Log(talk: Talk, view: ChannelView, list: LazyListState, readTo: Long?, draft: DraftState, openThread: (Long) -> Unit) {
    val channel = talk.channel
    val scope = rememberCoroutineScope()
    val reads = view.reads.takeIf { view.info.type != ChatChannelType.OPEN }
    // 아래부터 쌓으므로 뒤집는다
    val rows = remember(view.messages, reads, readTo) { chatRows(view.messages, talk.me, readTo, reads).asReversed() }
    val atEnd by remember(list) { derivedStateOf { list.firstVisibleItemIndex == 0 } }
    val nearTop by remember(list) { derivedStateOf { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.layoutInfo.totalItemsCount - 8 } }
    var loading by remember(channel) { mutableStateOf(false) }
    var broken by remember(channel) { mutableStateOf<ChatException?>(null) }
    val older = {
        loading = true
        broken = null
        channel.loadOlder { _, e ->
            loading = false
            broken = e
        }
    }
    if (nearTop && view.more && !loading && broken == null) LaunchedEffect(view.messages.firstOrNull()?.seq) { older() }

    // 맨 아래를 보고 있었거나 내가 보낸 글이면 따라 내려간다
    val newest = view.messages.last()
    var stick by remember(channel) { mutableStateOf(true) }
    LaunchedEffect(atEnd, list.isScrollInProgress) { if (list.isScrollInProgress || atEnd) stick = atEnd }
    LaunchedEffect(keyOf(newest)) { if (talk.marked == null && (stick || newest.local != null)) list.scrollToItem(0) }
    val marked = talk.marked
    val place = if (marked == null) -1 else rows.indexOfFirst { it is ChatRow.Message && it.message.seq == marked }
    // 받은 글이 줄에 들어온 뒤에 간다
    LaunchedEffect(marked, place >= 0) {
        if (marked == null) return@LaunchedEffect
        if (place >= 0) {
            stick = false
            // 가운데쯤에 오게 한다
            list.scrollToItem(place, -list.layoutInfo.viewportSize.height / 3)
        }
        delay(2_500)
        talk.marked = null
    }
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(atEnd, focused, newest.seq) { if (atEnd && focused && newest.seq > 0) channel.markRead() }

    Box {
        LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(vertical = scale.space3), reverseLayout = true) {
            items(rows, { it.key }, { it::class }) { Line(talk, it, false, draft, openThread) }
            item("top") {
                if (broken != null) Notice(talk.host.error(broken)) { older() } else if (loading) Notice(stringResource(R.string.onesdk_chat_loading))
            }
        }
        if (!atEnd) {
            Box(Modifier.align(Alignment.BottomEnd).padding(scale.space3)) {
                Button(stringResource(if ((view.info.my?.unread ?: 0) > 0) R.string.onesdk_chat_new_messages else R.string.onesdk_chat_to_latest)) { scope.launch { list.scrollToItem(0) } }
            }
        }
    }
}

@Composable
private fun Line(talk: Talk, row: ChatRow, inThread: Boolean, draft: DraftState, openThread: (Long) -> Unit, changed: (ChatMessage) -> Unit = {}, removed: (Long) -> Unit = {}) {
    when (row) {
        is ChatRow.Day -> Quiet(dates().day(row.at), Modifier.fillMaxWidth().padding(scale.space4, scale.space3).semantics { heading() }, align = TextAlign.Center)
        ChatRow.New -> Row(Modifier.fillMaxWidth().padding(scale.space4, scale.space2), Arrangement.spacedBy(scale.space2), Alignment.CenterVertically) {
            HorizontalDivider(Modifier.weight(1f), 1.dp, colors.accentText)
            Quiet(stringResource(R.string.onesdk_chat_new_messages), color = colors.accentText)
            HorizontalDivider(Modifier.weight(1f), 1.dp, colors.accentText)
        }
        is ChatRow.System -> Quiet(row.message.text, Modifier.fillMaxWidth().padding(scale.space4, scale.space2), align = TextAlign.Center, size = scale.textSm)
        is ChatRow.Message -> MessageLine(talk, row, inThread, draft, openThread, changed, removed)
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun MessageLine(talk: Talk, row: ChatRow.Message, inThread: Boolean, draft: DraftState, openThread: (Long) -> Unit, changed: (ChatMessage) -> Unit, removed: (Long) -> Unit) {
    val m = row.message
    val channel = talk.channel
    val host = talk.host
    var menu by remember { mutableStateOf(false) }
    val actions = messageActions(m, talk.me, channel::can, talk.target != null, inThread)
    val canReact = m.local == null && channel.can(ChatPermission.MESSAGE_REACT)
    val react = { key: String -> channel.react(m.seq, key, key !in m.mine) { _, e -> host.check(e) } }
    val name = m.user?.name.orEmpty()
    Box {
        Row(
            Modifier.fillMaxWidth().then(if (talk.marked == m.seq) Modifier.background(colors.accentSoft) else Modifier).combinedClickable(
                enabled = actions.isNotEmpty() || canReact, interactionSource = null, indication = null,
                onLongClickLabel = stringResource(R.string.onesdk_chat_message_menu), onLongClick = { menu = true }, onClick = {},
            ).padding(start = scale.space4, end = scale.space4, top = if (row.first) scale.space3 else 2.dp, bottom = 2.dp),
            Arrangement.spacedBy(10.dp),
        ) {
            if (row.first) Avatar(talk.users[m.user?.id] ?: ChatUser(m.user?.id.orEmpty(), name), 36.dp) else Spacer(Modifier.width(36.dp))
            Column(Modifier.weight(1f).alpha(if (m.local?.state == ChatSendState.SENDING) 0.6f else 1f)) {
                if (row.first) {
                    Row(horizontalArrangement = Arrangement.spacedBy(scale.space2), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.weight(1f, fill = false), fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Quiet(dates().time(m.at))
                        if (m.pinned) Icon(Icons.PIN.image, stringResource(R.string.onesdk_chat_pin), Modifier.size(14.dp), colors.text3)
                    }
                }
                val quote = m.quote
                if (quote != null && !inThread) Quiet("${quote.name.orEmpty()}  ${quote.text.orEmpty()}".trim(), maxLines = 1, size = scale.textSm)
                if (m.forwarded) Quiet(stringResource(R.string.onesdk_chat_forwarded))
                val poll = m.poll
                if (poll != null) {
                    PollCard(poll, m.voted, if (!canReact) null else ({ options ->
                        channel.vote(m.seq, options) { now, e ->
                            host.check(e)
                            if (now != null) changed(m.copy(poll = now, voted = options))
                        }
                    }))
                } else if (m.text.isNotEmpty()) {
                    Body(m.text)
                }
                talk.translated[m.seq]?.let { Translated(it) }
                m.preview?.let { LinkCard(it) }
                for (f in m.files) FileView(f) { channel.fileUrl(f, it) }
                if (m.reactions.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(scale.space1)) {
                        for ((key, n) in m.reactions) ReactionChip(key, n, key in m.mine, canReact) { react(key) }
                    }
                }
                if (m.replies > 0 && !inThread) Button(stringResource(R.string.onesdk_chat_replies, m.replies)) { openThread(m.seq) }
                if (m.editedAt != null) Quiet(stringResource(R.string.onesdk_chat_edited))
                if (row.read > 0) Quiet(stringResource(R.string.onesdk_chat_read, row.read))
                if (m.local?.state == ChatSendState.FAILED) {
                    Quiet(errorMessage(m.local?.error) ?: stringResource(R.string.onesdk_chat_failed), color = colors.danger)
                    Row(horizontalArrangement = Arrangement.spacedBy(scale.space2)) {
                        Button(stringResource(R.string.onesdk_chat_retry)) { channel.retry(m) }
                        Button(stringResource(R.string.onesdk_chat_discard)) { channel.discard(m) }
                    }
                }
            }
        }
        val items = actions.map { a ->
            when (a) {
                MessageAction.REPLY -> MenuItem(host.text(R.string.onesdk_chat_reply)) { draft.value = draft.value.reply(m) }
                MessageAction.THREAD -> MenuItem(host.text(R.string.onesdk_chat_thread)) { openThread(m.seq) }
                MessageAction.TRANSLATE -> MenuItem(host.text(if (m.seq in talk.translated) R.string.onesdk_chat_original else R.string.onesdk_chat_translate)) { talk.translate(m) }
                MessageAction.FORWARD -> MenuItem(host.text(R.string.onesdk_chat_forward)) { talk.forwarding = m }
                MessageAction.END_POLL -> MenuItem(host.text(R.string.onesdk_chat_end_poll)) { talk.endPoll(m, changed) }
                MessageAction.COPY -> MenuItem(host.text(R.string.onesdk_chat_copy)) { talk.copy(m.text) }
                MessageAction.EDIT -> MenuItem(host.text(R.string.onesdk_chat_edit)) { draft.value = draft.value.edit(m) }
                MessageAction.PIN -> MenuItem(host.text(if (m.pinned) R.string.onesdk_chat_unpin else R.string.onesdk_chat_pin)) { channel.pin(m.seq, !m.pinned) { _, e -> host.check(e) } }
                MessageAction.REPORT -> MenuItem(host.text(R.string.onesdk_chat_report)) { talk.report(m) }
                MessageAction.REMOVE -> MenuItem(host.text(R.string.onesdk_chat_remove), danger = true) { talk.remove(m) { removed(m.seq) } }
                MessageAction.RETRY -> MenuItem(host.text(R.string.onesdk_chat_retry)) { channel.retry(m) }
                MessageAction.DISCARD -> MenuItem(host.text(R.string.onesdk_chat_discard)) { channel.discard(m) }
            }
        }
        Menu(menu, { menu = false }, items, if (canReact) QUICK else emptyList(), react)
    }
}

/** 아래의 입력창. root 가 있으면 그 글의 답글을 쓴다 */
@Composable
private fun Bar(talk: Talk, view: ChannelView, draft: DraftState, root: Long?, edited: (ChatMessage) -> Unit = {}) {
    val channel = talk.channel
    val host = talk.host
    val typing = view.typing
    if (typing.isNotEmpty() && root == null) {
        Quiet(
            if (typing.size == 1) stringResource(R.string.onesdk_chat_typing_1, typing[0].name) else stringResource(R.string.onesdk_chat_typing_n, typing.size),
            Modifier.padding(horizontal = scale.space4, vertical = scale.space1),
        )
    }
    Line()
    val note = blockedNote(view.banned, view.info.frozen, channel::can)
    if (note != null) return Notice(stringResource(note))
    val attach = filePicker(talk.client.me, draft, bypass = channel.can(ChatPermission.LIMITS_BYPASS), upload = channel::upload)
    val voice = voiceInput("${channel.id}:${root ?: ""}", talk.client.me, channel)
    val recording = voice.recording
    var asking by rememberSaveable { mutableStateOf(false) }
    if (asking) PollDialog({ asking = false }) { channel.send("", ChatSendOptions(poll = it)) }
    val d = draft.value
    var busy by remember(draft) { mutableStateOf(false) }
    Column(Modifier.padding(scale.space2), Arrangement.spacedBy(scale.space2)) {
        val about = d.editing ?: d.replyTo
        if (about != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(start = scale.space2)) {
                    Quiet(stringResource(if (d.editing != null) R.string.onesdk_chat_edit else R.string.onesdk_chat_reply) + (about.user?.name?.let { " · $it" } ?: ""), color = colors.accentText)
                    Quiet(about.text, maxLines = 1, size = scale.textSm)
                }
                IconButton(Icons.CLOSE, stringResource(R.string.onesdk_chat_cancel)) { draft.value = d.cancel() }
            }
        }
        if (recording != null) {
            RecordBar(recording, voice.close) {
                recording.send(channel, host.text(R.string.onesdk_chat_voice), root ?: d.replyTo?.seq) { e ->
                    host.check(e)
                    if (e == null) {
                        voice.close()
                        draft.value = draft.value.copy(replyTo = null)
                    }
                }
            }
            return@Column
        }
        if (d.editing == null) DraftFiles(draft)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(scale.space1)) {
            if (attach != null && d.editing == null && channel.can(ChatPermission.FILE_SEND)) IconButton(Icons.ATTACH, stringResource(R.string.onesdk_chat_attach), onClick = attach)
            // 좁은 화면에서도 쓰는 칸이 넓게, 쓰기 시작하면 감춘다
            val empty = d.editing == null && d.text.isBlank() && d.files.isEmpty()
            if (root == null && empty) IconButton(Icons.POLL, stringResource(R.string.onesdk_chat_new_poll)) { asking = true }
            val max = talk.client.me?.messageMax ?: 0
            Field(d.text, {
                draft.value = d.copy(text = if (max > 0) it.take(max) else it)
                if (it.isNotBlank() && d.editing == null) channel.sendTyping()
            }, stringResource(R.string.onesdk_chat_placeholder), Modifier.weight(1f), lines = 6)
            val ready = !busy && d.canSubmit(max)
            val record = voice.start
            if (empty && record != null) IconButton(Icons.MIC, stringResource(R.string.onesdk_chat_record), onClick = record)
            else IconButton(Icons.SEND, stringResource(if (d.editing != null) R.string.onesdk_chat_save else R.string.onesdk_chat_send), tint = colors.accentText, enabled = ready) {
                val editing = d.editing
                if (editing != null) {
                    busy = true
                    channel.edit(editing.seq, d.text.trim()) { m, e ->
                        busy = false
                        host.check(e)
                        if (e == null) draft.value = draft.value.sent()
                        if (m != null) edited(m)
                    }
                } else {
                    channel.send(d.text.trim(), ChatSendOptions(replyTo = root ?: d.replyTo?.seq, files = d.ready))
                    draft.value = d.sent()
                }
            }
        }
    }
}

/** 글 하나의 답글 */
@Composable
private fun ThreadPage(talk: Talk, root: Long, view: ChannelView, back: () -> Unit) {
    val channel = talk.channel
    var loaded by remember(root) { mutableStateOf<List<ChatMessage>?>(null) }
    var head by remember(root) { mutableStateOf(channel.messages.firstOrNull { it.seq == root }) }
    var more by remember(root) { mutableStateOf(false) }
    var failed by remember(root) { mutableStateOf<ChatException?>(null) }
    var gone by remember(root) { mutableStateOf(emptySet<Long>()) }
    val draft = rememberDraft("${channel.id}:$root")
    fun load(before: Long?) {
        failed = null
        channel.replies(root, before) { r, e ->
            failed = e
            if (r != null) {
                more = r.size >= PAGE
                loaded = r + loaded.orEmpty()
            }
        }
    }
    LaunchedEffect(root) {
        if (head == null) channel.message(root) { m, _ -> head = m }
        load(null)
    }
    val swap = { m: ChatMessage ->
        loaded = loaded?.map { if (it.seq == m.seq) m else it }
        if (m.seq == root) head = m
    }
    val top = view.messages.firstOrNull { it.seq == root } ?: head
    val replies = remember(loaded, view.messages, gone) { threadMessages(root, loaded.orEmpty(), view.messages, gone) }
    // 답글 표시는 이 화면에서는 모두 같으므로 뺀다
    val rows = remember(replies) { chatRows(replies.map { it.copy(replyTo = null) }, talk.me) }
    Column(Modifier.fillMaxSize()) {
        Header(stringResource(R.string.onesdk_chat_thread), back)
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (top != null) {
                item("root") {
                    MessageLine(talk, ChatRow.Message("root", top, first = true, read = 0), true, draft, {}, swap) { back() }
                    Spacer(Modifier.padding(scale.space1))
                    Line()
                }
            }
            if (more) {
                item("more") {
                    Box(Modifier.fillMaxWidth(), Alignment.Center) { Button(stringResource(R.string.onesdk_chat_more)) { load(replies.firstOrNull()?.seq) } }
                }
            }
            items(rows, { it.key }, { it::class }) { Line(talk, it, true, draft, {}, swap) { seq -> gone = gone + seq } }
            item("foot") {
                if (failed != null) Notice(talk.host.error(failed)) { load(loaded?.firstOrNull()?.seq) } else if (loaded == null) Notice(stringResource(R.string.onesdk_chat_loading))
            }
        }
        Bar(talk, view, draft, root, swap)
    }
}

/** 답글을 한 번에 받는 수 */
private const val PAGE = 50
