package im.onecloud.onesdk.chat.ui

import im.onecloud.onesdk.chat.ChatException
import im.onecloud.onesdk.chat.ChatFileLimits
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

// 화면을 그리지 않는 계산만 둔다. Compose 를 쓰지 않으므로 그대로 시험할 수 있다.

internal const val LIKE = "❤️"

/** 메시지 메뉴에 바로 보이는 반응 */
internal val QUICK = listOf("👍", "❤️", "😂", "🎉", "😮", "😢")
internal val POST_EMOJI = listOf("👍", "😂", "🎉", "😮", "😢", "👏")

private val LINK = Regex("https?://[^\\s<>\"']+[^\\s<>\"'.,:;!?)\\]}]")
private val WEB = Regex("(?i)^https?://\\S+$")
private val PHOTO = Regex("image/(png|jpe?g|gif|webp)")
private val VIDEO = Regex("video/(mp4|webm|quicktime)")

/** 글 속의 http(s) 주소. 다른 주소는 누를 수 없다 */
internal fun links(text: String): List<IntRange> = LINK.findAll(text).map { it.range }.toList()

/** 밖에서 온 주소를 열거나 사진으로 불러도 되는가 */
internal fun isWebUrl(url: String?): Boolean = url != null && WEB.matches(url)

internal enum class FileKind { PHOTO, VIDEO, OTHER }

/** 받은 파일을 글 안에서 무엇으로 보일까 */
internal fun fileKind(type: String?): FileKind {
    val t = type.orEmpty().lowercase(Locale.ROOT)
    return if (PHOTO.matches(t)) FileKind.PHOTO else if (VIDEO.matches(t)) FileKind.VIDEO else FileKind.OTHER
}

/** 큰 사진을 몇 분의 1 로 줄여 읽을까. 긴 쪽이 max 를 넘지 않는 2 의 거듭제곱 */
internal fun sampleOf(width: Int, height: Int, max: Int): Int {
    var n = 1
    while (maxOf(width, height) / n > max) n *= 2
    return n
}

/**
 * 고르는 창에 보일 형식. 비었으면 모두 보인다.
 * 형식을 모르는 확장자가 있으면 그 파일이 가려지지 않게 확장자로는 고르지 않는다. 고른 뒤에 다시 확인한다.
 * @param typeOf 확장자의 형식
 */
internal fun pickTypes(limits: ChatFileLimits, typeOf: (String) -> String?): List<String> {
    val known = limits.extensions.mapNotNull(typeOf).distinct()
    return if (known.isNotEmpty() && limits.extensions.all { typeOf(it) != null }) known else limits.types
}

/** 재생 시각 — 1:05, 1:02:03 */
internal fun clockText(ms: Int): String {
    val s = maxOf(0, ms) / 1000
    return if (s < 3600) String.format(Locale.US, "%d:%02d", s / 60, s % 60) else String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
}

/** 이모지만 세 개까지 적은 글은 크게 보인다 */
internal fun onlyEmoji(text: String): Boolean {
    var halves = 0
    var joined = false
    var i = 0
    val s = text.trim()
    while (i < s.length) {
        val c = s.codePointAt(i)
        i += Character.charCount(c)
        if (c == ' '.code || c == 0xfe0f || c in 0x1f3fb..0x1f3ff) continue
        if (c == 0x200d) {
            joined = true
            continue
        }
        val flag = c in 0x1f1e6..0x1f1ff
        if (!flag && c !in 0x1f300..0x1faff && c !in 0x2600..0x27bf && c !in 0x2b00..0x2bff && c !in 0x2300..0x23ff) return false
        // 국기는 두 글자가 하나다
        if (!joined) halves += if (flag) 1 else 2
        joined = false
    }
    return halves in 1..6
}

internal fun sizeText(bytes: Long?): String = when {
    bytes == null || bytes <= 0 -> ""
    bytes < 1_048_576 -> "${maxOf(1, Math.round(bytes / 1024.0))}KB"
    else -> String.format(Locale.US, if (bytes < 10_485_760) "%.1fMB" else "%.0fMB", bytes / 1_048_576.0)
}

internal fun badge(n: Long): String = if (n > 99) "99+" else n.toString()

private val HUES = intArrayOf(245, 200, 160, 25, 335, 280, 95, 10)

/** 사람마다 늘 같은 색 */
internal fun avatarHue(id: String): Int {
    var n = 7L
    var i = 0
    while (i < id.length) {
        val c = id.codePointAt(i)
        i += Character.charCount(c)
        n = (n * 31 + c) and 0xffffffffL
    }
    return HUES[(n % HUES.size).toInt()]
}

internal fun initial(name: String): String {
    val s = name.trim()
    return if (s.isEmpty()) "?" else String(Character.toChars(s.codePointAt(0))).uppercase()
}

/** 서버가 준 설명. 없으면 null 이고 "처리하지 못했습니다" 를 보인다 */
internal fun errorMessage(e: ChatException?): String? = e?.takeIf { it.status in 400..499 }?.message?.takeIf { it.isNotBlank() }

/** 번역할 언어 — 화면의 언어로, 앱이 그 언어를 켜 두었을 때만 */
internal fun translateTo(languages: List<String>, tag: String): String? {
    val low = tag.lowercase(Locale.ROOT)
    val main = low.substringBefore('-')
    val want = if (main != "zh") main else if (Regex("hant|-tw|-hk|-mo").containsMatchIn(low)) "zh-hant" else "zh-hans"
    return languages.firstOrNull { it.lowercase(Locale.ROOT) == want } ?: languages.firstOrNull { it.lowercase(Locale.ROOT).substringBefore('-') == main && main != "zh" }
}

// ───────── 날짜 ─────────

private val ISO = Regex("(\\d{4})-(\\d\\d)-(\\d\\d)T(\\d\\d):(\\d\\d):(\\d\\d)(?:\\.(\\d{1,3})\\d*)?Z")

/** 서버의 시각(UTC). 읽지 못하면 null. java.time 은 Android 8 부터라 쓰지 않는다 */
internal fun millisOf(iso: String): Long? {
    val v = ISO.matchEntire(iso)?.groupValues ?: return null
    val c = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
    c.clear()
    c.set(v[1].toInt(), v[2].toInt() - 1, v[3].toInt(), v[4].toInt(), v[5].toInt(), v[6].toInt())
    return c.timeInMillis + v[7].padEnd(3, '0').toLong()
}

/** 보는 사람의 시간대에서 며칠인지. 연도 × 1000 + 그해의 몇째 날 */
internal fun dayOf(ms: Long, zone: TimeZone = TimeZone.getDefault()): Int {
    val c = Calendar.getInstance(zone)
    c.timeInMillis = ms
    return c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR)
}

internal enum class DayKind { TODAY, YESTERDAY, THIS_YEAR, OLDER }

internal fun dayKind(ms: Long, now: Long, zone: TimeZone = TimeZone.getDefault()): DayKind {
    val day = dayOf(ms, zone)
    val c = Calendar.getInstance(zone)
    c.timeInMillis = now
    val year = c.get(Calendar.YEAR)
    val today = dayOf(now, zone)
    c.add(Calendar.DAY_OF_YEAR, -1)
    return when (day) {
        today -> DayKind.TODAY
        dayOf(c.timeInMillis, zone) -> DayKind.YESTERDAY
        else -> if (day / 1000 == year) DayKind.THIS_YEAR else DayKind.OLDER
    }
}
