package im.onecloud.onesdk.chat.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import im.onecloud.onesdk.chat.ChatClient
import im.onecloud.onesdk.chat.ChatCreatePost
import im.onecloud.onesdk.chat.ChatFeed
import im.onecloud.onesdk.chat.ChatPost
import im.onecloud.onesdk.chat.ChatPostUpdate
import im.onecloud.onesdk.chat.ChatUser

/** 글이나 댓글을 신고한다 */
internal fun Host.report(client: ChatClient, postId: String, commentId: String? = null) {
    ask = Ask(text(R.string.onesdk_chat_report), text(R.string.onesdk_chat_report), label = text(R.string.onesdk_chat_report_reason), required = true) { reason ->
        client.feeds.report(postId, reason, commentId) { _, e -> toast = if (e == null) text(R.string.onesdk_chat_reported) else error(e) }
    }
}

/** 쓴 사람과 시각 */
@Composable
internal fun Who(user: ChatUser, at: String, edited: Boolean, size: Dp, modifier: Modifier = Modifier, onUser: ((ChatUser) -> Unit)? = null) {
    val time = dates().full(at) + if (edited) " · ${stringResource(R.string.onesdk_chat_edited)}" else ""
    Row(
        modifier.then(if (onUser != null) Modifier.heightIn(min = Touch).clickable(role = Role.Button) { onUser(user) } else Modifier),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Avatar(user, size)
        Column {
            Text(user.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Quiet(time)
        }
    }
}

/** 글 하나 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PostCard(client: ChatClient, post: ChatPost, pinned: Boolean, feed: ChatFeed?, onUser: ((ChatUser) -> Unit)?, onComments: () -> Unit) {
    val feeds = client.feeds
    val host = LocalHost.current
    val clipboard = LocalClipboardManager.current
    val target = translateTo(client.me?.translateLanguages.orEmpty(), locale().toLanguageTag())
    var menu by remember { mutableStateOf(false) }
    var emoji by remember { mutableStateOf(false) }
    var editing by rememberSaveable(post.id) { mutableStateOf(false) }
    // 글을 고치면 번역은 버린다
    var translated by remember(post.id, post.text) { mutableStateOf<String?>(null) }
    val react = { key: String -> feeds.react(post, key, key !in post.mine.reactions) { _, e -> host.check(e) } }

    Column(Modifier.fillMaxWidth().padding(start = scale.space4, top = scale.space3)) {
        if (pinned) {
            Row(Modifier.padding(bottom = scale.space1), Arrangement.spacedBy(scale.space1), Alignment.CenterVertically) {
                Icon(Icons.PIN.image, null, Modifier.size(14.dp), colors.text3)
                Quiet(stringResource(R.string.onesdk_chat_pinned_post))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Who(post.user, post.createdAt, post.editedAt != null, 36.dp, Modifier.weight(1f), onUser)
            Box {
                IconButton(Icons.MORE, stringResource(R.string.onesdk_chat_message_menu)) { menu = true }
                val items = postActions(post, client.userId, feed?.canManage == true, target != null).map { a ->
                    when (a) {
                        PostAction.TRANSLATE -> MenuItem(host.text(if (translated != null) R.string.onesdk_chat_original else R.string.onesdk_chat_translate)) {
                            if (translated != null) translated = null else feeds.translate(post.id, target!!) { r, e ->
                                host.check(e)
                                translated = r?.text
                            }
                        }
                        PostAction.COPY -> MenuItem(host.text(R.string.onesdk_chat_copy)) { clipboard.setText(AnnotatedString(post.text)) }
                        PostAction.EDIT -> MenuItem(host.text(R.string.onesdk_chat_edit)) { editing = true }
                        // 고정이 바뀐 것은 실시간으로 돌아온다
                        PostAction.PIN -> MenuItem(host.text(if (pinned) R.string.onesdk_chat_unpin else R.string.onesdk_chat_pin)) { feeds.pin(feed!!.id, post.id, !pinned) { _, e -> host.check(e) } }
                        PostAction.TAKE_OUT -> MenuItem(host.text(R.string.onesdk_chat_take_out)) {
                            val takeOut = { feeds.removeFromFeed(feed!!.id, post.id) { _, e -> host.check(e) } }
                            if (takeOutRemoves(post)) host.ask = Ask(host.text(R.string.onesdk_chat_remove_ask), host.text(R.string.onesdk_chat_remove), danger = true) { takeOut() } else takeOut()
                        }
                        PostAction.REPORT -> MenuItem(host.text(R.string.onesdk_chat_report)) { host.report(client, post.id) }
                        PostAction.REMOVE -> MenuItem(host.text(R.string.onesdk_chat_remove), danger = true) {
                            host.ask = Ask(host.text(R.string.onesdk_chat_remove_ask), host.text(R.string.onesdk_chat_remove), danger = true) { feeds.deletePost(post.id) { _, e -> host.check(e) } }
                        }
                    }
                }
                Menu(menu, { menu = false }, items)
            }
        }
        Column(Modifier.padding(end = scale.space4, top = scale.space1)) {
            if (editing) {
                val draft = remember(post.id) { DraftState(Draft(post.text)) }
                Write(draft, stringResource(R.string.onesdk_chat_write_post), stringResource(R.string.onesdk_chat_save), client.me?.feeds?.postMax ?: 0, cancel = { editing = false }) { d, done ->
                    feeds.editPost(post.id, ChatPostUpdate(text = d.text.trim())) { _, e ->
                        host.check(e)
                        done(false)
                        if (e == null) editing = false
                    }
                }
            } else {
                Content(client, post)
                translated?.let { Translated(it) }
            }
            val origin = post.repostOf
            if (origin != null) {
                val shape = RoundedCornerShape(scale.radiusMd)
                Column(Modifier.padding(top = scale.space2).fillMaxWidth().border(1.dp, colors.border, shape).padding(scale.space3)) {
                    val inner = origin.post
                    if (inner == null) {
                        Quiet(stringResource(R.string.onesdk_chat_gone), size = scale.textSm)
                    } else {
                        Who(inner.user, inner.createdAt, inner.editedAt != null, 24.dp, onUser = onUser)
                        Content(client, inner)
                    }
                }
            }
            val others = post.counts.reactions.filterKeys { it != LIKE }
            if (others.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(scale.space1)) {
                    for ((key, n) in others) ReactionChip(key, n, key in post.mine.reactions) { react(key) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(end = scale.space2), verticalAlignment = Alignment.CenterVertically) {
            CountButton(Icons.HEART, stringResource(R.string.onesdk_chat_like), post.counts.reactions[LIKE] ?: 0, LIKE in post.mine.reactions) { react(LIKE) }
            CountButton(Icons.CHAT, stringResource(R.string.onesdk_chat_comment), post.counts.comments, onClick = onComments)
            CountButton(Icons.REPOST, stringResource(R.string.onesdk_chat_repost), post.counts.reposts) {
                val title = host.text(R.string.onesdk_chat_repost)
                host.ask = Ask(title, title, label = host.text(R.string.onesdk_chat_repost_note)) { note ->
                    feeds.post(ChatCreatePost(note, repostOf = repostTarget(post))) { _, e -> host.toast = if (e == null) host.text(R.string.onesdk_chat_reposted) else host.error(e) }
                }
            }
            CountButton(Icons.BOOKMARK, stringResource(if (post.mine.bookmarked) R.string.onesdk_chat_unbookmark else R.string.onesdk_chat_bookmark), 0, post.mine.bookmarked) {
                feeds.bookmark(post, !post.mine.bookmarked) { _, e -> host.check(e) }
            }
            Spacer(Modifier.weight(1f))
            Box {
                IconButton(Icons.SMILE, stringResource(R.string.onesdk_chat_emoji), tint = colors.text3) { emoji = true }
                Menu(emoji, { emoji = false }, emptyList(), POST_EMOJI, react)
            }
        }
    }
    Line()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Content(client: ChatClient, post: ChatPost) {
    if (post.text.isNotEmpty()) Body(post.text)
    for (f in post.files) FileView(f) { client.feeds.fileUrl(post.id, f, it) }
    if (post.tags.isNotEmpty()) {
        FlowRow(Modifier.padding(top = scale.space1), Arrangement.spacedBy(scale.space2)) { for (tag in post.tags) Quiet("#$tag", size = scale.textSm, color = colors.accentText) }
    }
}
