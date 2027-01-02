package im.onecloud.onesdk.chat.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import im.onecloud.onesdk.chat.ChatFile
import im.onecloud.onesdk.chat.ChatLinkPreview

/** 미리 보기 그림의 최대 크기. 이보다 크면 그림 없이 보인다 */
private const val IMAGE_MAX_BYTES = 5L * 1_048_576

/** 글 속 첫 링크의 미리 보기. 누르면 브라우저로 연다 */
@Composable
internal fun LinkCard(p: ChatLinkPreview) {
    if (!isSecureUrl(p.url)) return
    val host = LocalHost.current
    val links = LocalUriHandler.current
    val shape = RoundedCornerShape(scale.radiusMd)
    Column(
        Modifier.padding(top = scale.space2).widthIn(max = 320.dp).fillMaxWidth().clip(shape).background(colors.surface).border(1.dp, colors.border, shape).clickable(role = Role.Button) {
            try {
                links.openUri(p.url)
            } catch (e: IllegalArgumentException) {
                // 주소를 열 앱이 없다
                host.toast = host.text(R.string.onesdk_chat_error)
            }
        },
    ) {
        p.image?.takeIf(::isSecureUrl)?.let { Picture(it) }
        Column(Modifier.padding(scale.space3), Arrangement.spacedBy(2.dp)) {
            Quiet(p.site ?: Uri.parse(p.url).host.orEmpty(), maxLines = 1)
            Text(p.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            p.description?.let { Quiet(it, maxLines = 2, size = scale.textSm, color = colors.text2) }
        }
    }
}

/** 꾸미는 그림이라 읽어 주지 않는다. 받지 못하면 자리도 두지 않는다 */
@Composable
private fun Picture(url: String) {
    val box = Modifier.fillMaxWidth().aspectRatio(1.91f).background(colors.surface2).clearAndSetSemantics { }
    val image = LocalChatImage.current
    if (image != null) return Box(box) { image(url, Modifier.fillMaxSize()) }
    val context = LocalContext.current
    val picture by produceState<Bitmap?>(null, url) { value = photoOf(context, ChatFile(null, url, ""), INLINE_PX, IMAGE_MAX_BYTES) { it.onResult(url, null) } }
    picture?.let { Image(it.asImageBitmap(), null, box, contentScale = ContentScale.Crop) }
}
