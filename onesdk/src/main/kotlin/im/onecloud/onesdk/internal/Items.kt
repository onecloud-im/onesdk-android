package im.onecloud.onesdk.internal

/**
 * `POST /v1/sdk/batch` 의 항목(Item)을 만든다 — 모양은 api.md 1.2절.
 * 공통 `{ id, type, ts }` 에 종류별 필드. 값이 없는 선택 필드는 넣지 않는다(identify 의 userId 는 null 도 보낸다).
 */
internal class ItemFactory(
    private val clock: Clock,
    private val ids: IdGenerator,
) {
    private fun base(type: String): LinkedHashMap<String, Any?> = linkedMapOf(
        "id" to ids.newId(),
        "type" to type,
        "ts" to Iso.format(clock.now()),
    )

    fun identify(userId: String?): Map<String, Any?> = base("identify").apply { put("userId", userId) }

    fun profile(set: Map<String, Any?>?, unset: List<String>? = null): Map<String, Any?> = base("profile").apply {
        if (!set.isNullOrEmpty()) put("set", set)
        if (!unset.isNullOrEmpty()) put("unset", unset)
    }

    fun tags(ops: List<Map<String, Any?>>): Map<String, Any?> = base("tags").apply { put("ops", ops) }

    fun track(name: String, props: Map<String, Any?>?): Map<String, Any?> = base("track").apply {
        put("name", name)
        if (!props.isNullOrEmpty()) put("props", props)
    }

    fun consent(channel: String, granted: Boolean): Map<String, Any?> = base("consent").apply {
        put("channel", channel)
        put("granted", granted)
    }

    fun pushToken(token: String): Map<String, Any?> = base("push_token").apply {
        put("pushType", "fcm")
        put("token", token)
    }

    fun pushPermission(status: String): Map<String, Any?> = base("push_permission").apply { put("status", status) }

    fun subscription(subscribed: Boolean): Map<String, Any?> = base("subscription").apply { put("subscribed", subscribed) }

    fun device(app: Map<String, Any?>?, device: Map<String, Any?>?): Map<String, Any?> = base("device").apply {
        if (app != null) put("app", app)
        if (device != null) put("device", device)
    }

    fun sessionStart(): Map<String, Any?> = base("session_start")

    fun sessionEnd(durationMs: Long): Map<String, Any?> = base("session_end").apply { put("durationMs", durationMs.coerceAtLeast(0)) }

    fun screen(name: String, props: Map<String, Any?>?): Map<String, Any?> = base("screen").apply {
        put("name", name)
        if (!props.isNullOrEmpty()) put("props", props)
    }

    fun notificationOpened(token: String, actionId: String?): Map<String, Any?> = base("notification_opened").apply {
        put("token", token)
        if (actionId != null) put("actionId", actionId)
    }

    // 인앱 보고 — 응답의 token 은 "노출 · 클릭 보고에 그대로 돌려줄 값"이라 있으면 함께 보낸다
    fun inAppImpression(messageId: String, token: String?): Map<String, Any?> = base("inapp_impression").apply {
        put("messageId", messageId)
        if (token != null) put("token", token)
    }

    fun inAppClick(messageId: String, buttonId: String?, token: String?): Map<String, Any?> = base("inapp_click").apply {
        put("messageId", messageId)
        if (buttonId != null) put("buttonId", buttonId)
        if (token != null) put("token", token)
    }

    fun inAppClose(messageId: String, dismissDays: Int?, token: String?): Map<String, Any?> = base("inapp_close").apply {
        put("messageId", messageId)
        if (dismissDays != null && dismissDays > 0) put("dismissDays", dismissDays)
        if (token != null) put("token", token)
    }
}
