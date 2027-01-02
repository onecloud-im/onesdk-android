package im.onecloud.onesdk.chat.ui

import android.graphics.Bitmap
import android.net.Uri
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import im.onecloud.onesdk.chat.ChatFile
import im.onecloud.onesdk.chat.fileExtension
import kotlinx.coroutines.delay
import java.util.Locale

/** 붙은 파일. 사진과 영상은 글 안에 보이고 누르면 앱 안에서 크게 본다. 음성 메시지는 그 자리에서 듣는다. 나머지는 확장자 · 이름 · 크기다 */
@Composable
internal fun FileView(file: ChatFile, load: LoadUrl) {
    // 그리거나 재생할 수 없으면 파일로 보인다
    var broken by remember(file) { mutableStateOf(false) }
    val fail = { broken = true }
    if (!broken && isVoice(file)) return VoiceCard(file, load, fail)
    when (if (broken) FileKind.OTHER else fileKind(file.type)) {
        FileKind.PHOTO -> PhotoCard(file, load, fail)
        FileKind.VIDEO -> VideoCard(file, load, fail)
        FileKind.OTHER -> FileCard(file, load)
    }
}

@Composable
private fun nameOf(file: ChatFile): String = file.name.ifEmpty { stringResource(R.string.onesdk_chat_file) }

@Composable
private fun FileCard(file: ChatFile, load: LoadUrl) {
    val host = LocalHost.current
    val links = LocalUriHandler.current
    val open = {
        load { url, error ->
            host.check(error)
            if (isWebUrl(url)) {
                try {
                    links.openUri(url!!)
                } catch (e: IllegalArgumentException) {
                    // 주소를 열 앱이 없다
                    host.toast = host.text(R.string.onesdk_chat_error)
                }
            }
        }
    }
    val shape = RoundedCornerShape(scale.radiusMd)
    Row(
        Modifier.padding(top = scale.space2).widthIn(max = 320.dp).heightIn(min = Touch).clip(shape).border(1.dp, colors.border, shape)
            .clickable(role = Role.Button, onClick = open).padding(horizontal = scale.space3, vertical = scale.space2),
        Arrangement.spacedBy(scale.space2), Alignment.CenterVertically,
    ) {
        ExtensionMark(fileExtension(file.name))
        Column(Modifier.weight(1f, fill = false)) {
            Text(nameOf(file), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (file.size != null) Quiet(sizeText(file.size))
        }
    }
}

/** 파일의 확장자. 없거나 길면 파일 그림 */
@Composable
internal fun ExtensionMark(extension: String) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(scale.radiusSm)).background(colors.surface3), Alignment.Center) {
        if (extension.length in 1..4) {
            Text(extension.uppercase(Locale.ROOT), color = colors.text2, fontSize = scale.textXs, fontWeight = FontWeight.SemiBold, maxLines = 1)
        } else {
            Icon(Icons.FILE.image, null, Modifier.size(20.dp), colors.text3)
        }
    }
}

/** 영상이라는 표시. 어떤 장면 위에서도 보이게 어두운 바탕을 둔다 */
@Composable
internal fun PlayMark(modifier: Modifier, size: Dp) = Box(modifier.size(size).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)), Alignment.Center) {
    Icon(Icons.PLAY.image, null, Modifier.size(size / 2), Color.White)
}

/** 글 안의 사진과 영상이 함께 쓰는 자리. 그림이 늦어도 글이 움직이지 않게 크기가 늘 같다 */
@Composable
private fun MediaBox(label: String, open: () -> Unit, content: @Composable BoxScope.() -> Unit) = Box(
    Modifier.padding(top = scale.space2).widthIn(max = 320.dp).fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(scale.radiusMd)).background(colors.surface2)
        .clickable(role = Role.Button, onClick = open).semantics { contentDescription = label },
    Alignment.Center, content = content,
)

// ───────── 사진 ─────────

@Composable
private fun PhotoCard(file: ChatFile, load: LoadUrl, fail: () -> Unit) {
    val context = LocalContext.current
    val image = LocalChatImage.current
    var open by rememberSaveable(file) { mutableStateOf(false) }
    var url by remember(file) { mutableStateOf<String?>(null) }
    var picture by remember(file) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(file, image == null) {
        if (image != null) url = urlOf(load) else picture = photoOf(context, file, INLINE_PX, load = load)
        if (url == null && picture == null) fail()
    }
    MediaBox(nameOf(file), { open = true }) {
        val address = url
        val shown = picture
        if (image != null && address != null) {
            image(address, Modifier.fillMaxSize())
        } else if (shown != null) {
            Image(shown.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
    if (open) Viewer(nameOf(file), { open = false }) { Photo(file, load) }
}

/** 크게 보는 사진. 두 손가락이나 두 번 눌러 키운다 */
@Composable
private fun BoxScope.Photo(file: ChatFile, load: LoadUrl) {
    val context = LocalContext.current
    val image = LocalChatImage.current
    val name = nameOf(file)
    var turn by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    var moving by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(turn) {
        val got = photoOf(context, file, FULL_PX, load = load)
        // 움직이는 사진은 앱의 이미지 라이브러리가 그린다
        if (got != null && image != null && file.type.equals("image/gif", ignoreCase = true)) moving = urlOf(load)
        picture = got
        failed = got == null
    }
    val shown = picture
    if (shown == null) {
        Column(Modifier.align(Alignment.Center).padding(scale.space6), Arrangement.spacedBy(scale.space3), Alignment.CenterHorizontally) {
            Text(stringResource(if (failed) R.string.onesdk_chat_error else R.string.onesdk_chat_loading), color = Color.White)
            if (failed) {
                Button(stringResource(R.string.onesdk_chat_try_again)) {
                    failed = false
                    turn++
                }
            }
        }
        return
    }
    var zoom by remember { mutableFloatStateOf(1f) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    fun move(to: Float, by: Offset, size: IntSize) {
        zoom = to.coerceIn(1f, 5f)
        val x = size.width * (zoom - 1) / 2
        val y = size.height * (zoom - 1) / 2
        shift = Offset((shift.x + by.x).coerceIn(-x, x), (shift.y + by.y).coerceIn(-y, y))
    }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) { detectTransformGestures { _, pan, by, _ -> move(zoom * by, pan, size) } }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { move(if (zoom > 1f) 1f else 2.5f, Offset.Zero, size) }) }
            .graphicsLayer {
                scaleX = zoom
                scaleY = zoom
                translationX = shift.x
                translationY = shift.y
            }
            .semantics { contentDescription = name },
        Alignment.Center,
    ) {
        val address = moving
        if (image != null && address != null) {
            // 앱이 사진을 잘라 그려도 다 보이게 사진과 같은 비율의 자리를 준다
            image(address, Modifier.aspectRatio(shown.width.toFloat() / shown.height))
        } else {
            Image(shown.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
    }
}

// ───────── 영상 ─────────

@Composable
private fun VideoCard(file: ChatFile, load: LoadUrl, fail: () -> Unit) {
    val host = LocalHost.current
    var open by rememberSaveable(file) { mutableStateOf(false) }
    val frame by produceState<Bitmap?>(null, file) { value = frameOf(file, load) }
    val shown = frame
    MediaBox("${stringResource(R.string.onesdk_chat_play)} ${nameOf(file)}", { open = true }) {
        if (shown != null) Image(shown.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        PlayMark(Modifier, 56.dp)
    }
    if (open) {
        Viewer(nameOf(file), { open = false }) {
            Player(load) {
                open = false
                host.toast = host.text(R.string.onesdk_chat_unplayable)
                fail()
            }
        }
    }
}

/**
 * 앱 안에서 소리와 함께 재생한다. 사람이 영상을 눌러 열었을 때만 바로 시작하고, 화면을 돌리거나 앱에 돌아왔을 때는 멈춰 있다.
 * @param fail 재생할 수 없을 때
 */
@Composable
private fun BoxScope.Player(load: LoadUrl, fail: () -> Unit) {
    val context = LocalContext.current
    /** 보던 자리 (밀리초) */
    var at by rememberSaveable { mutableIntStateOf(0) }
    var seen by rememberSaveable { mutableStateOf(false) }
    var playing by remember { mutableStateOf(!seen) }
    var ready by remember { mutableStateOf(false) }
    var length by remember { mutableIntStateOf(0) }
    /** 주소를 새로 받은 횟수 */
    var turn by remember { mutableIntStateOf(0) }
    val video = remember { VideoView(context) }

    DisposableEffect(video) {
        video.setOnPreparedListener {
            ready = true
            length = maxOf(0, video.duration)
            if (at > 0) video.seekTo(at)
            if (playing) video.start()
        }
        video.setOnCompletionListener {
            playing = false
            at = 0
        }
        video.setOnErrorListener { _, _, _ ->
            ready = false
            // 주소가 끝났을 수 있으므로 한 번은 새로 받아 보던 자리부터 잇는다
            if (turn == 0) turn = 1 else fail()
            true
        }
        // 앱이 뒤로 가면 화면이 사라진다. 돌아왔을 때 저절로 재생하지 않는다
        val gone = object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = Unit
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                playing = false
                ready = false
            }
        }
        video.holder.addCallback(gone)
        onDispose {
            video.holder.removeCallback(gone)
            video.stopPlayback()
        }
    }
    LaunchedEffect(turn) {
        seen = true
        val url = urlOf(load)
        if (url != null) video.setVideoURI(Uri.parse(url)) else fail()
    }
    LaunchedEffect(playing, ready) {
        while (playing && ready) {
            if (video.isPlaying) at = video.currentPosition
            delay(250)
        }
    }

    // VideoView 는 비율에 맞춰 스스로 작아지므로 가운데에 둔다
    AndroidView({ FrameLayout(it).apply { addView(video, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER)) } }, Modifier.fillMaxSize())
    if (!ready) Text(stringResource(R.string.onesdk_chat_loading), Modifier.align(Alignment.Center), color = Color.White)

    var drag by remember { mutableStateOf<Float?>(null) }
    val now = drag?.toInt() ?: at
    val position = stringResource(R.string.onesdk_chat_position)
    Row(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Shade)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).padding(horizontal = scale.space2),
        Arrangement.spacedBy(scale.space2), Alignment.CenterVertically,
    ) {
        IconButton(if (playing) Icons.PAUSE else Icons.PLAY, stringResource(if (playing) R.string.onesdk_chat_pause else R.string.onesdk_chat_play), tint = Color.White) {
            playing = !playing
            // 준비되지 않았으면 준비된 뒤에 시작한다
            if (ready) if (playing) video.start() else video.pause()
        }
        Text(clockText(now), color = Color.White, fontSize = scale.textSm)
        Slider(
            value = now.toFloat().coerceIn(0f, maxOf(1, length).toFloat()),
            onValueChange = { drag = it },
            modifier = Modifier.weight(1f).semantics {
                contentDescription = position
                stateDescription = clockText(now)
            },
            enabled = ready && length > 0,
            onValueChangeFinished = {
                drag?.let {
                    at = it.toInt()
                    video.seekTo(at)
                }
                drag = null
            },
            valueRange = 0f..maxOf(1, length).toFloat(),
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.3f)),
        )
        Text(clockText(length), color = Color.White, fontSize = scale.textSm)
    }
}

// ───────── 크게 보는 창 ─────────

private val Shade = Color.Black.copy(alpha = 0.5f)

/** 화면을 다 덮는 창. 사진과 영상이 잘 보이게 밝은 화면에서도 어둡다 */
@Composable
private fun Viewer(name: String, close: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    // 보는 동안 새 글이 와서 목록이 밀려도 닫히지 않게 이 줄을 붙들어 둔다
    val row = LocalPinnableContainer.current
    DisposableEffect(row) {
        val pin = row?.pin()
        onDispose { pin?.release() }
    }
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            content()
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Shade)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(start = scale.space4),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(name, Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(Icons.CLOSE, stringResource(R.string.onesdk_chat_close), tint = Color.White, onClick = close)
            }
        }
    }
}
