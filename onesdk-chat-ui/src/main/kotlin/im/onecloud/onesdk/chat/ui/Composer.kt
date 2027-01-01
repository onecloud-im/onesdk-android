package im.onecloud.onesdk.chat.ui

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import im.onecloud.onesdk.chat.ChatCallback
import im.onecloud.onesdk.chat.ChatFile
import im.onecloud.onesdk.chat.ChatMe
import im.onecloud.onesdk.chat.ChatUpload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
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

/** 파일을 고르고 올린다. 파일을 쓰지 않는 앱이면 null */
@Composable
internal fun filePicker(me: ChatMe?, draft: DraftState, max: Int = MAX_FILES, upload: (ChatUpload, ChatCallback<ChatFile>) -> Unit): (() -> Unit)? {
    if (me?.filesEnabled != true || LocalActivityResultRegistryOwner.current == null) return null
    val host = LocalHost.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { picked ->
        for (uri in picked.take(maxOf(0, max - draft.value.files.size))) {
            scope.launch {
                val file = try {
                    withContext(Dispatchers.IO) { ChatUpload.fromUri(context, uri) }
                } catch (e: IOException) {
                    null
                } catch (e: SecurityException) {
                    null
                }
                if (file == null) {
                    host.toast = host.text(R.string.onesdk_chat_error)
                } else if (file.size > me.fileMaxMb * 1_048_576L) {
                    host.toast = host.text(R.string.onesdk_chat_too_big, me.fileMaxMb)
                } else {
                    val id = UUID.randomUUID().toString()
                    draft.value = draft.value.addFile(id, file.name)
                    upload(file) { saved, error ->
                        draft.value = if (saved != null) draft.value.uploaded(id, saved) else draft.value.removeFile(id)
                        host.check(error)
                    }
                }
            }
        }
    }
    return { launcher.launch("*/*") }
}

/** 붙인 파일. 올리는 중이면 흐리다 */
@Composable
internal fun DraftFiles(draft: DraftState) {
    if (draft.value.files.isEmpty()) return
    val shape = RoundedCornerShape(scale.radiusSm)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(scale.space2)) {
        for (f in draft.value.files) {
            Row(Modifier.clip(shape).background(colors.surface2).border(1.dp, colors.border, shape).padding(start = scale.space3), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.widthIn(max = 180.dp)) {
                    Text(f.name, color = if (f.file == null) colors.text3 else colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (f.file == null) Quiet(stringResource(R.string.onesdk_chat_loading))
                }
                IconButton(Icons.CLOSE, "${f.name} ${stringResource(R.string.onesdk_chat_discard)}") { draft.value = draft.value.removeFile(f.id) }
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

/** 붙은 파일. 사진은 앱이 이미지 자리를 넣었을 때만 보이고, 아니면 이름과 크기다 */
@Composable
internal fun FileView(file: ChatFile, load: (ChatCallback<String>) -> Unit) {
    val host = LocalHost.current
    val links = LocalUriHandler.current
    val image = LocalChatImage.current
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
    val name = file.name.ifEmpty { stringResource(R.string.onesdk_chat_file) }
    var photo by remember(file) { mutableStateOf<String?>(null) }
    if (image != null && isPhoto(file)) LaunchedEffect(file) { load { url, _ -> photo = url?.takeIf(::isWebUrl) } }
    val url = photo
    val shape = RoundedCornerShape(scale.radiusMd)
    if (image != null && url != null) {
        image(
            url,
            Modifier.padding(top = scale.space2).widthIn(max = 320.dp).fillMaxWidth().aspectRatio(4f / 3f).clip(shape).background(colors.surface2)
                .clickable(role = Role.Button, onClick = open).semantics { contentDescription = name },
        )
    } else {
        Row(
            Modifier.padding(top = scale.space2).widthIn(max = 320.dp).heightIn(min = Touch).clip(shape).border(1.dp, colors.border, shape)
                .clickable(role = Role.Button, onClick = open).padding(horizontal = scale.space3),
            Arrangement.spacedBy(scale.space2), Alignment.CenterVertically,
        ) {
            Icon(Icons.FILE.image, null, Modifier.size(20.dp), colors.text3)
            Text(name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (file.size != null) Quiet(sizeText(file.size))
        }
    }
}
