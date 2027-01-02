package im.onecloud.onesdk.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import im.onecloud.onesdk.chat.ChatPoll
import im.onecloud.onesdk.chat.ChatPollInput
import kotlinx.coroutines.delay

/**
 * 글 속의 투표. 보기를 누르면 바로 투표하고, 고른 것을 다시 누르면 취소한다
 * @param vote 투표할 수 없으면 null
 */
@Composable
internal fun PollCard(poll: ChatPoll, voted: List<Int>, vote: ((List<Int>) -> Unit)?) {
    var ended by remember(poll) { mutableStateOf(pollEnded(poll)) }
    LaunchedEffect(poll) {
        // 보고 있는 동안 끝날 수 있다
        val left = (poll.closesAt?.let(::millisOf) ?: return@LaunchedEffect) - System.currentTimeMillis()
        if (!ended && left > 0) {
            delay(left)
            ended = true
        }
    }
    val shape = RoundedCornerShape(scale.radiusMd)
    Column(
        Modifier.padding(top = scale.space1).widthIn(max = 360.dp).fillMaxWidth().clip(shape).background(colors.surface).border(1.dp, colors.border, shape).padding(scale.space3),
        Arrangement.spacedBy(scale.space2),
    ) {
        Text(poll.question, fontWeight = FontWeight.SemiBold)
        Column(if (poll.multiple) Modifier else Modifier.selectableGroup(), Arrangement.spacedBy(scale.space2)) {
            poll.options.forEachIndexed { i, option ->
                OptionRow(option.text, option.votes, share(option.votes, poll.voters), i in voted, poll.multiple, if (ended || vote == null) null else ({ vote(picked(voted, i, poll.multiple)) }))
            }
        }
        val notes = listOfNotNull(
            stringResource(R.string.onesdk_chat_voters, poll.voters),
            if (ended) stringResource(R.string.onesdk_chat_poll_ended) else if (poll.multiple) stringResource(R.string.onesdk_chat_multiple_on) else null,
        )
        Quiet(notes.joinToString(" · "))
    }
}

@Composable
private fun OptionRow(text: String, votes: Int, share: Float, on: Boolean, multiple: Boolean, press: (() -> Unit)?) {
    val shape = RoundedCornerShape(scale.radiusSm)
    val about = stringResource(R.string.onesdk_chat_votes, text, votes)
    val fill = if (on) colors.accentSoft else colors.surface3
    val right = LocalLayoutDirection.current == LayoutDirection.Rtl
    val enabled = press != null
    val choose = if (multiple) Modifier.toggleable(on, enabled, Role.Checkbox) { press?.invoke() } else Modifier.selectable(on, enabled, Role.RadioButton) { press?.invoke() }
    Row(
        Modifier.fillMaxWidth().heightIn(min = Touch).clip(shape).background(colors.surface2)
            .drawBehind { drawRect(fill, Offset(if (right) size.width * (1 - share) else 0f, 0f), Size(size.width * share, size.height)) }
            .border(1.dp, if (on) colors.accentText else colors.border, shape).then(choose).semantics { contentDescription = about }.padding(scale.space3, scale.space2),
        Arrangement.spacedBy(scale.space2), Alignment.CenterVertically,
    ) {
        if (on) Icon(Icons.CHECK.image, null, Modifier.size(16.dp), colors.accentText)
        Text(text, Modifier.weight(1f).clearAndSetSemantics { }, color = if (on) colors.accentText else colors.text)
        Text(votes.toString(), Modifier.clearAndSetSemantics { }, color = colors.text2, fontSize = scale.textSm)
    }
}

private val TypedSaver = listSaver<List<String>, String>({ it }, { it })

/** 투표 만들기 */
@Composable
internal fun PollDialog(close: () -> Unit, send: (ChatPollInput) -> Unit) {
    var question by rememberSaveable { mutableStateOf("") }
    var typed by rememberSaveable(stateSaver = TypedSaver) { mutableStateOf(listOf("", "")) }
    var multiple by rememberSaveable { mutableStateOf(false) }
    val options = pollOptions(typed)
    Sheet(stringResource(R.string.onesdk_chat_new_poll), close, {
        Button(stringResource(R.string.onesdk_chat_send), primary = true, enabled = question.isNotBlank() && options.size >= OPTIONS_MIN) {
            close()
            send(ChatPollInput(question.trim(), options, multiple))
        }
    }) {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(scale.space2)) {
            Field(question, { question = it.take(QUESTION_MAX) }, stringResource(R.string.onesdk_chat_question), Modifier.fillMaxWidth(), lines = 3)
            typed.forEachIndexed { i, text ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Field(text, { to -> typed = typed.mapIndexed { n, was -> if (n == i) to.take(OPTION_MAX) else was } }, stringResource(R.string.onesdk_chat_option, i + 1), Modifier.weight(1f))
                    if (typed.size > OPTIONS_MIN) {
                        IconButton(Icons.CLOSE, stringResource(R.string.onesdk_chat_remove_option, i + 1)) { typed = typed.filterIndexed { n, _ -> n != i } }
                    }
                }
            }
            if (typed.size < OPTIONS_MAX) Button(stringResource(R.string.onesdk_chat_add_option)) { typed = typed + "" }
            Row(
                Modifier.fillMaxWidth().heightIn(min = Touch).toggleable(multiple, role = Role.Checkbox) { multiple = it },
                Arrangement.spacedBy(scale.space2), Alignment.CenterVertically,
            ) {
                val box = RoundedCornerShape(6.dp)
                Box(Modifier.size(22.dp).clip(box).background(if (multiple) colors.accent else colors.surface2).border(1.dp, if (multiple) colors.accent else colors.borderStrong, box), Alignment.Center) {
                    if (multiple) Icon(Icons.CHECK.image, null, Modifier.size(16.dp), colors.onAccent)
                }
                Text(stringResource(R.string.onesdk_chat_multiple))
            }
        }
    }
}
