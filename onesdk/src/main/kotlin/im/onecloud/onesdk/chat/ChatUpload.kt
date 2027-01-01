package im.onecloud.onesdk.chat

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/** 올릴 파일. 메모리에 다 올리지 않고 읽으면서 보낸다 */
public class ChatUpload(
    public val name: String,
    /** 예: image/jpeg */
    type: String?,
    /** 바이트 */
    public val size: Long,
    /** 백그라운드 스레드에서 부른다. 다 읽으면 SDK 가 닫는다 */
    internal val open: () -> InputStream,
) {
    public val type: String = type?.takeIf { TYPE.matches(it) } ?: "application/octet-stream"

    public companion object {
        private val TYPE = Regex("[\\w.+-]+/[\\w.+-]+")

        @JvmStatic
        @JvmOverloads
        public fun fromFile(file: File, type: String? = null): ChatUpload =
            ChatUpload(file.name, type, file.length()) { FileInputStream(file) }

        /** 사진 · 문서 선택기가 준 주소에서. 이름과 크기를 읽으므로 백그라운드 스레드에서 부르는 것이 좋다 */
        @JvmStatic
        @Throws(IOException::class)
        public fun fromUri(context: Context, uri: Uri): ChatUpload {
            val resolver = context.applicationContext.contentResolver
            var name = uri.lastPathSegment ?: "file"
            var size = -1L
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    if (!c.isNull(0)) name = c.getString(0)
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
            if (size < 0) size = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            if (size < 0) throw IOException("파일의 크기를 알 수 없습니다: $uri")
            return ChatUpload(name, resolver.getType(uri), size) {
                resolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())
            }
        }
    }
}
