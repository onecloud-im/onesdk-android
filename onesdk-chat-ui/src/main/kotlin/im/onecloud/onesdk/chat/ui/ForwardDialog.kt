package im.onecloud.onesdk.chat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import im.onecloud.onesdk.chat.ChatChannel
import im.onecloud.onesdk.chat.ChatClient
import im.onecloud.onesdk.chat.ChatPermission

/** 전달할 대화 고르기 */
@Composable
internal fun ForwardDialog(client: ChatClient, close: () -> Unit, pick: (ChatChannel) -> Unit) {
    val host = LocalHost.current
    val view = watch(client)
    var q by rememberSaveable { mutableStateOf("") }
    val shown = view.channels.filter { it.channel.can(ChatPermission.MESSAGE_SEND) && it.title.contains(q.trim(), ignoreCase = true) }
    Sheet(stringResource(R.string.onesdk_chat_forward_to), close) {
        Column(verticalArrangement = Arrangement.spacedBy(scale.space2)) {
            Field(q, { q = it }, stringResource(R.string.onesdk_chat_find_chat), Modifier.fillMaxWidth())
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                items(shown, { it.channel.id }) { item ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = Touch).clickable(role = Role.Button) {
                            close()
                            pick(item.channel)
                        }.padding(vertical = scale.space1),
                        Arrangement.spacedBy(scale.space3), Alignment.CenterVertically,
                    ) {
                        Avatar(item.face(client.userId), 36.dp)
                        Text(item.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                item("foot") {
                    if (shown.isEmpty()) Notice(stringResource(R.string.onesdk_chat_no_results))
                    if (view.more) Box(Modifier.fillMaxWidth(), Alignment.Center) { Button(stringResource(R.string.onesdk_chat_more)) { client.loadMoreChannels { _, e -> host.check(e) } } }
                }
            }
        }
    }
}
