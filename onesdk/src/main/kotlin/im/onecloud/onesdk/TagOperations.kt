package im.onecloud.onesdk

import im.onecloud.onesdk.internal.SdkLog
import im.onecloud.onesdk.internal.Validation

/**
 * 태그 연산 묶음 — `OneSDK.updateTags(ops)`. 순서대로 서버에서 적용된다.
 *
 * ```kotlin
 * OneSDK.updateTags(
 *     TagOperations.builder()
 *         .set("grade", "VIP")
 *         .setOnce("first_source", "naver")
 *         .increment("visit_count")
 *         .append("interests", "shoes")
 *         .remove("interests", "bags")
 *         .unset("coupon")
 *         .build()
 * )
 * ```
 * 태그 값: 문자열 · 숫자 · 불리언 · 날짜(ISO 문자열로 보냄) · 문자열 배열 · 숫자 배열.
 * 키 규칙(영문 · 숫자 · `_` `-` `.`, 첫 글자 `$` `@` 허용, 128자 이하)을 어긴 연산은 경고 후 뺀다.
 */
public class TagOperations private constructor(
    internal val ops: List<Map<String, Any?>>,
) {
    /** 연산 수 */
    public val size: Int get() = ops.size

    public fun isEmpty(): Boolean = ops.isEmpty()

    /** api.md 의 TagOp 모양 목록(`{ "op": "set", "key": "grade", "value": "VIP" }` …) */
    public fun toList(): List<Map<String, Any?>> = ops.map { LinkedHashMap(it) }

    override fun toString(): String = "TagOperations($ops)"

    public class Builder {
        private val ops = ArrayList<Map<String, Any?>>()

        /** 값 지정. null 이면 unset */
        public fun set(key: String, value: Any?): Builder = apply {
            if (value == null) unset(key) else add("set", key, Validation.tagValue(value), true)
        }

        /** 값이 없을 때만 지정 */
        public fun setOnce(key: String, value: Any): Builder = apply { add("set_once", key, Validation.tagValue(value), true) }

        public fun unset(key: String): Builder = apply { add("unset", key, null, false) }

        /** 숫자 더하기(빼려면 음수) */
        @JvmOverloads
        public fun increment(key: String, by: Number = 1): Builder = apply { add("increment", key, by, true) }

        /** 배열에 추가(중복 없이) — 문자열 또는 숫자 */
        public fun append(key: String, value: Any): Builder = apply { add("append", key, Validation.scalarTagValue(value), true) }

        /** 배열에서 제거 — 문자열 또는 숫자 */
        public fun remove(key: String, value: Any): Builder = apply { add("remove", key, Validation.scalarTagValue(value), true) }

        /** 모든 태그 지우기 */
        public fun clearAll(): Builder = apply { ops.add(linkedMapOf("op" to "clear_all")) }

        public fun build(): TagOperations = TagOperations(ArrayList(ops))

        private fun add(op: String, key: String, value: Any?, withValue: Boolean) {
            if (!Validation.isValidName(key)) {
                SdkLog.logger.w("태그 키 규칙 위반으로 $op 연산을 뺍니다: ${key.take(40)}")
                return
            }
            if (withValue && value == null) {
                SdkLog.logger.w("태그 $op 값이 비어 연산을 뺍니다: $key")
                return
            }
            val m = linkedMapOf<String, Any?>("op" to op, "key" to key)
            if (withValue) m["value"] = value
            ops.add(m)
        }
    }

    public companion object {
        @JvmStatic
        public fun builder(): Builder = Builder()

        /** 각 키를 set(값이 null 이면 unset) */
        @JvmStatic
        public fun fromMap(tags: Map<String, Any?>): TagOperations {
            val b = Builder()
            for ((k, v) in tags) b.set(k, v)
            return b.build()
        }

        /** 래퍼 SDK · 웹뷰 브리지용: api.md TagOp 목록 → 연산. 모르는 op 는 뺀다 */
        @JvmStatic
        public fun fromList(list: List<Map<String, Any?>>): TagOperations {
            val b = Builder()
            for (m in list) {
                val key = m["key"] as? String
                val value = m["value"]
                when (m["op"] as? String) {
                    "set" -> if (key != null) b.set(key, value)
                    "set_once", "setOnce" -> if (key != null && value != null) b.setOnce(key, value)
                    "unset" -> if (key != null) b.unset(key)
                    "increment" -> if (key != null) b.increment(key, (value as? Number) ?: (value as? String)?.toDoubleOrNull() ?: 1)
                    "append" -> if (key != null && value != null) b.append(key, value)
                    "remove" -> if (key != null && value != null) b.remove(key, value)
                    "clear_all", "clearAll" -> b.clearAll()
                    else -> SdkLog.logger.w("알 수 없는 태그 연산: ${m["op"]}")
                }
            }
            return b.build()
        }
    }
}
