package im.onecloud.onesdk.internal

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.math.BigDecimal
import java.math.BigInteger
import java.util.Calendar
import java.util.Date

/**
 * 작은 JSON 도우미.
 * - 직렬화는 직접 한다(키 순서 유지, Map · List · 기본형만 다뤄 시험하기 쉽다).
 * - 파싱만 org.json(Android 내장)을 쓰고 결과를 Map · List · 기본형으로 바꾼다.
 */
internal object Json {
    private const val MAX_DEPTH = 32

    fun stringify(value: Any?): String {
        val sb = StringBuilder()
        write(sb, value, 0)
        return sb.toString()
    }

    fun quote(value: String): String {
        val sb = StringBuilder(value.length + 2)
        quote(sb, value)
        return sb.toString()
    }

    /** 잘못된 JSON 이면 null */
    fun parse(text: String?): Any? {
        if (text.isNullOrBlank()) return null
        return try {
            fromOrg(JSONTokener(text).nextValue())
        } catch (e: Exception) {
            null
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun parseObject(text: String?): Map<String, Any?>? = parse(text) as? Map<String, Any?>

    fun parseArray(text: String?): List<Any?>? = parse(text) as? List<Any?>

    /** org.json 값을 Kotlin 컬렉션으로 */
    fun fromOrg(value: Any?): Any? = when {
        value == null || value === JSONObject.NULL -> null
        value is JSONObject -> {
            val map = LinkedHashMap<String, Any?>()
            val keys = value.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                map[key] = fromOrg(value.opt(key))
            }
            map
        }
        value is JSONArray -> {
            val list = ArrayList<Any?>(value.length())
            for (i in 0 until value.length()) list.add(fromOrg(value.opt(i)))
            list
        }
        else -> value
    }

    private fun write(sb: StringBuilder, value: Any?, depth: Int) {
        if (depth > MAX_DEPTH) {
            sb.append("null")
            return
        }
        when (value) {
            null -> sb.append("null")
            is String -> quote(sb, value)
            is Boolean -> sb.append(if (value) "true" else "false")
            is Int, is Long, is Short, is Byte -> sb.append(value.toString())
            is BigDecimal -> sb.append(value.toPlainString())
            is BigInteger -> sb.append(value.toString())
            is Number -> number(sb, value.toDouble())
            is Char -> quote(sb, value.toString())
            is Date -> quote(sb, Iso.format(value.time))
            is Calendar -> quote(sb, Iso.format(value.timeInMillis))
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (k == null) continue
                    if (!first) sb.append(',')
                    first = false
                    quote(sb, k.toString())
                    sb.append(':')
                    write(sb, v, depth + 1)
                }
                sb.append('}')
            }
            is Iterable<*> -> writeList(sb, value, depth)
            is Array<*> -> writeList(sb, value.asList(), depth)
            is IntArray -> writeList(sb, value.asList(), depth)
            is LongArray -> writeList(sb, value.asList(), depth)
            is DoubleArray -> writeList(sb, value.asList(), depth)
            is FloatArray -> writeList(sb, value.asList(), depth)
            is BooleanArray -> writeList(sb, value.asList(), depth)
            is JSONObject -> write(sb, fromOrg(value), depth)
            is JSONArray -> write(sb, fromOrg(value), depth)
            is Enum<*> -> quote(sb, value.name)
            else -> quote(sb, value.toString())
        }
    }

    private fun writeList(sb: StringBuilder, list: Iterable<*>, depth: Int) {
        sb.append('[')
        var first = true
        for (v in list) {
            if (!first) sb.append(',')
            first = false
            write(sb, v, depth + 1)
        }
        sb.append(']')
    }

    private fun number(sb: StringBuilder, d: Double) {
        when {
            d.isNaN() || d.isInfinite() -> sb.append("null")
            d == Math.rint(d) && Math.abs(d) < 1e15 -> sb.append(d.toLong())
            else -> sb.append(d.toString())
        }
    }

    private fun quote(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                ' ' -> sb.append("\\u2028")
                ' ' -> sb.append("\\u2029")
                else -> if (c < ' ') {
                    sb.append("\\u")
                    val hex = Integer.toHexString(c.code)
                    for (i in hex.length until 4) sb.append('0')
                    sb.append(hex)
                } else {
                    sb.append(c)
                }
            }
        }
        sb.append('"')
    }
}

// ───────── Map 읽기 도우미(서버 응답 · 푸시 페이로드 파싱용) ─────────

internal fun Map<String, Any?>.str(key: String): String? = when (val v = this[key]) {
    is String -> v
    is Number, is Boolean -> v.toString()
    else -> null
}

/** 비어 있지 않은 문자열만 */
internal fun Map<String, Any?>.text(key: String): String? = str(key)?.takeIf { it.isNotBlank() }

internal fun Map<String, Any?>.long(key: String): Long? = when (val v = this[key]) {
    is Number -> v.toLong()
    is String -> v.trim().toLongOrNull() ?: v.trim().toDoubleOrNull()?.toLong()
    else -> null
}

internal fun Map<String, Any?>.int(key: String): Int? = long(key)?.let {
    it.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
}

internal fun Map<String, Any?>.bool(key: String): Boolean? = when (val v = this[key]) {
    is Boolean -> v
    is String -> when (v.trim().lowercase()) {
        "true", "1", "yes" -> true
        "false", "0", "no" -> false
        else -> null
    }
    is Number -> v.toInt() != 0
    else -> null
}

@Suppress("UNCHECKED_CAST")
internal fun Map<String, Any?>.obj(key: String): Map<String, Any?>? = this[key] as? Map<String, Any?>

internal fun Map<String, Any?>.list(key: String): List<Any?>? = this[key] as? List<Any?>
