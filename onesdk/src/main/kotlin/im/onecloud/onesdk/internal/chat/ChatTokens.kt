package im.onecloud.onesdk.internal.chat

import im.onecloud.onesdk.internal.Clock
import im.onecloud.onesdk.internal.Json
import im.onecloud.onesdk.internal.long
import im.onecloud.onesdk.internal.str
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

internal object ChatTokens {
    /** base64url 로 적은 JSON 객체. 아니면 null — android.util.Base64 는 단위 시험에서 쓸 수 없어 직접 푼다 */
    private fun decode(part: String): Map<String, Any?>? {
        val out = java.io.ByteArrayOutputStream()
        var bits = 0
        var size = 0
        for (c in part.trimEnd('=')) {
            val v = when (c) {
                in 'A'..'Z' -> c - 'A'
                in 'a'..'z' -> c - 'a' + 26
                in '0'..'9' -> c - '0' + 52
                '-', '+' -> 62
                '_', '/' -> 63
                else -> return null
            }
            bits = ((bits shl 6) or v) and 0xffff
            size += 6
            if (size >= 8) {
                size -= 8
                out.write((bits shr size) and 0xff)
            }
        }
        return Json.parseObject(String(out.toByteArray(), Charsets.UTF_8))
    }

    /** 토큰의 만료 시각 (ms). 읽을 수 없으면 0 — 서버가 확인하므로 미리 바꿀 때만 쓴다 */
    fun expiryOf(token: String): Long {
        for (part in token.split('.')) {
            val exp = decode(part)?.long("exp")
            if (exp != null) return exp * 1_000L
        }
        return 0L
    }

    /** 고객 서버가 서명한 JWT 인가 (머리에 kid 가 있다) */
    fun isCustomerToken(token: String): Boolean {
        val parts = token.split('.')
        return parts.size == 3 && !decode(parts[0])?.str("kid").isNullOrEmpty()
    }

    /** 서버가 준 UTC 시각 (`2027-01-01T00:00:00.000Z`) → ms. 읽을 수 없으면 0 */
    fun isoToMillis(iso: String?): Long {
        if (iso == null || iso.length < 20 || !iso.endsWith("Z")) return 0L
        return try {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
                .apply { timeZone = TimeZone.getTimeZone("UTC") }
                .parse(iso.substring(0, 19))?.time ?: 0L
        } catch (e: java.text.ParseException) {
            0L
        }
    }
}

/** until 이 0 이면 언제 끝나는지 모른다 — 401 을 받을 때까지 쓴다 */
internal class Token(val value: String, val until: Long)

/**
 * 토큰 하나를 기억하고, 끝나기 1분 전이면 새로 받는다. 받는 중에 또 달라고 하면 같은 것을 기다린다.
 * 메인 스레드에서만 쓴다.
 */
internal class TokenCache(
    private val clock: Clock,
    /** 새로 받을 방법이 있는가 — 고정된 사용자 토큰은 끝나면 그만이다 */
    val renewable: Boolean = true,
    private val load: (Done<Token>) -> Unit,
) {
    private var token: Token? = null
    private var waiting: MutableList<Done<String>>? = null

    fun get(fresh: Boolean = false, done: Done<String>) {
        waiting?.let {
            it.add(done)
            return
        }
        val now = token
        val good = now != null && (!renewable || (!fresh && (now.until == 0L || now.until - EARLY_MS > clock.now())))
        if (now != null && good) return done(Result.success(now.value))
        val list = mutableListOf(done)
        waiting = list
        load { r ->
            waiting = null
            token = r.getOrNull()
            for (d in list) d(r.map { it.value })
        }
    }

    private companion object {
        const val EARLY_MS = 60_000L
    }
}
