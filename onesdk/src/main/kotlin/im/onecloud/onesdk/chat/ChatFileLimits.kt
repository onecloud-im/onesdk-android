@file:JvmName("ChatFiles")

package im.onecloud.onesdk.chat

import java.text.Normalizer
import java.util.Locale

/** 보낼 수 있는 파일. [ChatMe.fileLimits] 로 받는다 */
public data class ChatFileLimits @JvmOverloads constructor(
    /** 파일 하나의 최대 크기 (MB). 0 이면 크기를 보지 않는다 */
    val maxMb: Int = 0,
    /** 보낼 수 있는 형식. image/&#42; 처럼 묶어 쓸 수 있다. 비었으면 모든 형식 */
    val types: List<String> = emptyList(),
    /** 보낼 수 있는 확장자 (점 없는 소문자). 비었으면 모든 확장자 */
    val extensions: List<String> = emptyList(),
    /** 보낼 수 없는 확장자. 위 목록에 있어도 막는다 */
    val blockedExtensions: List<String> = emptyList(),
)

/** 파일을 보낼 수 없는 까닭 */
public enum class ChatFileProblem { TOO_LARGE, EXTENSION, TYPE }

/**
 * 올리기 전에 서버와 같은 규칙으로 본다. 보낼 수 있으면 null.
 * 크기 → 확장자 → 형식 순서로 보고, 서버가 올릴 때 다시 확인한다.
 *
 * 채널에서 [ChatPermission.LIMITS_BYPASS] 를 가진 사람은 확장자와 형식을 보지 않는다. 그때는 `ChatFileLimits(limits.maxMb)` 를 넣는다.
 * @param type 예: image/jpeg. 모르면 null
 * @param size 바이트
 */
public fun fileProblem(name: String, type: String?, size: Long, limits: ChatFileLimits): ChatFileProblem? {
    if (limits.maxMb > 0 && size > limits.maxMb * 1_048_576L) return ChatFileProblem.TOO_LARGE
    val extension = fileExtension(name)
    if (extension in limits.blockedExtensions || (limits.extensions.isNotEmpty() && extension !in limits.extensions)) return ChatFileProblem.EXTENSION
    val kind = type.orEmpty().lowercase(Locale.ROOT)
    val fits = limits.types.isEmpty() || limits.types.any { if (it.endsWith("/*")) kind.startsWith(it.dropLast(1)) else kind.isNotEmpty() && it == kind }
    return if (fits) null else ChatFileProblem.TYPE
}

/** 파일 이름의 마지막 확장자(점 없는 소문자). 안 보이는 글자나 끝의 점 · 빈칸으로 숨긴 것도 찾는다. 없으면 빈 글 */
public fun fileExtension(name: String): String {
    val clean = HIDDEN.replace(Normalizer.normalize(name, Normalizer.Form.NFKC), "").trimEnd { it == '.' || it.isWhitespace() }
    val at = clean.lastIndexOf('.')
    return if (at < 0) "" else clean.substring(at + 1).trim().lowercase(Locale.ROOT)
}

/** 안 보이는 글자. 한글 채움 문자는 분류가 글자라서 따로 적는다 */
private val HIDDEN = Regex("[\\p{C}\\u115f\\u1160\\u3164]")
