package im.onecloud.onesdk.chat.ui

import im.onecloud.onesdk.chat.ChatFile
import im.onecloud.onesdk.chat.ChatFileLimits
import im.onecloud.onesdk.chat.ChatMe
import im.onecloud.onesdk.chat.ChatPoll
import im.onecloud.onesdk.chat.fileProblem
import java.util.Locale

// 투표 · 음성 메시지 · 링크의 계산. 화면을 그리지 않는다.

// ───────── 투표 ─────────

internal const val QUESTION_MAX = 200
internal const val OPTION_MAX = 100
internal const val OPTIONS_MIN = 2
internal const val OPTIONS_MAX = 12

internal fun pollEnded(p: ChatPoll, now: Long = System.currentTimeMillis()): Boolean =
    p.closed || (p.closesAt?.let(::millisOf) ?: Long.MAX_VALUE) <= now

/** 보기를 눌렀을 때의 내 선택. 고른 것을 다시 누르면 뺀다 */
internal fun picked(voted: List<Int>, option: Int, multiple: Boolean): List<Int> =
    if (option in voted) voted - option else if (multiple) voted + option else listOf(option)

/** 투표한 사람 가운데 이 보기를 고른 사람의 몫 (0–1) */
internal fun share(votes: Int, voters: Int): Float = if (voters <= 0) 0f else (votes.toFloat() / voters).coerceIn(0f, 1f)

/** 적은 보기에서 빈 것과 같은 것을 뺀다 */
internal fun pollOptions(typed: List<String>): List<String> = typed.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

// ───────── 음성 메시지 ─────────

internal const val VOICE_MAX_MS = 5 * 60_000
internal const val VOICE_BARS = 48
internal const val VOICE_TYPE = "audio/mp4"
private const val VOICE_EXTENSION = "m4a"

internal fun voiceName(name: String): String = "$name.$VOICE_EXTENSION"

/** 음성 메시지로 들려주는 파일인가 */
internal fun isVoice(f: ChatFile): Boolean = (f.durationMs ?: 0L) > 0 && f.type.orEmpty().lowercase(Locale.ROOT).startsWith("audio/")

/** 이 앱이 음성 메시지를 받는가 — 파일 제한에 걸리는 형식이면 녹음 단추를 두지 않는다 */
internal fun voiceAllowed(me: ChatMe?, bypass: Boolean): Boolean =
    me?.filesEnabled == true && fileProblem(voiceName("voice"), VOICE_TYPE, 0, if (bypass) ChatFileLimits(me.fileMaxMb) else me.fileLimits) == null

/** 소리 크기 여러 개를 막대 [VOICE_BARS] 개로 줄인다. 작은 목소리도 보이게 가장 큰 소리를 100 으로 둔다 */
internal fun waveformOf(levels: List<Float>): List<Int> {
    val n = minOf(VOICE_BARS, levels.size)
    val top = maxOf(0.02f, levels.maxOrNull() ?: 0f)
    return List(n) { i ->
        val from = i * levels.size / n
        val to = maxOf(from + 1, (i + 1) * levels.size / n)
        Math.round(levels.subList(from, to).max() / top * 100).coerceIn(0, 100)
    }
}

// ───────── 링크 ─────────

/** 미리 보기로 열거나 그림을 불러도 되는 주소. https 만 된다 */
internal fun isSecureUrl(url: String?): Boolean = isWebUrl(url) && url!!.startsWith("https://", ignoreCase = true)
