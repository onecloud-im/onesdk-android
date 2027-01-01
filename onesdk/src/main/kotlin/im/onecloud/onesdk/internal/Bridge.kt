package im.onecloud.onesdk.internal

import im.onecloud.onesdk.Profile
import im.onecloud.onesdk.TagOperations

/** 웹뷰 브리지(OneSDKBridge)가 부르는 SDK 기능 */
internal interface BridgeTarget {
    fun setUserId(userId: String?)
    fun track(name: String, props: Map<String, Any?>?)
    fun trackScreen(name: String, props: Map<String, Any?>?)
    fun setTags(tags: Map<String, Any?>)
    fun updateTags(ops: TagOperations)
    fun removeTags(keys: List<String>)
    fun setProfile(profile: Profile)
    fun setConsent(channel: String, granted: Boolean)
    fun setPushSubscribed(subscribed: Boolean)
    fun requestPushPermission()
    fun showInApp(trigger: String?)
    fun getUserId(): String?
    fun getDeviceId(): String?
}

/**
 * 웹 페이지 → 네이티브 호출 해석(순수 로직, 시험 대상).
 * JS 인터페이스는 문자열만 주고받으므로 객체는 JSON 문자열로 받는다.
 *
 * 개별 메서드: `OneSDKBridge.track(name, propsJson)` 등.
 * 통합 메서드: `OneSDKBridge.postMessage(json)` — `args` 는 두 모양 모두 받는다(iOS 와 같음).
 * - 순서 배열(웹 SDK): `{"method":"track","args":["cart_viewed",{"total":3}]}`
 * - 이름 객체: `{"method":"track","args":{"name":"cart_viewed","props":{"total":3}}}`
 * 인자 안의 객체 · 배열은 JSON 문자열로 와도 된다.
 */
internal class BridgeDispatcher(
    private val target: BridgeTarget,
    private val log: Logger = SdkLog.logger,
) {
    fun setUserId(userId: String?) {
        target.setUserId(optionalText(userId))
    }

    fun track(name: String?, propsJson: String?) {
        if (name.isNullOrBlank()) return
        target.track(name, Json.parseObject(propsJson))
    }

    fun trackScreen(name: String?, propsJson: String?) {
        if (name.isNullOrBlank()) return
        target.trackScreen(name, Json.parseObject(propsJson))
    }

    fun setTags(tagsJson: String?) {
        val tags = Json.parseObject(tagsJson) ?: return warn("setTags", tagsJson)
        target.setTags(tags)
    }

    fun updateTags(opsJson: String?) {
        val list = Json.parseArray(opsJson) ?: return warn("updateTags", opsJson)
        target.updateTags(TagOperations.fromList(list.filterIsInstance<Map<String, Any?>>()))
    }

    fun removeTags(keysJson: String?) {
        val list = Json.parseArray(keysJson) ?: return warn("removeTags", keysJson)
        target.removeTags(list.mapNotNull { it as? String })
    }

    fun setProfile(profileJson: String?) {
        val map = Json.parseObject(profileJson) ?: return warn("setProfile", profileJson)
        target.setProfile(Profile.fromMap(map))
    }

    fun setConsent(channel: String?, granted: Boolean) {
        if (channel.isNullOrBlank()) return
        target.setConsent(channel, granted)
    }

    fun setPushSubscribed(subscribed: Boolean) {
        target.setPushSubscribed(subscribed)
    }

    fun requestPushPermission() {
        target.requestPushPermission()
    }

    fun showInApp(trigger: String?) {
        target.showInApp(optionalText(trigger))
    }

    fun postMessage(message: String?) {
        val m = Json.parseObject(message) ?: return warn("postMessage", message)
        val method = m.str("method") ?: return warn("postMessage", message)
        val args = Args.of(m["args"], fallback = m)
        when (method) {
            "setUserId" -> target.setUserId(optionalText(args.string(0, "userId")))
            "track" -> args.string(0, "name")?.takeIf { it.isNotBlank() }?.let {
                target.track(it, args.obj(1, "props", "properties"))
            }
            "trackScreen", "screen" -> args.string(0, "name")?.takeIf { it.isNotBlank() }?.let {
                target.trackScreen(it, args.obj(1, "props", "properties"))
            }
            "setTags" -> args.obj(0, "tags")?.let(target::setTags) ?: warn(method, message)
            "updateTags" -> args.list(0, "ops")?.let { ops ->
                target.updateTags(TagOperations.fromList(ops.filterIsInstance<Map<String, Any?>>()))
            } ?: warn(method, message)
            "removeTags" -> {
                // 웹 SDK 는 배열, 손으로 부르면 문자열 하나일 수도 있다
                val keys = args.list(0, "keys") ?: args.string(0, "keys", "key")?.let { listOf(it) }
                keys?.let { list -> target.removeTags(list.mapNotNull { it as? String }) } ?: warn(method, message)
            }
            // 이름 객체에 profile 이 없으면 args 자체를 프로필로 본다
            "setProfile" -> (args.obj(0, "profile") ?: args.named)?.let { target.setProfile(Profile.fromMap(it)) }
                ?: warn(method, message)
            "setConsent" -> {
                val channel = args.string(0, "channel")?.takeIf { it.isNotBlank() }
                val granted = args.bool(1, "granted")
                if (channel != null && granted != null) target.setConsent(channel, granted) else warn(method, message)
            }
            "setPushSubscribed" -> args.bool(0, "subscribed")?.let(target::setPushSubscribed) ?: warn(method, message)
            "requestPushPermission", "requestPush" -> target.requestPushPermission()
            "showInApp" -> target.showInApp(optionalText(args.string(0, "trigger")))
            else -> log.w("알 수 없는 브리지 호출: $method")
        }
    }

    private fun optionalText(value: String?): String? =
        value?.trim()?.takeUnless { it.isEmpty() || it == "null" || it == "undefined" }

    private fun warn(method: String, raw: String?) {
        log.w("브리지 $method: 인자를 읽지 못했습니다 — ${raw?.take(80)}")
    }

    /** `args` — 순서 배열이면 위치로, 이름 객체면 이름으로 찾는다 */
    private class Args(private val positional: List<Any?>?, val named: Map<String, Any?>?) {
        fun raw(index: Int, vararg names: String): Any? {
            named?.let { map -> return names.firstOrNull { map.containsKey(it) }?.let { map[it] } }
            return positional?.getOrNull(index)
        }

        fun string(index: Int, vararg names: String): String? = when (val v = raw(index, *names)) {
            is String -> v
            is Number, is Boolean -> v.toString()
            else -> null
        }

        fun bool(index: Int, vararg names: String): Boolean? = when (val v = raw(index, *names)) {
            is Boolean -> v
            is Number -> v.toDouble() != 0.0
            is String -> when (v.trim().lowercase()) {
                "true", "1" -> true
                "false", "0" -> false
                else -> null
            }
            else -> null
        }

        @Suppress("UNCHECKED_CAST")
        fun obj(index: Int, vararg names: String): Map<String, Any?>? = when (val v = raw(index, *names)) {
            is Map<*, *> -> v as Map<String, Any?>
            is String -> Json.parseObject(v)
            else -> null
        }

        fun list(index: Int, vararg names: String): List<Any?>? = when (val v = raw(index, *names)) {
            is List<*> -> v
            is String -> Json.parseArray(v)
            else -> null
        }

        companion object {
            @Suppress("UNCHECKED_CAST")
            fun of(args: Any?, fallback: Map<String, Any?>): Args = when (args) {
                is List<*> -> Args(args, null)
                is Map<*, *> -> Args(null, args as Map<String, Any?>)
                // args 가 없으면 메시지 자체에서 이름으로 찾는다(`{"method":"setUserId","userId":"u1"}`)
                null -> Args(null, fallback)
                else -> Args(listOf(args), null)
            }
        }
    }
}
