package im.onecloud.onesdk.chat.ui

import android.content.res.Resources
import android.text.format.DateFormat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import im.onecloud.onesdk.chat.ChatException
import im.onecloud.onesdk.chat.ChatUser
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ───────── 아이콘 ─────────

/** 24 × 24 선 아이콘. 웹 키트와 같은 그림이다 */
internal enum class Icons(path: String, width: Float = 1.8f) {
    SEND("M5 12h13M12 5l7 7-7 7"),
    ATTACH("M20 11.5 12.2 19a5 5 0 0 1-7-7.1L13 4.4a3.3 3.3 0 0 1 4.7 4.7l-7.6 7.4a1.7 1.7 0 0 1-2.4-2.3l6.8-6.7"),
    SMILE("M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18M8.5 14.2c1.8 2.4 5.2 2.4 7 0M9 9.6v.2M15 9.6v.2"),
    MORE("M5 12h.01M12 12h.01M19 12h.01", 3f),
    CLOSE("M6 6l12 12M18 6 6 18"),
    BACK("M15 5l-7 7 7 7"),
    REPLY("M9 7 4 12l5 5M4.5 12H14a6 6 0 0 1 6 6v1"),
    CHAT("M4 5h16v11H10l-5 4v-4H4z"),
    FILE("M7 3h7l5 5v13H7zM14 3v5h5"),
    PIN("M9 4h6l-1 6 3 3H7l3-3zM12 13v7"),
    HEART("M12 20C6 15.8 3 12.6 3 9a4.6 4.6 0 0 1 9-1.6A4.6 4.6 0 0 1 21 9c0 3.6-3 6.8-9 11"),
    REPOST("M4 12V9a2 2 0 0 1 2-2h13M16 4l3 3-3 3M20 12v3a2 2 0 0 1-2 2H5M8 20l-3-3 3-3"),
    BOOKMARK("M6 4h12v16l-6-4.5L6 20z"),
    BELL("M6 16v-5a6 6 0 0 1 12 0v5l1.5 2h-15zM10 20.5h4"),
    INFO("M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18M12 11v5.5M12 7.6v.1"),
    PLAY("M8 5v14l11-7z"),
    PAUSE("M9 5v14M15 5v14", 2.6f),
    MIC("M12 15a3 3 0 0 0 3-3V6a3 3 0 0 0-6 0v6a3 3 0 0 0 3 3M6 11.5a6 6 0 0 0 12 0M12 17.5V21"),
    POLL("M5 20V11M12 20V4M19 20v-6", 2.4f),
    PLUS("M12 5v14M5 12h14"),
    CHECK("M5 12.5l4.5 4.5L19 7.5", 2.6f),
    ;

    val image: ImageVector by lazy { vector(path, width, null) }

    /** 켜진 모양 */
    val filled: ImageVector by lazy { vector(path, width, SolidColor(Color.Black)) }

    private fun vector(path: String, width: Float, fill: SolidColor?): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f, autoMirror = name == "BACK" || name == "SEND" || name == "REPLY")
            .addPath(addPathNodes(path), fill = fill, fillAlpha = 0.2f, stroke = SolidColor(Color.Black), strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
            .build()
}

// ───────── 화면 틀 · 알림 · 물어보기 ─────────

internal class Ask(
    val title: String,
    val ok: String,
    val danger: Boolean = false,
    /** 넣으면 글을 받는다 */
    val label: String? = null,
    val required: Boolean = false,
    val run: (String) -> Unit,
)

/** 화면 하나의 알림과 물어보는 창 */
@Stable
internal class Host(private val resources: Resources) {
    var toast by mutableStateOf<String?>(null)
    var ask by mutableStateOf<Ask?>(null)

    fun text(id: Int, vararg args: Any): String = resources.getString(id, *args)

    fun error(e: ChatException?): String = errorMessage(e) ?: text(R.string.onesdk_chat_error)

    /** 실패했으면 알린다 */
    fun check(e: ChatException?) {
        if (e != null) toast = error(e)
    }
}

internal val LocalHost = staticCompositionLocalOf<Host> { error("Frame 안에서 쓴다") }

/** 화면 하나의 바탕 */
@Composable
internal fun Frame(modifier: Modifier, insets: WindowInsets, content: @Composable () -> Unit) = Themed {
    val resources = LocalContext.current.resources
    // 언어를 바꾸면 새로 만든다
    val host = remember(LocalConfiguration.current) { Host(resources) }
    CompositionLocalProvider(LocalHost provides host) {
        Box(modifier.fillMaxSize().background(colors.canvas).windowInsetsPadding(insets)) {
            content()
            host.toast?.let { text ->
                LaunchedEffect(text) {
                    delay(4_000)
                    host.toast = null
                }
                Text(
                    text,
                    Modifier.align(Alignment.BottomCenter).padding(scale.space4).clip(RoundedCornerShape(scale.radiusMd)).background(colors.text)
                        .padding(scale.space4, scale.space3).semantics { liveRegion = LiveRegionMode.Polite },
                    color = colors.canvas,
                )
            }
        }
        host.ask?.let { AskDialog(it) { host.ask = null } }
        QuietWhenGone(host)
    }
}

@Composable
private fun AskDialog(ask: Ask, close: () -> Unit) {
    var text by remember(ask) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = close,
        containerColor = colors.surface,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(scale.radiusLg),
        title = { Text(ask.title, fontSize = scale.textLg, fontWeight = FontWeight.SemiBold) },
        text = ask.label?.let { label -> { Field(text, { text = it.take(500) }, label, Modifier.fillMaxWidth(), lines = 4) } },
        confirmButton = {
            Button(ask.ok, primary = !ask.danger, danger = ask.danger, enabled = !ask.required || text.isNotBlank()) {
                close()
                ask.run(text.trim())
            }
        },
        dismissButton = { Button(stringResource(R.string.onesdk_chat_cancel), onClick = close) },
    )
}

@Composable
internal fun Header(title: String, onBack: (() -> Unit)?, sub: String = "", tools: @Composable RowScope.() -> Unit = {}) {
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(end = scale.space2), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) IconButton(Icons.BACK, stringResource(R.string.onesdk_chat_back), onClick = onBack) else Spacer(Modifier.width(scale.space4))
            Column(Modifier.weight(1f).padding(vertical = scale.space2)) {
                Text(title, Modifier.semantics { heading() }, fontSize = scale.textLg, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (sub.isNotEmpty()) Quiet(sub, maxLines = 1)
            }
            tools()
        }
        Line()
    }
}

@Composable
internal fun Line() = HorizontalDivider(thickness = 1.dp, color = colors.border)

/** 불러오는 중 · 빈 목록 · 실패 */
@Composable
internal fun Notice(text: String, modifier: Modifier = Modifier, retry: (() -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(scale.space6).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(scale.space3), Alignment.CenterHorizontally) {
        Quiet(text, align = TextAlign.Center, size = scale.textMd)
        if (retry != null) Button(stringResource(R.string.onesdk_chat_try_again), onClick = retry)
    }
}

/** 연결이 끊겼을 때 위에 보이는 줄 */
@Composable
internal fun Offline() = Text(
    stringResource(R.string.onesdk_chat_offline),
    Modifier.fillMaxWidth().background(colors.surface2).padding(scale.space4, scale.space2).semantics { liveRegion = LiveRegionMode.Polite },
    color = colors.warning, fontSize = scale.textSm, textAlign = TextAlign.Center,
)

// ───────── 단추 · 입력칸 ─────────

/** 손가락으로 누르는 것은 모두 이만큼은 된다 */
internal val Touch = 48.dp

@Composable
internal fun Button(text: String, modifier: Modifier = Modifier, primary: Boolean = false, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val back = if (danger) colors.danger else if (primary) colors.accent else colors.surface
    val front = if (danger) colors.onDanger else if (primary) colors.onAccent else colors.text
    val shape = RoundedCornerShape(scale.radiusMd)
    Box(
        modifier.sizeIn(minWidth = Touch, minHeight = Touch).clickable(enabled, role = Role.Button, onClick = onClick).padding(vertical = 4.dp),
        Alignment.Center,
    ) {
        Box(
            Modifier.heightIn(min = 40.dp).clip(shape).background(if (enabled) back else colors.surface3)
                .border(1.dp, if (enabled && (primary || danger)) back else colors.border, shape).padding(horizontal = scale.space4, vertical = scale.space2),
            Alignment.Center,
        ) { Text(text, color = if (enabled) front else colors.text3, fontWeight = FontWeight.Medium) }
    }
}

@Composable
internal fun IconButton(icon: Icons, label: String, modifier: Modifier = Modifier, tint: Color = colors.text2, enabled: Boolean = true, onClick: () -> Unit) =
    Box(modifier.size(Touch).clip(CircleShape).clickable(enabled, role = Role.Button, onClick = onClick), Alignment.Center) {
        Icon(icon.image, label, Modifier.size(22.dp), if (enabled) tint else colors.text3)
    }

/** 아이콘과 수. 켜고 끄는 것이면 on 을 넣는다 */
@Composable
internal fun CountButton(icon: Icons, label: String, count: Int, on: Boolean? = null, onClick: () -> Unit) {
    val tint = if (on == true) colors.accentText else colors.text3
    Row(
        Modifier.sizeIn(minWidth = Touch, minHeight = Touch).clip(RoundedCornerShape(scale.radiusSm)).clickable(role = Role.Button, onClick = onClick)
            .labelled(if (count > 0) "$label $count" else label, on, onClick).padding(horizontal = scale.space2),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        Icon(if (on == true) icon.filled else icon.image, null, Modifier.size(20.dp), tint)
        if (count > 0) Text(count.toString(), color = tint, fontSize = scale.textSm)
    }
}

private fun Modifier.labelled(label: String, on: Boolean?, press: () -> Unit): Modifier = clearAndSetSemantics {
    contentDescription = label
    role = Role.Button
    if (on != null) selected = on
    onClick {
        press()
        true
    }
}

/** 반응 하나와 누른 사람 수 */
@Composable
internal fun ReactionChip(key: String, count: Int, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(scale.radiusFull)
    Box(Modifier.sizeIn(minWidth = Touch, minHeight = Touch).clip(shape).clickable(enabled, role = Role.Button, onClick = onClick).semantics { selected = on }, Alignment.Center) {
        Text(
            "$key $count",
            Modifier.clip(shape).background(if (on) colors.accentSoft else colors.surface2).border(1.dp, if (on) colors.accentText else colors.border, shape).padding(10.dp, 4.dp),
            fontSize = scale.textSm, color = if (on) colors.accentText else colors.text2,
        )
    }
}

@Composable
internal fun Field(value: String, onValue: (String) -> Unit, hint: String, modifier: Modifier = Modifier, lines: Int = 1, enabled: Boolean = true) {
    val shape = RoundedCornerShape(scale.radiusMd)
    BasicTextField(
        value, onValue,
        modifier.heightIn(min = Touch).clip(shape).background(colors.surface2).border(1.dp, colors.border, shape).semantics { contentDescription = hint },
        enabled = enabled,
        textStyle = TextStyle(color = colors.text, fontSize = scale.textMd, lineHeight = scale.textMd * 1.5f, fontFamily = scale.font),
        singleLine = lines == 1,
        maxLines = lines,
        cursorBrush = SolidColor(colors.accentText),
        decorationBox = { inner ->
            Box(Modifier.padding(scale.space3, 13.dp), Alignment.CenterStart) {
                if (value.isEmpty()) Text(hint, Modifier.clearAndSetSemantics { }, color = colors.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                inner()
            }
        },
    )
}

internal class MenuItem(val label: String, val danger: Boolean = false, val run: () -> Unit)

/** 누르면 열리는 메뉴. emoji 를 넣으면 맨 위에 반응이 있다 */
@Composable
internal fun Menu(open: Boolean, close: () -> Unit, items: List<MenuItem>, emoji: List<String> = emptyList(), onEmoji: (String) -> Unit = {}) {
    val shape = RoundedCornerShape(scale.radiusMd)
    DropdownMenu(open, close, shape = shape, containerColor = colors.surface, tonalElevation = 0.dp, shadowElevation = 0.dp, border = BorderStroke(1.dp, colors.border)) {
        for (line in emoji.chunked(6)) {
            Row(Modifier.padding(horizontal = scale.space1)) {
                for (key in line) {
                    Box(Modifier.size(Touch).clickable(role = Role.Button) { close(); onEmoji(key) }, Alignment.Center) { Text(key, fontSize = scale.textLg * 1.3f) }
                }
            }
        }
        for (item in items) {
            DropdownMenuItem(
                { Text(item.label, color = if (item.danger) colors.danger else colors.text) },
                { close(); item.run() },
                contentPadding = PaddingValues(horizontal = scale.space4),
            )
        }
    }
}

// ───────── 글자 · 사진 ─────────

@Composable
internal fun Quiet(text: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE, align: TextAlign? = null, size: TextUnit = scale.textXs, color: Color = colors.text3) =
    Text(text, modifier, color = color, fontSize = size, lineHeight = size * 1.5f, maxLines = maxLines, overflow = TextOverflow.Ellipsis, textAlign = align)

/** 글은 늘 글자로만 보인다. http(s) 주소만 누를 수 있다 */
@Composable
internal fun Body(text: String, modifier: Modifier = Modifier, color: Color = colors.text) {
    val big = remember(text) { onlyEmoji(text) }
    Text(linked(text, colors.accentText), modifier, color = color, fontSize = if (big) scale.textMd * 2.2f else scale.textMd, lineHeight = if (big) scale.textMd * 3f else scale.textMd * 1.5f)
}

@Composable
private fun linked(text: String, accent: Color): AnnotatedString = remember(text, accent) {
    val style = TextLinkStyles(SpanStyle(color = accent, textDecoration = TextDecoration.Underline))
    buildAnnotatedString {
        append(text)
        for (r in links(text)) addLink(LinkAnnotation.Url(text.substring(r), style), r.first, r.last + 1)
    }
}

/** 번역한 글 */
@Composable
internal fun Translated(text: String) = Body(text, Modifier.padding(top = scale.space1).border(1.dp, colors.border, RoundedCornerShape(scale.radiusSm)).padding(scale.space2), colors.text2)

/** 사진이 없거나 앱이 사진을 그리지 않으면 이름 첫 글자. 옆에 이름이 있으므로 읽어 주지 않는다 */
@Composable
internal fun Avatar(user: ChatUser, size: Dp) {
    val image = LocalChatImage.current
    val url = user.avatarUrl
    val hue = avatarHue(user.id).toFloat()
    Box(Modifier.size(size).clip(CircleShape).background(Color.hsl(hue, 0.6f, 0.89f)).clearAndSetSemantics { }, Alignment.Center) {
        Text(initial(user.name), color = Color.hsl(hue, 0.45f, 0.26f), fontSize = scale.textMd * (size.value / 36f), fontWeight = FontWeight.SemiBold, maxLines = 1)
        // 사진이 늦거나 실패해도 뒤에 첫 글자가 있다
        if (image != null && url != null && url.startsWith("https://")) image(url, Modifier.fillMaxSize())
    }
}

/** 안 읽은 수 */
@Composable
internal fun Badge(n: Long, quiet: Boolean = false, label: String) = Text(
    badge(n),
    Modifier.clip(RoundedCornerShape(scale.radiusFull)).background(if (quiet) colors.surface3 else colors.accent).padding(7.dp, 1.dp).semantics { contentDescription = label },
    color = if (quiet) colors.text2 else colors.onAccent, fontSize = scale.textXs, fontWeight = FontWeight.SemiBold,
)

// ───────── 날짜 ─────────

/** 화면의 언어로 쓴 날짜와 시각 */
internal class Dates(private val host: Host, private val locale: Locale, private val is24: Boolean) {
    private fun format(skeleton: String, ms: Long) = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(Date(ms))

    fun time(ms: Long): String = format(if (is24) "Hmm" else "hmma", ms)

    fun day(ms: Long): String = when (dayKind(ms, System.currentTimeMillis())) {
        DayKind.TODAY -> host.text(R.string.onesdk_chat_today)
        DayKind.YESTERDAY -> host.text(R.string.onesdk_chat_yesterday)
        DayKind.THIS_YEAR -> format("MMMMdEEE", ms)
        DayKind.OLDER -> format("yMMMMdEEE", ms)
    }

    fun time(iso: String): String = millisOf(iso)?.let(::time).orEmpty()

    fun full(iso: String): String = millisOf(iso)?.let { "${day(it)} ${time(it)}" }.orEmpty()

    /** 채널 목록의 시각 — 오늘이면 시각, 아니면 날짜 */
    fun short(iso: String): String = millisOf(iso)?.let { if (dayKind(it, System.currentTimeMillis()) == DayKind.TODAY) time(it) else day(it) }.orEmpty()
}

@Composable
internal fun dates(): Dates {
    val host = LocalHost.current
    val locale = locale()
    val is24 = DateFormat.is24HourFormat(LocalContext.current)
    return remember(host, locale, is24) { Dates(host, locale, is24) }
}

@Suppress("DEPRECATION") // locales 는 Android 7 부터다
@Composable
internal fun locale(): Locale = LocalConfiguration.current.locale ?: Locale.getDefault()

// ───────── SDK 의 값 지켜보기 ─────────

/**
 * SDK 가 알릴 때마다 다시 읽는다. SDK 의 목록은 바뀔 때마다 새로 만들어지므로 그대로 견줄 수 있다.
 * @param attach 리스너를 달고, 떼는 함수를 돌려준다
 */
@Composable
internal fun <T> watched(key: Any, read: () -> T, attach: (changed: () -> Unit) -> () -> Unit): T {
    var value by remember(key) { mutableStateOf(read()) }
    DisposableEffect(key) {
        val detach = attach { value = read() }
        value = read()
        onDispose(detach)
    }
    return value
}
