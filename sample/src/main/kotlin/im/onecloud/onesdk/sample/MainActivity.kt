package im.onecloud.onesdk.sample

import android.graphics.Color.TRANSPARENT
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import im.onecloud.onesdk.chat.ChatClient
import im.onecloud.onesdk.chat.ChatClientListener
import im.onecloud.onesdk.chat.ChatUnread
import im.onecloud.onesdk.chat.ui.ChatColors
import im.onecloud.onesdk.chat.ui.ChatFeedScreen
import im.onecloud.onesdk.chat.ui.ChatMessengerScreen
import im.onecloud.onesdk.chat.ui.ChatTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as SampleApp
        setContent {
            val dark = when (app.design.brightness) {
                Brightness.SYSTEM -> isSystemInDarkTheme()
                Brightness.LIGHT -> false
                Brightness.DARK -> true
            }
            LaunchedEffect(dark) { enableEdgeToEdge(SystemBarStyle.auto(TRANSPARENT, TRANSPARENT) { dark }, SystemBarStyle.auto(TRANSPARENT, TRANSPARENT) { dark }) }
            val colors = app.design.colors(dark)
            // 채팅 화면의 모양. 사진은 앱이 쓰는 이미지 라이브러리로 그린다
            ChatTheme(dark, colors, app.design.scale, image = { url, modifier -> AsyncImage(url, null, modifier, contentScale = ContentScale.Crop) }) {
                Material(dark, colors) {
                    val session = app.session
                    if (session == null) SignIn(app) else Home(app, session, colors)
                }
            }
        }
    }
}

/** 샘플 앱의 탭과 단추도 같은 색을 쓴다 */
@Composable
private fun Material(dark: Boolean, c: ChatColors, content: @Composable () -> Unit) = MaterialTheme(
    (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.accent, onPrimary = c.onAccent, secondaryContainer = c.accentSoft, onSecondaryContainer = c.accentText, surfaceContainerHighest = c.surface3,
        background = c.canvas, onBackground = c.text, surface = c.canvas, onSurface = c.text, surfaceContainer = c.surface, onSurfaceVariant = c.text2, outline = c.borderStrong, outlineVariant = c.border,
    ),
) { Surface(Modifier.fillMaxSize(), content = content) }

@Composable
private fun SignIn(app: SampleApp) {
    var name by rememberSaveable { mutableStateOf(app.lastName) }
    var server by rememberSaveable { mutableStateOf(app.lastServer) }
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val enter = {
        if (!busy && name.isNotBlank()) {
            busy = true
            error = null
            app.enter(server.trim(), name.trim()) {
                busy = false
                error = it
            }
        }
    }
    // 지난번에 들어왔던 이름이 있으면 바로 들어간다
    LaunchedEffect(Unit) { if (error == null) enter() }
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(24.dp),
        Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(15.dp)).background(Color(0xFF1B74F2)), Alignment.Center) {
            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(96.dp))
        }
        Text(stringResource(R.string.title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.intro), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        OutlinedTextField(
            name, { name = it.take(40) }, Modifier.widthIn(max = 480.dp).fillMaxWidth(), label = { Text(stringResource(R.string.name)) }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { enter() }),
        )
        OutlinedTextField(
            server, { server = it }, Modifier.widthIn(max = 480.dp).fillMaxWidth(), label = { Text(stringResource(R.string.server)) }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { enter() }),
        )
        error?.let { Text(stringResource(R.string.enter_failed, it), color = MaterialTheme.colorScheme.error) }
        Button({ enter() }, Modifier.widthIn(max = 480.dp).fillMaxWidth(), enabled = !busy && name.isNotBlank()) { Text(stringResource(if (busy) R.string.entering else R.string.enter)) }
    }
}

private enum class Tab(val label: Int, val icon: Int) { CHAT(R.string.chat, R.drawable.ic_chat), LIVE(R.string.live, R.drawable.ic_live), FEED(R.string.feed, R.drawable.ic_feed), DESIGN(R.string.design, R.drawable.ic_design) }

@Composable
private fun Home(app: SampleApp, session: Session, colors: ChatColors) {
    var tab by rememberSaveable { mutableStateOf(Tab.CHAT) }
    var channel by rememberSaveable { mutableStateOf<String?>(null) }
    val pages = rememberSaveableStateHolder()
    // 대화를 열었거나 글을 쓰는 동안에는 탭을 감춘다
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val bar = !typing && (tab != Tab.CHAT || channel == null)
    val insets = if (bar) WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal) else WindowInsets.safeDrawing
    Column(Modifier.fillMaxSize().background(colors.canvas)) {
        Box(Modifier.weight(1f)) {
            pages.SaveableStateProvider(tab.name) {
                when (tab) {
                    Tab.CHAT -> ChatMessengerScreen(session.client, onChannelChange = { channel = it }, insets = insets)
                    Tab.LIVE -> LiveScreen(session.client, session.server, colors, insets)
                    Tab.FEED -> ChatFeedScreen(session.client, insets = insets)
                    Tab.DESIGN -> DesignScreen(app.design, session, colors, insets, app::signOut)
                }
            }
        }
        if (bar) {
            val unread = unread(session.client)
            NavigationBar(containerColor = colors.surface) {
                for (t in Tab.entries) {
                    NavigationBarItem(
                        tab == t, { tab = t },
                        {
                            BadgedBox({ if (t == Tab.CHAT && unread > 0) Badge { Text(if (unread > 99) "99+" else "$unread") } }) { Icon(painterResource(t.icon), null, Modifier.size(24.dp)) }
                        },
                        label = { Text(stringResource(t.label)) },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = colors.accentSoft, selectedIconColor = colors.accentText, selectedTextColor = colors.accentText),
                    )
                }
            }
        }
    }
}

/** 안 읽은 글 수 */
@Composable
private fun unread(client: ChatClient): Long {
    var n by remember(client) { mutableStateOf(client.unread.messages) }
    DisposableEffect(client) {
        val l = object : ChatClientListener() {
            override fun onUnreadChanged(unread: ChatUnread) {
                n = unread.messages
            }
        }
        client.addListener(l)
        onDispose { client.removeListener(l) }
    }
    return n
}
