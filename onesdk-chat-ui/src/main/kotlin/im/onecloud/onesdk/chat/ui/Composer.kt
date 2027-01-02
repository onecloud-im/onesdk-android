package im.onecloud.onesdk.chat.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.webkit.MimeTypeMap
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import im.onecloud.onesdk.chat.ChatCallback
import im.onecloud.onesdk.chat.ChatFile
import im.onecloud.onesdk.chat.ChatFileLimits
import im.onecloud.onesdk.chat.ChatFileProblem
import im.onecloud.onesdk.chat.ChatMe
import im.onecloud.onesdk.chat.ChatUpload
import im.onecloud.onesdk.chat.fileExtension
import im.onecloud.onesdk.chat.fileProblem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/** 쓰고 있는 글. 화면을 돌려도 글자는 남는다 */
@Stable
internal class DraftState(first: Draft = Draft()) {
    var value by mutableStateOf(first)
}

private val DraftSaver = Saver<DraftState, List<String>>(
    save = { s -> s.value.let { listOf(if (it.editing != null) it.kept else it.text, it.id) } },
    restore = { DraftState(Draft(text = it[0], id = it[1])) },
)

@Composable
internal fun rememberDraft(key: String): DraftState = rememberSaveable(key, saver = DraftSaver) { DraftState() }

private typealias Upload = (ChatUpload, onProgress: (Double) -> Unit, ChatCallback<ChatFile>) -> Unit

/** 고르는 창. 받을 수 있는 형식을 알면 그것만 보인다 */
private class PickFiles(private val types: List<String>) : ActivityResultContracts.GetMultipleContents() {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).apply { if (types.isNotEmpty()) putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray()) }
}

/** 빼 버린 파일은 그만 읽어서 올리기를 멈춘다 */
private class Stoppable(input: InputStream, private val wanted: () -> Boolean) : FilterInputStream(input) {
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (!wanted()) throw IOException("파일을 뺐습니다")
        return super.read(b, off, len)
    }
}

/**
 * 파일을 고르고, 보낼 수 있는지 본 뒤 올린다. 파일을 쓰지 않는 앱이면 null
 * @param bypass 확장자와 형식을 보지 않는 사람인가
 */
@Composable
internal fun filePicker(me: ChatMe?, draft: DraftState, max: Int = MAX_FILES, bypass: Boolean = false, upload: Upload): (() -> Unit)? {
    if (me?.filesEnabled != true || LocalActivityResultRegistryOwner.current == null) return null
    val host = LocalHost.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val limits = if (bypass) ChatFileLimits(me.fileMaxMb) else me.fileLimits
    val contract = remember(limits) { PickFiles(pickTypes(limits) { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }) }
    val launcher = rememberLauncherForActivityResult(contract) { picked ->
        for (uri in picked.take(maxOf(0, max - draft.value.files.size))) {
            scope.launch {
                val id = UUID.randomUUID().toString()
                val file = try {
                    withContext(Dispatchers.IO) { ChatUpload.fromUri(context, uri) }
                } catch (e: IOException) {
                    null
                } catch (e: SecurityException) {
                    null
                }
                if (file == null) {
                    host.toast = host.text(R.string.onesdk_chat_error)
                    return@launch
                }
                val problem = fileProblem(file.name, file.type, file.size, limits)
                if (problem != null) {
                    host.toast = host.problem(problem, file.name, limits)
                    return@launch
                }
                draft.value = draft.value.addFile(id, file.name, file.type, file.size, uri.toString())
                val resolver = context.applicationContext.contentResolver
                val sending = ChatUpload(file.name, file.type, file.size) {
                    Stoppable(resolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())) { draft.value.hasFile(id) }
                }
                upload(sending, { draft.value = draft.value.progress(id, it) }) { saved, error ->
                    // 올리는 동안 뺐으면 알릴 것이 없다
                    if (draft.value.hasFile(id)) {
                        draft.value = if (saved != null) draft.value.uploaded(id, saved) else draft.value.removeFile(id)
                        host.check(error)
                    }
                }
            }
        }
    }
    return { launcher.launch("*/*") }
}

private fun Host.problem(problem: ChatFileProblem, name: String, limits: ChatFileLimits): String {
    val extension = fileExtension(name)
    return when {
        problem == ChatFileProblem.TOO_LARGE -> text(R.string.onesdk_chat_too_big, limits.maxMb)
        problem == ChatFileProblem.EXTENSION && extension.isNotEmpty() -> text(R.string.onesdk_chat_bad_extension, ".${extension.take(12)}")
        else -> text(R.string.onesdk_chat_bad_type)
    }
}

/** 보내기 전에 보는 파일. 사진과 영상은 그림으로, 나머지는 확장자 · 이름 · 크기로 보인다 */
@Composable
internal fun DraftFiles(draft: DraftState) {
    if (draft.value.files.isEmpty()) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(scale.space2)) {
        for (f in draft.value.files) key(f.id) { DraftTile(f) { draft.value = draft.value.removeFile(f.id) } }
    }
}

private val Tile = 88.dp

@Composable
private fun DraftTile(f: DraftFile, remove: () -> Unit) {
    val shape = RoundedCornerShape(scale.radiusSm)
    val context = LocalContext.current
    val picture by produceState<Bitmap?>(null, f.source) { value = f.source?.let { draftPicture(context, it, f.type) } }
    val extension = fileExtension(f.name)
    val sending = if (f.file == null) stringResource(R.string.onesdk_chat_uploading, f.percent) else null
    val about = listOf(f.name, sizeText(f.size)).filter { it.isNotEmpty() }.joinToString(", ")
    val shown = picture
    Box(Modifier.height(Tile).clip(shape).background(colors.surface2).border(1.dp, colors.border, shape)) {
        Box(Modifier.clearAndSetSemantics {
            contentDescription = about
            if (sending != null) stateDescription = sending
        }) {
            if (shown != null) {
                Image(shown.asImageBitmap(), null, Modifier.size(Tile), contentScale = ContentScale.Crop)
                if (f.type?.startsWith("video/") == true) PlayMark(Modifier.align(Alignment.Center), 32.dp)
            } else {
                Row(Modifier.height(Tile).padding(start = scale.space3, end = Touch), Arrangement.spacedBy(scale.space2), Alignment.CenterVertically) {
                    ExtensionMark(extension)
                    Column(Modifier.widthIn(max = 160.dp)) {
                        Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Quiet(sending ?: sizeText(f.size), maxLines = 1)
                    }
                }
            }
        }
        if (sending != null) {
            Box(Modifier.align(Alignment.BottomStart).matchParentSize(), Alignment.BottomStart) {
                Box(Modifier.fillMaxWidth().height(4.dp).background(colors.surface3))
                Box(Modifier.fillMaxWidth(f.percent / 100f).height(4.dp).background(colors.accent))
            }
        }
        // 그림 위에서도 보이게 바탕을 둔다. 누르는 자리는 보이는 것보다 넓다
        Box(
            Modifier.align(Alignment.TopEnd).size(Touch).clickable(role = Role.Button, onClick = remove),
            Alignment.Center,
        ) {
            Box(Modifier.size(24.dp).clip(CircleShape).background(colors.surface).border(1.dp, colors.border, CircleShape), Alignment.Center) {
                Icon(Icons.CLOSE.image, "${f.name} ${stringResource(R.string.onesdk_chat_discard)}", Modifier.size(14.dp), colors.text)
            }
        }
    }
}

/** 글과 댓글을 쓰는 칸 */
@Composable
internal fun Write(
    draft: DraftState,
    hint: String,
    ok: String,
    max: Int,
    modifier: Modifier = Modifier,
    attach: (() -> Unit)? = null,
    cancel: (() -> Unit)? = null,
    submit: (Draft, done: (sent: Boolean) -> Unit) -> Unit,
) {
    var busy by remember(draft) { mutableStateOf(false) }
    Column(modifier, Arrangement.spacedBy(scale.space2)) {
        Field(draft.value.text, { draft.value = draft.value.copy(text = if (max > 0) it.take(max) else it) }, hint, Modifier.fillMaxWidth(), lines = 8, enabled = !busy)
        DraftFiles(draft)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(scale.space2)) {
            if (attach != null) IconButton(Icons.ATTACH, stringResource(R.string.onesdk_chat_attach), enabled = !busy, onClick = attach)
            Spacer(Modifier.weight(1f))
            if (cancel != null) Button(stringResource(R.string.onesdk_chat_cancel), onClick = cancel)
            Button(ok, primary = true, enabled = !busy && draft.value.canSubmit(max)) {
                busy = true
                submit(draft.value) { sent ->
                    busy = false
                    if (sent) draft.value = Draft()
                }
            }
        }
    }
}
