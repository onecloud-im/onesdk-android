package im.onecloud.onesdk.internal

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.Random

/**
 * 재시도 간격: 1s · 2s · 4s … 최대 5분, ±20% 지터(sdk-spec 전송 규칙).
 * attempt 는 1 부터(첫 실패 = 1).
 */
internal class Backoff(
    private val random: Random = Random(),
    private val baseMs: Long = 1_000L,
    private val maxMs: Long = 300_000L,
    private val jitter: Double = 0.2,
) {
    fun delayMs(attempt: Int): Long {
        val n = (attempt - 1).coerceIn(0, 30)
        val exp = if (n >= 20) maxMs else (baseMs shl n).coerceAtMost(maxMs)
        val factor = 1.0 - jitter + random.nextDouble() * 2.0 * jitter
        return (exp * factor).toLong().coerceAtLeast(0L)
    }

    companion object {
        /** `Retry-After` 를 ms 로 — 초(정수) 또는 HTTP 날짜. 못 읽으면 null */
        fun retryAfterMs(header: String?, nowMs: Long): Long? {
            val v = header?.trim()
            if (v.isNullOrEmpty()) return null
            v.toLongOrNull()?.let { return if (it >= 0) it * 1000L else null }
            return try {
                val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
                val at = fmt.parse(v)?.time ?: return null
                (at - nowMs).coerceAtLeast(0L)
            } catch (e: Exception) {
                null
            }
        }
    }
}
