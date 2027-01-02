package im.onecloud.onesdk.chat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import im.onecloud.onesdk.chat.ChatChannel
import im.onecloud.onesdk.chat.ChatClient
import im.onecloud.onesdk.chat.ChatException

/**
 * 채널 목록 · 대화 · 채널 정보를 함께 담은 화면. 앱이 화면 이동을 직접 맡으려면 화면을 하나씩 쓴다.
 * @param channelId 처음에 열 채널 (알림을 눌러 들어왔을 때 등)
 * @param onBack 채널 목록에서 뒤로 갈 때
 * @param onChannelChange 지금 연 채널의 ID. 목록이면 null (아래 탭을 감추거나 알림을 지울 때)
 * @param actions 대화의 제목 옆에 둘 단추
 */
@Composable
public fun ChatMessengerScreen(
    client: ChatClient,
    modifier: Modifier = Modifier,
    channelId: String? = null,
    onBack: (() -> Unit)? = null,
    onChannelChange: (String?) -> Unit = {},
    insets: WindowInsets = WindowInsets.safeDrawing,
    actions: @Composable RowScope.(ChatChannel) -> Unit = {},
) {
    val pages = rememberSaveableStateHolder()
    var id by rememberSaveable(channelId) { mutableStateOf(channelId) }
    var info by rememberSaveable(channelId) { mutableStateOf(false) }
    /** 찾아서 누른 글. 그 자리로 가고 나면 비운다 */
    var seq by rememberSaveable(channelId) { mutableStateOf<Long?>(null) }
    val open = { channel: ChatChannel ->
        id = channel.id
        info = false
        seq = null
    }
    val list = {
        id = null
        info = false
    }
    val now = id
    LaunchedEffect(now) { onChannelChange(now) }
    if (now == null) {
        pages.SaveableStateProvider("list") {
            ChatChannelListScreen(client, open, modifier, onBack, insets) { channel, at ->
                open(channel)
                seq = at
            }
        }
        return
    }
    BackHandler { if (info) info = false else list() }
    Found(client, now, modifier, list, insets) { channel ->
        if (info) {
            ChatChannelInfoScreen(client, channel, modifier, { info = false }, open, list, insets)
        } else {
            pages.SaveableStateProvider(now) { Conversation(client, channel, modifier, list, insets, { info = true }, seq, { seq = null }) { actions(channel) } }
        }
    }
}

/** ID 로 채널을 찾는다. 앱이 다시 켜졌거나 알림으로 들어왔으면 받아 올 때까지 기다린다 */
@Composable
private fun Found(client: ChatClient, id: String, modifier: Modifier, onBack: () -> Unit, insets: WindowInsets, content: @Composable (ChatChannel) -> Unit) {
    var channel by remember(client, id) { mutableStateOf(client.channels.firstOrNull { it.id == id }) }
    var error by remember(client, id) { mutableStateOf<ChatException?>(null) }
    var turn by remember(client, id) { mutableIntStateOf(0) }
    LaunchedEffect(client, id, turn) {
        if (channel != null) return@LaunchedEffect
        client.connect()
        client.channel(id) { c, e ->
            channel = c
            error = e
        }
    }
    val found = channel
    if (found != null) return content(found)
    Frame(modifier, insets) {
        Column {
            Header("", onBack)
            val failed = error
            if (failed == null) {
                Notice(stringResource(R.string.onesdk_chat_loading))
            } else {
                Notice(errorMessage(failed) ?: stringResource(R.string.onesdk_chat_closed)) {
                    error = null
                    turn++
                }
            }
        }
    }
}
