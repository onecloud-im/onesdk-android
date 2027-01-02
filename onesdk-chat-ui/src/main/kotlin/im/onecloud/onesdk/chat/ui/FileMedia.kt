package im.onecloud.onesdk.chat.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import im.onecloud.onesdk.chat.ChatCallback
import im.onecloud.onesdk.chat.ChatFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume

// 사진과 영상의 첫 장면을 읽는다. 모두 메인 스레드 밖에서 하고, 읽지 못하면 null 이다.

/** 글 안에 보이는 그림의 긴 쪽 */
internal const val INLINE_PX = 960

/** 크게 볼 때의 긴 쪽 */
internal const val FULL_PX = 2048
private const val DRAFT_PX = 320

/** 직접 그리는 사진의 최대 크기. 이보다 크면 파일로 보인다 */
private const val PHOTO_MAX_BYTES = 50L * 1_048_576

/** 목록을 오르내릴 때 다시 받지 않게 둔다 (KB) */
private val pictures = object : LruCache<String, Bitmap>(minOf(24_576L, Runtime.getRuntime().maxMemory() / 1024 / 12).toInt()) {
    override fun sizeOf(key: String, value: Bitmap): Int = maxOf(1, value.byteCount / 1024)
}

/** 영상은 읽는 데 오래 걸려서 한꺼번에 많이 읽지 않는다 */
private val videos = Semaphore(2)

internal typealias LoadUrl = (ChatCallback<String>) -> Unit

/** 볼 수 있는 주소. 받지 못했으면 null */
internal suspend fun urlOf(load: LoadUrl): String? = suspendCancellableCoroutine { c ->
    load { url, _ -> if (c.isActive) c.resume(url?.takeIf(::isWebUrl)) }
}

private fun keyOf(file: ChatFile, max: Int) = "${file.key ?: file.url}#$max"

/** 보내기 전의 사진이나 영상의 첫 장면 */
internal suspend fun draftPicture(context: Context, source: String, type: String?): Bitmap? = withContext(Dispatchers.IO) {
    val uri = Uri.parse(source)
    when {
        type?.startsWith("image/") == true -> runCatching { decode(context, uri, DRAFT_PX) }.getOrNull()
        type?.startsWith("video/") == true -> videos.withPermit { firstFrame(DRAFT_PX) { setDataSource(context, uri) } }
        else -> null
    }
}

/** 받은 사진. 주소가 끝났을 수 있으므로 한 번 더 받아 본다 */
internal suspend fun photoOf(context: Context, file: ChatFile, max: Int, limit: Long = PHOTO_MAX_BYTES, load: LoadUrl): Bitmap? {
    val key = keyOf(file, max)
    pictures.get(key)?.let { return it }
    repeat(2) {
        val url = urlOf(load) ?: return null
        val picture = withContext(Dispatchers.IO) { runCatching { download(context, url, max, limit) }.getOrNull() }
        if (picture != null) {
            pictures.put(key, picture)
            return picture
        }
    }
    return null
}

/** 받은 영상의 첫 장면. 다 받지 않고 앞부분만 읽는다 */
internal suspend fun frameOf(file: ChatFile, load: LoadUrl): Bitmap? {
    val key = keyOf(file, INLINE_PX)
    pictures.get(key)?.let { return it }
    return videos.withPermit {
        val url = urlOf(load) ?: return@withPermit null
        withContext(Dispatchers.IO) { firstFrame(INLINE_PX) { setDataSource(url, emptyMap()) } }?.also { pictures.put(key, it) }
    }
}

/** 메모리에 다 올리지 않게 파일로 받은 뒤 줄여서 읽는다 */
private fun download(context: Context, url: String, max: Int, limit: Long): Bitmap? {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 10_000
    c.readTimeout = 30_000
    val saved = File.createTempFile("onesdk-chat", null, context.cacheDir)
    try {
        if (c.responseCode !in 200..299) return null
        c.inputStream.use { input ->
            saved.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > limit) throw IOException("사진이 너무 큽니다")
                    out.write(buf, 0, n)
                }
            }
        }
        return decode(context, Uri.fromFile(saved), max)
    } finally {
        saved.delete()
        c.disconnect()
    }
}

private fun decode(context: Context, uri: Uri, max: Int): Bitmap? {
    val resolver = context.contentResolver
    if (Build.VERSION.SDK_INT >= 28) {
        // 찍은 방향대로 돌려 준다
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { d, info, _ -> d.setTargetSampleSize(sampleOf(info.size.width, info.size.height, max)) }
    }
    val o = BitmapFactory.Options()
    o.inJustDecodeBounds = true
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
    o.inJustDecodeBounds = false
    o.inSampleSize = sampleOf(o.outWidth, o.outHeight, max)
    return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
}

private fun firstFrame(max: Int, open: MediaMetadataRetriever.() -> Unit): Bitmap? {
    val r = MediaMetadataRetriever()
    return try {
        r.open()
        if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, max, max) else r.getFrameAtTime(0)
    } catch (e: Exception) {
        // 읽을 수 없는 영상이면 여러 가지 예외를 던진다
        null
    } finally {
        runCatching { r.release() }
    }
}
