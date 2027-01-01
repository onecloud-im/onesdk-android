package im.onecloud.onesdk.internal

import java.util.Calendar
import java.util.Date

/** api.md 0절의 제한(이름 규칙 · 길이 · 개수)을 SDK 쪽에서 먼저 맞춘다 */
internal object Validation {
    const val MAX_NAME = 128
    const val MAX_STRING = 1024
    const val MAX_PROPS = 64
    const val MAX_ARRAY = 100
    private const val MAX_DEPTH = 5

    /** 영문 · 숫자 · `_` · `-` · `.`, 첫 글자는 `$` · `@` 도 허용 */
    private val NAME = Regex("^[A-Za-z0-9_\$@][A-Za-z0-9_.\\-]*$")

    val CONSENT_CHANNELS: Set<String> = setOf("push", "sms", "kakao", "email", "night")

    fun isValidName(name: String?): Boolean =
        !name.isNullOrEmpty() && name.length <= MAX_NAME && NAME.matches(name)

    fun truncate(s: String): String = if (s.length <= MAX_STRING) s else s.substring(0, MAX_STRING)

    /** 이벤트 속성 정리: 키 길이, 최대 64개, 값은 JSON 으로 보낼 수 있는 모양으로 */
    fun sanitizeProps(props: Map<String, Any?>?, log: Logger = SdkLog.logger): Map<String, Any?>? {
        if (props == null) return null
        val out = LinkedHashMap<String, Any?>()
        for ((key, value) in props) {
            if (key.isEmpty() || key.length > MAX_NAME) {
                log.w("속성 키가 비었거나 128자를 넘어 버립니다: ${key.take(40)}")
                continue
            }
            if (out.size >= MAX_PROPS) {
                log.w("이벤트 속성은 최대 ${MAX_PROPS}개 — 나머지는 버립니다")
                break
            }
            out[key] = sanitizeValue(value, 0)
        }
        return out
    }

    fun sanitizeValue(value: Any?, depth: Int): Any? = when (value) {
        null -> null
        is String -> truncate(value)
        is Boolean -> value
        is Double -> if (value.isNaN() || value.isInfinite()) null else value
        is Float -> if (value.isNaN() || value.isInfinite()) null else value.toDouble()
        is Number -> value
        is Char -> value.toString()
        is Date -> Iso.format(value.time)
        is Calendar -> Iso.format(value.timeInMillis)
        is Enum<*> -> value.name
        is Map<*, *> -> if (depth >= MAX_DEPTH) null else {
            val m = LinkedHashMap<String, Any?>()
            for ((k, v) in value) {
                if (k == null || m.size >= MAX_PROPS) continue
                m[k.toString().take(MAX_NAME)] = sanitizeValue(v, depth + 1)
            }
            m
        }
        is Iterable<*> -> if (depth >= MAX_DEPTH) null else value.take(MAX_ARRAY).map { sanitizeValue(it, depth + 1) }
        is Array<*> -> sanitizeValue(value.asList(), depth)
        is IntArray -> sanitizeValue(value.asList(), depth)
        is LongArray -> sanitizeValue(value.asList(), depth)
        is DoubleArray -> sanitizeValue(value.asList(), depth)
        is FloatArray -> sanitizeValue(value.asList(), depth)
        is BooleanArray -> sanitizeValue(value.asList(), depth)
        else -> truncate(value.toString())
    }

    /** 태그 값: 문자열 · 숫자 · 불리언 · ISO 시각 · 문자열 배열 · 숫자 배열 */
    fun tagValue(value: Any?): Any? = when (value) {
        null -> null
        is String -> truncate(value)
        is Boolean -> value
        is Double -> if (value.isNaN() || value.isInfinite()) null else value
        is Float -> if (value.isNaN() || value.isInfinite()) null else value.toDouble()
        is Number -> value
        is Date -> Iso.format(value.time)
        is Calendar -> Iso.format(value.timeInMillis)
        is Iterable<*> -> value.filterNotNull().take(MAX_ARRAY).map { if (it is Number) it else truncate(it.toString()) }
        is Array<*> -> tagValue(value.asList())
        is IntArray -> tagValue(value.asList())
        is LongArray -> tagValue(value.asList())
        is DoubleArray -> tagValue(value.asList())
        else -> truncate(value.toString())
    }

    /** append · remove 값: 문자열 또는 숫자 하나 */
    fun scalarTagValue(value: Any?): Any? = when (value) {
        null -> null
        is Number -> if (value is Double && (value.isNaN() || value.isInfinite())) null else value
        else -> truncate(value.toString())
    }
}
