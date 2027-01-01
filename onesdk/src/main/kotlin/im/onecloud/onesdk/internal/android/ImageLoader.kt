package im.onecloud.onesdk.internal.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.View
import android.widget.ImageView
import im.onecloud.onesdk.internal.SdkLog
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** 알림 · 인앱 이미지 내려받기(시간 제한 · 크기 제한 · 축소 디코딩) */
internal object ImageLoader {
    private const val MAX_BYTES = 5 * 1024 * 1024

    /** 이미지 · 알림 표시용 백그라운드 스레드 */
    val executor: ExecutorService by lazy {
        Executors.newFixedThreadPool(2) { r -> Thread(r, "OneSDK-image").apply { isDaemon = true } }
    }

    /** 호출한 스레드에서 내려받는다(메인 스레드에서 부르지 말 것). 실패하면 null */
    fun download(url: String, timeoutMs: Int, maxPx: Int): Bitmap? {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return null
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
            }
            if (conn.responseCode !in 200..299) return null
            val bytes = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
            decode(bytes, maxPx)
        } catch (e: Exception) {
            SdkLog.logger.d("이미지를 내려받지 못했습니다: $url (${e.message})")
            null
        } catch (e: OutOfMemoryError) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun decode(bytes: ByteArray, maxPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxPx || bounds.outHeight / (sample * 2) >= maxPx) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** 백그라운드에서 받아 ImageView 에 넣는다. 실패하면 뷰를 숨긴다 */
    fun loadInto(view: ImageView, url: String, maxPx: Int) {
        executor.execute {
            val bitmap = download(url, 8_000, maxPx)
            MainThread.post {
                if (bitmap != null) view.setImageBitmap(bitmap) else view.visibility = View.GONE
            }
        }
    }
}
