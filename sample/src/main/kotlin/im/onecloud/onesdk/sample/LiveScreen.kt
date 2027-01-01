package im.onecloud.onesdk.sample

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.datasource.DefaultHttpDataSource
import im.onecloud.onesdk.chat.ChatChannel
import im.onecloud.onesdk.chat.ChatChannelInfo
import im.onecloud.onesdk.chat.ChatChannelListener
import im.onecloud.onesdk.chat.ChatClient
import im.onecloud.onesdk.chat.ChatConnectionStatus
import im.onecloud.onesdk.chat.ChatException
import im.onecloud.onesdk.chat.ChatMessage
import im.onecloud.onesdk.chat.ChatPermission
import im.onecloud.onesdk.chat.ChatSendState
import im.onecloud.onesdk.chat.ui.ChatColors
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import kotlin.concurrent.thread

/** 내 서버가 알려 주는 방송 — 채팅 채널과 제목, 재생 주소. 방송 전이거나 끝났으면 hls 가 없다 */
private class Live(val channelId: String, val title: String, val hls: String?, val expiresAt: Long?)

private fun live(server: String): Live {
    val c = URL(server.trimEnd('/') + "/live").openConnection() as HttpURLConnection
    try {
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
        val r = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        fun text(name: String) = if (r.isNull(name)) null else r.getString(name)
        return Live(r.getString("channelId"), text("title").orEmpty(), text("hls"), text("expiresAt")?.let { Instant.parse(it).toEpochMilli() })
    } finally {
        c.disconnect()
    }
}

private enum class Video { LOADING, OFF, FAILED, READY }

/**
 * 라이브 방송 — 영상과 공개 채널의 채팅.
 * 화면 키트를 쓰지 않고 [ChatChannel] 만으로 내 디자인을 만드는 예다.
 */
private class LiveState(context: Context, private val client: ChatClient, private val server: String) : ChatChannelListener() {
    val player: ExoPlayer = ExoPlayer.Builder(context).build()
    var video by mutableStateOf(Video.LOADING)
        private set
    var title by mutableStateOf("")
        private set
    var channel by mutableStateOf<ChatChannel?>(null)
        private set
    var messages by mutableStateOf(emptyList<ChatMessage>())
        private set
    var notice by mutableStateOf<ChatMessage?>(null)
        private set
    var online by mutableStateOf(0)
        private set
    var ready by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** 지금 글을 쓸 수 없는 까닭. 쓸 수 있으면 null */
    var blocked by mutableStateOf<Int?>(null)
        private set

    /** 위를 보고 있는 동안 온 글의 수 */
    var fresh by mutableStateOf(0)
        private set
    var atBottom = true
        set(value) {
            field = value
            if (value) fresh = 0
        }
    var muted by mutableStateOf(true)
        private set
    private val main = Handler(Looper.getMainLooper())
    private var closed = false

    init {
        player.volume = 0f
        player.playWhenReady = true
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                video = Video.FAILED
            }
        })
        load()
    }

    /** 재생 주소는 정해진 시간이 지나면 열리지 않으므로 끝나기 전에 다시 받는다 */
    fun load() {
        main.removeCallbacksAndMessages(null)
        error = null
        video = Video.LOADING
        thread {
            val r = runCatching { live(server) }
            main.post {
                if (closed) return@post
                r.onFailure {
                    video = Video.FAILED
                    if (channel == null) error = it.message ?: it.javaClass.simpleName
                }.onSuccess { live ->
                    title = live.title
                    if (channel == null) open(live.channelId)
                    if (live.hls == null) {
                        video = Video.OFF
                        return@onSuccess
                    }
                    play(live.hls)
                    live.expiresAt?.let { main.postDelayed(::load, maxOf(30_000, it - System.currentTimeMillis() - 60_000)) }
                }
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun play(url: String) {
        player.setMediaSource(HlsMediaSource.Factory(DefaultHttpDataSource.Factory()).createMediaSource(MediaItem.fromUri(url)))
        player.prepare()
        video = Video.READY
    }

    private fun open(id: String) = client.channel(id) { found, e ->
        if (closed || channel != null) return@channel
        if (found == null) {
            error = e?.message
            return@channel
        }
        channel = found
        found.addListener(this)
        found.open { _, failed -> if (failed != null) error = failed.message }
        check()
        pinned()
    }

    fun close() {
        closed = true
        main.removeCallbacksAndMessages(null)
        player.release()
        channel?.removeListener(this)
        channel?.close()
    }

    fun mute() {
        muted = !muted
        player.volume = if (muted) 0f else 1f
    }

    override fun onMessagesChanged(channel: ChatChannel, messages: List<ChatMessage>) {
        this.messages = messages.takeLast(KEEP)
    }

    override fun onMessage(channel: ChatChannel, message: ChatMessage) {
        if (!atBottom && message.user?.id != client.userId) fresh++
    }

    override fun onOnlineChanged(channel: ChatChannel, online: Int) {
        this.online = online
    }

    override fun onStatusChanged(channel: ChatChannel, status: ChatConnectionStatus) {
        if (status == ChatConnectionStatus.OPEN) ready = true
    }

    override fun onInfoChanged(channel: ChatChannel, info: ChatChannelInfo) {
        check()
        pinned()
    }

    override fun onAccessChanged(channel: ChatChannel, banned: Boolean, until: String?) = check()

    override fun onClosed(channel: ChatChannel, error: ChatException) {
        this.error = error.message
    }

    private fun check() {
        val c = channel ?: return
        blocked = when {
            c.isBanned || !c.can(ChatPermission.MESSAGE_SEND) -> R.string.live_blocked
            c.info.frozen && !c.isOperator -> R.string.live_frozen
            else -> null
        }
    }

    /** 가장 나중에 고정한 글 하나를 공지로 보인다 */
    private fun pinned() {
        val c = channel ?: return
        val seq = c.info.pins.lastOrNull()
        if (seq == null) notice = null else if (notice?.seq != seq) c.message(seq) { message, _ -> if (message != null) notice = message }
    }

    private companion object {
        /** 이만큼만 그린다. 글이 쏟아져도 화면이 느려지지 않는다 */
        const val KEEP = 300
    }
}

@Composable
fun LiveScreen(client: ChatClient, server: String, colors: ChatColors, insets: WindowInsets) {
    val context = LocalContext.current.applicationContext
    val state = remember(client, server) { LiveState(context, client, server) }
    DisposableEffect(state) { onDispose { state.close() } }
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(insets)) {
        // 가로로 넓으면 영상 옆에, 좁으면 영상 아래에 채팅을 둔다
        if (maxWidth >= 700.dp || maxWidth > maxHeight) {
            Row {
                Column(Modifier.weight(1f)) {
                    Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black), Alignment.Center) { Stage(state, colors) }
                    Title(state.title, colors)
                }
                Chat(state, client.userId, colors, Modifier.width(340.dp))
            }
        } else {
            Column {
                Stage(state, colors)
                Title(state.title, colors)
                Chat(state, client.userId, colors, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Stage(state: LiveState, colors: ChatColors) = Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).background(Color.Black), Alignment.Center) {
    val video = stringResource(R.string.live_video)
    when (state.video) {
        Video.LOADING -> CircularProgressIndicator(color = Color.White)
        Video.READY -> AndroidView({ TextureView(it).also(state.player::setVideoTextureView) }, Modifier.fillMaxSize().semantics { contentDescription = video })
        Video.OFF -> Stopped(R.string.live_off, state::load)
        Video.FAILED -> Stopped(R.string.live_failed, state::load)
    }
    Row(Modifier.align(Alignment.TopStart).padding(12.dp), Arrangement.spacedBy(8.dp)) {
        if (state.video == Video.READY) Tag("LIVE", colors.danger, colors.onDanger, FontWeight.Bold)
        if (state.online > 0) Tag(stringResource(R.string.live_watching, state.online), SHADE, Color.White)
    }
    if (state.video == Video.READY) {
        IconButton(state::mute, Modifier.align(Alignment.BottomEnd).padding(8.dp)) {
            Box(Modifier.size(36.dp).background(SHADE, CircleShape), Alignment.Center) {
                Icon(
                    painterResource(if (state.muted) R.drawable.ic_sound_off else R.drawable.ic_sound_on), stringResource(if (state.muted) R.string.live_unmute else R.string.live_mute),
                    Modifier.size(20.dp), Color.White,
                )
            }
        }
    }
}

@Composable
private fun Title(text: String, colors: ChatColors) {
    if (text.isEmpty()) return
    Text(
        text, Modifier.fillMaxWidth().background(colors.canvas).padding(horizontal = 16.dp, vertical = 12.dp), colors.text, 16.sp,
        fontWeight = FontWeight.SemiBold, lineHeight = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Tag(text: String, back: Color, color: Color, weight: FontWeight? = null) =
    Text(text, Modifier.background(back, RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 3.dp), color, 12.sp, fontWeight = weight, lineHeight = 16.sp)

@Composable
private fun Stopped(text: Int, again: () -> Unit) = Column(Modifier.padding(24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
    Text(stringResource(text), color = Color.White, textAlign = TextAlign.Center)
    OutlinedButton(again) { Text(stringResource(R.string.live_retry), color = Color.White) }
}

@Composable
private fun Chat(state: LiveState, me: String, colors: ChatColors, modifier: Modifier) = Column(modifier.fillMaxSize().background(colors.canvas)) {
    var reporting by remember { mutableStateOf<ChatMessage?>(null) }
    state.notice?.let {
        Row(Modifier.fillMaxWidth().background(colors.accentSoft).padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_pin), stringResource(R.string.live_notice), Modifier.size(16.dp), colors.accentText)
            Text(it.text, color = colors.accentText, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    val error = state.error
    if (error != null) {
        Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Text(error, color = colors.text2, textAlign = TextAlign.Center)
            OutlinedButton(state::load) { Text(stringResource(R.string.live_retry)) }
        }
    } else {
        Log(state, me, colors, Modifier.weight(1f)) { reporting = it }
    }
    HorizontalDivider(color = colors.border)
    Composer(state, colors)
    reporting?.let { message ->
        AlertDialog(
            { reporting = null }, { TextButton({ state.channel?.report(message.seq, "live"); reporting = null }) { Text(stringResource(R.string.live_report), color = colors.danger) } },
            dismissButton = { TextButton({ reporting = null }) { Text(stringResource(R.string.cancel)) } }, text = { Text(stringResource(R.string.live_report_ask)) },
        )
    }
}

@Composable
private fun Log(state: LiveState, me: String, colors: ChatColors, modifier: Modifier, report: (ChatMessage) -> Unit) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val atBottom by remember { derivedStateOf { list.firstVisibleItemIndex == 0 } }
    LaunchedEffect(atBottom) { state.atBottom = atBottom }
    // 거꾸로 놓은 목록이라 0번이 가장 새 글이다. 맨 아래를 보고 있거나 내가 쓴 글이면 따라 내려간다
    val last = state.messages.lastOrNull()
    LaunchedEffect(last?.key) { if (state.atBottom || last?.user?.id == me) list.scrollToItem(0) }
    Box(modifier.fillMaxWidth(), Alignment.BottomCenter) {
        LazyColumn(Modifier.fillMaxSize(), list, reverseLayout = true, contentPadding = PaddingValues(vertical = 8.dp)) {
            items(state.messages.asReversed(), { it.key }) { Line(it, me, state, colors, report) }
        }
        if (state.messages.isEmpty()) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                if (state.ready) Text(stringResource(R.string.live_empty), color = colors.text3) else CircularProgressIndicator()
            }
        }
        if (state.fresh > 0) Button({ scope.launch { list.scrollToItem(0) } }, Modifier.padding(bottom = 4.dp)) { Text(stringResource(R.string.live_new, state.fresh)) }
    }
}

@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Line(message: ChatMessage, me: String, state: LiveState, colors: ChatColors, report: (ChatMessage) -> Unit) {
    val name = message.user?.name.orEmpty()
    val failed = message.local?.state == ChatSendState.FAILED
    val touch = when {
        failed -> Modifier.clickable { state.channel?.retry(message) }
        message.local == null && message.user?.id != me -> Modifier.combinedClickable(onLongClickLabel = stringResource(R.string.live_report), onLongClick = { report(message) }) {}
        else -> Modifier
    }
    Row(touch.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).alpha(if (message.local != null && !failed) 0.6f else 1f), Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(24.dp).background(colors.accentSoft, CircleShape).clearAndSetSemantics {}, Alignment.Center) {
            Text(name.take(1).uppercase(), color = colors.accentText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, lineHeight = 14.sp)
        }
        Column(Modifier.padding(top = 2.dp)) {
            val host = stringResource(R.string.live_host)
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(colors.text2, fontWeight = FontWeight.SemiBold)) { append(name) }
                    if (message.user?.role == "moderator") withStyle(SpanStyle(colors.accentText, 12.sp, FontWeight.SemiBold)) { append(" $host") }
                    append("  ")
                    append(message.text)
                },
                color = colors.text, fontSize = 14.sp, lineHeight = 20.sp,
            )
            if (failed) Text(stringResource(R.string.live_send_failed), color = colors.danger, fontSize = 12.sp)
        }
    }
}

@Composable
private fun Composer(state: LiveState, colors: ChatColors) {
    var text by rememberSaveable { mutableStateOf("") }
    val blocked = state.blocked
    if (blocked != null) {
        Box(Modifier.fillMaxWidth().heightIn(min = 60.dp), Alignment.Center) { Text(stringResource(blocked), color = colors.text3) }
        return
    }
    val send = {
        val channel = state.channel
        if (channel != null && text.isNotBlank()) {
            channel.send(text.trim())
            text = ""
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        BasicTextField(
            text, { text = it.take(200) }, Modifier.weight(1f), singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(colors.text), cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }),
        ) { field ->
            Box(Modifier.heightIn(min = 48.dp).background(colors.surface2, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp), Alignment.CenterStart) {
                if (text.isEmpty()) Text(stringResource(R.string.live_placeholder), color = colors.text3)
                field()
            }
        }
        val on = text.isNotBlank() && state.channel != null
        IconButton(send, enabled = on) { Icon(painterResource(R.drawable.ic_send), stringResource(R.string.live_send), Modifier.size(24.dp), if (on) colors.accentText else colors.text3) }
    }
}

/** 목록에서 글을 구별하는 값. 보내는 중인 글은 번호가 아직 없다 */
private val ChatMessage.key: String get() = local?.id ?: seq.toString()

private val SHADE = Color(0x99000000)
