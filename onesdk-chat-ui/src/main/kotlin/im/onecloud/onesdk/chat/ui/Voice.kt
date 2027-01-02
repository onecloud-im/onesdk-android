package im.onecloud.onesdk.chat.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import im.onecloud.onesdk.chat.ChatChannel
import im.onecloud.onesdk.chat.ChatException
import im.onecloud.onesdk.chat.ChatFile
import im.onecloud.onesdk.chat.ChatMe
import im.onecloud.onesdk.chat.ChatPermission
import im.onecloud.onesdk.chat.ChatSendOptions
import im.onecloud.onesdk.chat.ChatUpload
import kotlinx.coroutines.delay
import java.io.File
import java.io.FileInputStream
import java.io.IOException

private const val TICK_MS = 100L

/** 이보다 짧으면 잘못 누른 것으로 보고 보내지 않는다 */
private const val SHORTEST_MS = 500

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/** 화면을 돌리는 중인가. 그러면 녹음과 재생을 멈추지 않는다 */
private fun Context.turning(): Boolean = activity()?.isChangingConfigurations == true

@Suppress("DEPRECATION") // 새 방식은 Android 8 부터다
private class Focus(context: Context, private val lost: () -> Unit) {
    private val audio = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val listener = AudioManager.OnAudioFocusChangeListener { if (it < 0 && it != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) lost() }

    fun take() {
        audio.requestAudioFocus(listener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
    }

    fun give() {
        audio.abandonAudioFocus(listener)
    }
}

// ───────── 녹음 ─────────

/** 녹음 하나. 앱의 임시 폴더에 쓰고, 보내거나 버리면 지운다 */
@Stable
internal class Recording(context: Context) {
    private val app = context.applicationContext
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var from = 0L
    private val focus = Focus(app) { stop() }
    private val levels = ArrayList<Float>()

    /** 최근 소리 크기 */
    val bars = mutableStateListOf<Float>()
    var length by mutableIntStateOf(0)
        private set
    var running by mutableStateOf(false)
        private set
    var sending by mutableStateOf(false)
        private set

    /** 사람이 버렸다. 올리는 중이었으면 보내지 않는다 */
    private var dropped = false

    /** 보내는 중에 화면을 떠났다. 실패해도 다시 보낼 사람이 없다 */
    private var left = false

    val ready: Boolean get() = !sending && length >= SHORTEST_MS

    /** 마이크를 쓸 수 없으면 false */
    fun start(): Boolean {
        VoicePlayer.pause()
        @Suppress("DEPRECATION")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(app) else MediaRecorder()
        recorder = r
        try {
            val to = File.createTempFile("onesdk-voice", ".m4a", app.cacheDir)
            file = to
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(44_100)
            r.setAudioEncodingBitRate(48_000)
            r.setMaxDuration(VOICE_MAX_MS)
            r.setOutputFile(to.path)
            r.setOnInfoListener { _, what, _ -> if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) stop() }
            r.setOnErrorListener { _, _, _ -> stop() }
            r.prepare()
            focus.take()
            r.start()
        } catch (e: IOException) {
            discard()
            return false
        } catch (e: RuntimeException) {
            // 다른 앱이 마이크를 쓰고 있거나 권한이 없다
            discard()
            return false
        }
        from = SystemClock.elapsedRealtime()
        running = true
        return true
    }

    /** 녹음하는 동안 [TICK_MS] 마다 부른다 */
    fun tick() {
        val r = recorder ?: return
        length = (SystemClock.elapsedRealtime() - from).toInt().coerceAtMost(VOICE_MAX_MS)
        val level = try {
            r.maxAmplitude / 32_767f
        } catch (e: RuntimeException) {
            0f
        }
        levels.add(level)
        bars.add(level)
        if (bars.size > 60) bars.removeAt(0)
        if (length >= VOICE_MAX_MS) stop()
    }

    /** 여기까지만 녹음한다. 보내거나 버릴 수 있다 */
    fun stop() {
        val r = recorder ?: return
        recorder = null
        if (running) {
            length = (SystemClock.elapsedRealtime() - from).toInt().coerceAtMost(VOICE_MAX_MS)
            try {
                r.stop()
            } catch (e: RuntimeException) {
                // 소리가 하나도 담기지 않았다
                length = 0
            }
        }
        running = false
        r.release()
        focus.give()
    }

    fun discard() {
        dropped = true
        stop()
        file?.delete()
        file = null
    }

    /** 화면을 떠난다. 보내는 중이면 마저 보낸다 */
    fun leave() {
        if (sending) left = true else discard()
    }

    /** 올리고 보낸다. 올리지 못하면 녹음은 그대로 두어 다시 보낼 수 있다 */
    fun send(channel: ChatChannel, name: String, replyTo: Long?, done: (ChatException?) -> Unit) {
        stop()
        val source = file
        if (source == null || !ready) return
        sending = true
        channel.upload(ChatUpload(voiceName(name), VOICE_TYPE, source.length()) { FileInputStream(source) }) { saved, error ->
            sending = false
            if (dropped) return@upload
            if (saved != null) {
                // 여기서부터는 글과 같다. 실패하면 글 아래에서 다시 보낸다
                channel.send("", ChatSendOptions(replyTo = replyTo, files = listOf(saved.copy(durationMs = maxOf(1, length).toLong(), waveform = waveformOf(levels)))))
                discard()
            } else if (left) {
                discard()
            }
            done(error)
        }
    }

    companion object {
        /** 화면을 돌리는 동안 맡아 두는 녹음 */
        private val kept = HashMap<String, Recording>()

        fun take(key: String): Recording? = kept.remove(key)

        fun keep(key: String, r: Recording) {
            kept.put(key, r)?.leave()
        }
    }
}

/** 앱이 매니페스트에 마이크 권한을 적었는가. 적지 않은 앱에는 녹음 단추를 두지 않는다 */
private fun declaresMic(context: Context): Boolean = try {
    @Suppress("DEPRECATION")
    context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().contains(Manifest.permission.RECORD_AUDIO) &&
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
} catch (e: PackageManager.NameNotFoundException) {
    false
}

/** 입력창의 녹음 */
@Stable
internal class VoiceInput(val recording: Recording?, /** 녹음할 수 없는 앱이나 채널이면 null */ val start: (() -> Unit)?, val close: () -> Unit)

/** @param key 대화나 답글마다 다른 값 */
@Composable
internal fun voiceInput(key: String, me: ChatMe?, channel: ChatChannel): VoiceInput {
    val context = LocalContext.current
    val host = LocalHost.current
    val owner = LocalLifecycleOwner.current
    var now by remember(key) { mutableStateOf(Recording.take(key)) }
    DisposableEffect(key, owner) {
        // 앱이 뒤로 가면 거기까지만 녹음한다
        val watch = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP && !context.turning()) now?.stop() }
        owner.lifecycle.addObserver(watch)
        onDispose {
            owner.lifecycle.removeObserver(watch)
            now?.let { if (context.turning()) Recording.keep(key, it) else it.leave() }
        }
    }
    val close = {
        now?.discard()
        now = null
    }
    val declared = remember(context) { declaresMic(context) }
    if (!declared || LocalActivityResultRegistryOwner.current == null) return VoiceInput(null, null, close)
    val begin = {
        val r = Recording(context)
        if (r.start()) now = r else host.toast = host.text(R.string.onesdk_chat_no_mic)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) begin() else host.toast = host.text(R.string.onesdk_chat_no_mic) }
    val allowed = channel.can(ChatPermission.FILE_SEND) && voiceAllowed(me, channel.can(ChatPermission.LIMITS_BYPASS))
    val start = {
        if (now == null) {
            if (context.checkPermission(Manifest.permission.RECORD_AUDIO, android.os.Process.myPid(), android.os.Process.myUid()) == PackageManager.PERMISSION_GRANTED) begin() else launcher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    return VoiceInput(now, start.takeIf { allowed }, close)
}

/** 녹음하는 동안 입력창 자리에 보이는 막대 */
@Composable
internal fun RecordBar(r: Recording, close: () -> Unit, send: () -> Unit) {
    BackHandler(onBack = close)
    LaunchedEffect(r, r.running) {
        while (r.running) {
            r.tick()
            delay(TICK_MS)
        }
    }
    val label = stringResource(if (r.running) R.string.onesdk_chat_recording else R.string.onesdk_chat_voice)
    val shape = RoundedCornerShape(scale.radiusMd)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(scale.space1), Alignment.CenterVertically) {
        IconButton(Icons.CLOSE, stringResource(R.string.onesdk_chat_cancel), onClick = close)
        Row(
            Modifier.weight(1f).heightIn(min = Touch).clip(shape).background(colors.surface2).border(1.dp, colors.border, shape).padding(horizontal = scale.space3)
                .clearAndSetSemantics { contentDescription = "$label, ${clockText(r.length)}" },
            Arrangement.spacedBy(scale.space2), Alignment.CenterVertically,
        ) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(if (r.running) colors.danger else colors.text3))
            Text(clockText(r.length), fontSize = scale.textSm)
            val tint = colors.accentText
            val bars = r.bars.toList()
            Canvas(Modifier.weight(1f).height(28.dp)) {
                val step = 5.dp.toPx()
                // 새 소리가 오른쪽에 온다
                bars.takeLast((size.width / step).toInt()).asReversed().forEachIndexed { i, level ->
                    bar(size.width - (i + 1) * step, 3.dp.toPx(), 0.1f + minOf(1f, level * 3) * 0.9f, tint)
                }
            }
        }
        IconButton(Icons.SEND, stringResource(R.string.onesdk_chat_send), tint = colors.accentText, enabled = r.ready, onClick = send)
    }
}

private fun DrawScope.bar(x: Float, width: Float, part: Float, color: Color) {
    val height = maxOf(width, size.height * part)
    drawRoundRect(color, Offset(x, (size.height - height) / 2), Size(width, height), CornerRadius(width / 2))
}

// ───────── 재생 ─────────

/** 음성 메시지를 트는 것. 한 번에 하나만 들리고, 줄이 화면 밖으로 밀려나도 이어진다 */
@Stable
internal object VoicePlayer {
    private var player: MediaPlayer? = null
    private var focus: Focus? = null
    private var host: Host? = null
    private var ready = false

    /** 지금 튼 것 */
    private var now by mutableStateOf<String?>(null)
    private var playing by mutableStateOf(false)
    private val positions = mutableStateMapOf<String, Int>()

    fun isPlaying(key: String): Boolean = playing && now == key

    fun at(key: String): Int = positions[key] ?: 0

    /** @param fail 이 기기가 재생하지 못하는 파일이다 */
    fun toggle(key: String, host: Host, context: Context, load: LoadUrl, fail: () -> Unit) {
        if (isPlaying(key)) return pause()
        if (now == key && player != null) {
            playing = true
            focus?.take()
            if (ready) player?.start()
            return
        }
        release()
        val p = MediaPlayer()
        player = p
        now = key
        playing = true
        this.host = host
        focus = Focus(context, ::pause).also { it.take() }
        fun broken(text: String?) {
            if (player !== p) return
            release()
            if (text != null) host.toast = text else fail()
        }
        p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        p.setOnPreparedListener {
            if (player !== p) return@setOnPreparedListener
            ready = true
            at(key).takeIf { it > 0 }?.let(p::seekTo)
            if (playing) p.start()
        }
        p.setOnCompletionListener {
            playing = false
            positions[key] = 0
            focus?.give()
        }
        p.setOnErrorListener { _, _, extra ->
            // 형식 문제가 분명할 때만 파일로 보인다. 서버에 닿지 못한 오류는 기기마다 번호가 달라, 나머지는 다시 누를 수 있게 둔다
            broken(if (extra == MediaPlayer.MEDIA_ERROR_UNSUPPORTED || extra == MediaPlayer.MEDIA_ERROR_MALFORMED) null else host.text(R.string.onesdk_chat_voice_failed))
            true
        }
        load { url, error ->
            if (player !== p) return@load
            if (!isWebUrl(url)) return@load broken(host.error(error))
            try {
                p.setDataSource(url)
                p.prepareAsync()
            } catch (e: IOException) {
                broken(host.text(R.string.onesdk_chat_voice_failed))
            } catch (e: RuntimeException) {
                broken(null)
            }
        }
    }

    fun pause() {
        if (!playing) return
        tick()
        playing = false
        if (ready) player?.pause()
        focus?.give()
    }

    fun seek(key: String, to: Int) {
        positions[key] = to
        if (now == key && ready) player?.seekTo(to)
    }

    /** 재생하는 동안 자리를 읽는다 */
    fun tick() {
        val key = now ?: return
        val p = player ?: return
        if (ready && p.isPlaying) positions[key] = p.currentPosition
    }

    private fun release() {
        tick()
        player?.release()
        player = null
        ready = false
        now = null
        playing = false
        focus?.give()
        focus = null
        host = null
    }

    /** 튼 화면이 사라졌다 */
    fun left(from: Host) {
        if (host !== from) return
        release()
        positions.clear()
    }
}

/** 앱이 뒤로 가거나 화면을 떠나면 음성 메시지를 멈춘다 */
@Composable
internal fun QuietWhenGone(host: Host) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, host) {
        val watch = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) VoicePlayer.pause() }
        owner.lifecycle.addObserver(watch)
        onDispose {
            owner.lifecycle.removeObserver(watch)
            VoicePlayer.left(host)
        }
    }
}

/** 음성 메시지 하나 — 재생 단추 · 소리 모양 · 시간 */
@Composable
internal fun VoiceCard(file: ChatFile, load: LoadUrl, fail: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val key = file.key ?: file.url.orEmpty()
    val total = (file.durationMs ?: 0L).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
    val playing = VoicePlayer.isPlaying(key)
    LaunchedEffect(playing) {
        while (playing) {
            VoicePlayer.tick()
            delay(TICK_MS)
        }
    }
    var drag by remember(key) { mutableStateOf<Float?>(null) }
    val at = drag?.let { (it * total).toInt() } ?: VoicePlayer.at(key).coerceIn(0, total)
    val shape = RoundedCornerShape(scale.radiusMd)
    val name = "${stringResource(R.string.onesdk_chat_voice)}, ${clockText(total)}"
    val position = stringResource(R.string.onesdk_chat_position)
    val press = stringResource(if (playing) R.string.onesdk_chat_pause else R.string.onesdk_chat_play)
    Row(
        Modifier.padding(top = scale.space2).widthIn(max = 320.dp).fillMaxWidth().clip(shape).background(colors.surface2).border(1.dp, colors.border, shape).padding(end = scale.space3),
        Arrangement.spacedBy(scale.space2), Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(56.dp).clickable(role = Role.Button) { VoicePlayer.toggle(key, host, context, load, fail) }.semantics { contentDescription = "$press, $name" },
            Alignment.Center,
        ) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(colors.accent), Alignment.Center) { Icon((if (playing) Icons.PAUSE else Icons.PLAY).image, null, Modifier.size(18.dp), colors.onAccent) }
        }
        val shown = file.waveform.ifEmpty { List(VOICE_BARS) { 30 } }
        val on = colors.accentText
        val off = colors.borderStrong
        Canvas(
            Modifier.weight(1f).height(Touch)
                .pointerInput(key, total) { detectTapGestures { VoicePlayer.seek(key, ((it.x / size.width).coerceIn(0f, 1f) * total).toInt()) } }
                .pointerInput(key, total) {
                    detectHorizontalDragGestures(
                        onDragStart = { drag = (it.x / size.width).coerceIn(0f, 1f) },
                        onDragEnd = {
                            drag?.let { VoicePlayer.seek(key, (it * total).toInt()) }
                            drag = null
                        },
                        onDragCancel = { drag = null },
                    ) { change, _ -> drag = (change.position.x / size.width).coerceIn(0f, 1f) }
                }
                .semantics {
                    contentDescription = position
                    stateDescription = "${clockText(at)} / ${clockText(total)}"
                    progressBarRangeInfo = ProgressBarRangeInfo(at.toFloat(), 0f..total.toFloat())
                    setProgress { to ->
                        VoicePlayer.seek(key, to.toInt().coerceIn(0, total))
                        true
                    }
                },
        ) {
            val step = size.width / shown.size
            val width = (step * 0.6f).coerceIn(1f, 3.dp.toPx())
            shown.forEachIndexed { i, n -> bar(i * step, width, n.coerceIn(8, 100) / 100f * 0.7f, if (at > 0 && i.toFloat() / shown.size < at.toFloat() / total) on else off) }
        }
        Quiet(clockText(if (at > 0) at else total), Modifier.clearAndSetSemantics { }, color = colors.text2)
    }
}
