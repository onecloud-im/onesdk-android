package im.onecloud.onesdk.internal

/** 인앱 레이아웃(api.md 1.3) */
internal object InAppLayouts {
    const val MODAL = "modal"
    const val BOTTOM_SHEET = "bottom_sheet"
    const val FULL_SCREEN = "full_screen"
    const val BANNER_TOP = "banner_top"
    const val BANNER_BOTTOM = "banner_bottom"
    const val HTML = "html"
    val ALL: Set<String> = setOf(MODAL, BOTTOM_SHEET, FULL_SCREEN, BANNER_TOP, BANNER_BOTTOM, HTML)
    val BANNERS: Set<String> = setOf(BANNER_TOP, BANNER_BOTTOM)
}

internal class InAppButton(
    val id: String,
    val label: String,
    /** primary | secondary | link */
    val style: String,
    /** url | deeplink | close | dismiss | request_push | custom | track */
    val actionType: String,
    val actionValue: String?,
    val actionDays: Int?,
)

internal class InAppMessage(
    val id: String,
    val layout: String,
    val title: String?,
    val body: String?,
    val image: String?,
    val html: String?,
    val background: String?,
    val textColor: String?,
    val buttons: List<InAppButton>,
    val closeButton: Boolean,
    /** frequency.dismissDays */
    val dismissDays: Int?,
    val token: String?,
)

internal object InAppParser {
    /** `{ "messages": [InAppMessage] }` → 표시할 수 있는 것만 */
    fun parse(body: String?, log: Logger = SdkLog.logger): List<InAppMessage> {
        val list = Json.parseObject(body)?.list("messages") ?: return emptyList()
        val out = ArrayList<InAppMessage>()
        for (raw in list) {
            @Suppress("UNCHECKED_CAST")
            val m = raw as? Map<String, Any?> ?: continue
            val msg = parseMessage(m)
            if (msg == null) log.w("표시할 수 없는 인앱 메시지를 건너뜁니다: id=${m.str("id")} layout=${m.str("layout")}")
            else out.add(msg)
        }
        return out
    }

    fun parseMessage(m: Map<String, Any?>): InAppMessage? {
        val id = m.text("id") ?: return null
        val layout = m.text("layout") ?: InAppLayouts.MODAL
        if (layout !in InAppLayouts.ALL) return null
        val content = m.obj("content") ?: emptyMap()
        val html = content.text("html")
        if (layout == InAppLayouts.HTML && html == null) return null
        val buttons = content.list("buttons").orEmpty().mapNotNull { b ->
            @Suppress("UNCHECKED_CAST")
            (b as? Map<String, Any?>)?.let(::parseButton)
        }
        val title = content.text("title")
        val bodyText = content.text("body")
        val image = content.text("image")
        // 내용이 하나도 없으면 그릴 것이 없다
        if (layout != InAppLayouts.HTML && title == null && bodyText == null && image == null && buttons.isEmpty()) return null
        return InAppMessage(
            id = id,
            layout = layout,
            title = title,
            body = bodyText,
            image = image,
            html = html,
            background = content.text("background"),
            textColor = content.text("textColor"),
            buttons = buttons,
            closeButton = content.bool("closeButton") ?: true,
            dismissDays = m.obj("frequency")?.int("dismissDays")?.takeIf { it > 0 },
            token = m.text("token"),
        )
    }

    private fun parseButton(b: Map<String, Any?>): InAppButton? {
        val id = b.text("id") ?: return null
        val action = b.obj("action") ?: emptyMap()
        return InAppButton(
            id = id,
            label = b.str("label") ?: "",
            style = b.text("style") ?: "primary",
            actionType = action.text("type") ?: "close",
            actionValue = action.text("value"),
            actionDays = action.int("days")?.takeIf { it > 0 },
        )
    }
}

/** 같은 트리거(kind + name)는 windowMs 안에 다시 조회하지 않는다 */
internal class InAppThrottle(
    private val clock: Clock,
    private val windowMs: Long = 2_000L,
) {
    private val last = HashMap<String, Long>()

    @Synchronized
    fun tryAcquire(kind: String, name: String?): Boolean {
        val key = kind + "\u0000" + (name ?: "")
        val now = clock.now()
        val prev = last[key]
        if (prev != null && now - prev < windowMs) return false
        last[key] = now
        if (last.size > 256) last.entries.removeAll { now - it.value >= windowMs }
        return true
    }

    @Synchronized
    fun clear() = last.clear()
}

/** "다시 보지 않기" — 메시지 ID → 만료 시각(ms), 기기에 저장 */
internal class DismissStore(
    private val store: KeyValueStore,
    private val clock: Clock,
) {
    @Synchronized
    fun dismiss(messageId: String, days: Int) {
        if (days <= 0) return
        val map = load()
        map[messageId] = clock.now() + days * DAY_MS
        save(map)
    }

    @Synchronized
    fun isDismissed(messageId: String): Boolean {
        val until = load()[messageId] ?: return false
        return until > clock.now()
    }

    private fun load(): MutableMap<String, Long> {
        val now = clock.now()
        val out = LinkedHashMap<String, Long>()
        Json.parseObject(store.getString(Keys.INAPP_DISMISSED))?.forEach { (k, v) ->
            val until = (v as? Number)?.toLong() ?: return@forEach
            if (until > now) out[k] = until
        }
        return out
    }

    private fun save(map: Map<String, Long>) {
        store.putString(Keys.INAPP_DISMISSED, Json.stringify(map))
    }

    companion object {
        const val DAY_MS: Long = 24L * 60 * 60 * 1000
    }
}

/** 인앱 버튼 · 브리지 동작을 무엇을 할지로 바꾼 결과 — UI 는 이것만 따른다 */
internal class InAppActionPlan(
    val buttonId: String?,
    val reportClick: Boolean,
    val reportClose: Boolean,
    val dismissDays: Int?,
    val openUrl: String?,
    val requestPush: Boolean,
    val customName: String?,
    val customData: Map<String, Any?>,
    val trackName: String?,
    val trackProps: Map<String, Any?>?,
    val closeView: Boolean,
)

internal object InAppActionPlanner {
    const val DEFAULT_DISMISS_DAYS = 7

    fun forButton(message: InAppMessage, button: InAppButton): InAppActionPlan {
        val value = button.actionValue
        return when (button.actionType) {
            "url", "deeplink" -> plan(button.id, click = true, openUrl = value)
            "close" -> plan(button.id, click = true, close = true)
            "dismiss" -> plan(
                button.id,
                click = true,
                close = true,
                dismissDays = button.actionDays ?: message.dismissDays ?: DEFAULT_DISMISS_DAYS,
            )
            "request_push" -> plan(button.id, click = true, requestPush = true)
            "custom" -> plan(button.id, click = true, customName = value ?: button.id)
            "track" -> plan(button.id, click = true, trackName = value)
            else -> plan(button.id, click = true)
        }
    }

    /** 닫기(X) · 바깥 누름 · 뒤로 가기(메시지마다 다르지 않지만 부르는 쪽 모양을 맞추려고 받는다) */
    @Suppress("UNUSED_PARAMETER")
    fun forClose(message: InAppMessage): InAppActionPlan = plan(null, click = false, close = true)

    // ───────── HTML 인앱 브리지(OneSDKInApp.*) ─────────

    fun forHtmlOpenUrl(url: String): InAppActionPlan = plan(null, click = true, openUrl = url)

    fun forHtmlClose(days: Int?): InAppActionPlan =
        plan(null, click = false, close = true, dismissDays = days?.takeIf { it > 0 })

    fun forHtmlRequestPush(): InAppActionPlan = plan(null, click = true, requestPush = true)

    /** HTML 의 action(name, data) — 화면은 HTML 이 close() 로 직접 닫는다 */
    fun forHtmlAction(name: String, data: Map<String, Any?>): InAppActionPlan = InAppActionPlan(
        buttonId = name,
        reportClick = true,
        reportClose = false,
        dismissDays = null,
        openUrl = null,
        requestPush = false,
        customName = name,
        customData = data,
        trackName = null,
        trackProps = null,
        closeView = false,
    )

    private fun plan(
        buttonId: String?,
        click: Boolean,
        close: Boolean = false,
        dismissDays: Int? = null,
        openUrl: String? = null,
        requestPush: Boolean = false,
        customName: String? = null,
        trackName: String? = null,
    ) = InAppActionPlan(
        buttonId = buttonId,
        reportClick = click,
        reportClose = close,
        dismissDays = dismissDays,
        openUrl = openUrl,
        requestPush = requestPush,
        customName = customName,
        customData = emptyMap(),
        trackName = trackName,
        trackProps = null,
        closeView = true,
    )
}

/** `#RGB` · `#RRGGBB` · `#AARRGGBB` → ARGB 정수(android.graphics.Color 없이) */
internal object ColorParser {
    fun parse(value: String?): Int? {
        val v = value?.trim()?.removePrefix("#") ?: return null
        if (v.isEmpty() || !v.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        val hex = when (v.length) {
            3 -> "FF" + v.map { "$it$it" }.joinToString("")
            6 -> "FF$v"
            8 -> v
            else -> return null
        }
        return hex.toLong(16).toInt()
    }
}

/** HTML 인앱에 `window.OneSDKInApp` 을 넣는다(네이티브 객체는 문자열만 주고받으므로 JSON 으로 감싼다) */
internal object HtmlInjector {
    const val NATIVE_NAME = "__OneSDKInAppNative"

    val SHIM: String = """<script>(function(){var n=window.$NATIVE_NAME;if(!n||window.OneSDKInApp)return;""" +
        """function j(v){try{return JSON.stringify(v===undefined?null:v)}catch(e){return "null"}}""" +
        """window.OneSDKInApp={""" +
        """track:function(name,props){n.track(String(name),j(props||{}))},""" +
        """setTags:function(tags){n.setTags(j(tags||{}))},""" +
        """openUrl:function(url){n.openUrl(String(url))},""" +
        """close:function(days){n.close(typeof days==="number"?days:-1)},""" +
        """requestPush:function(){n.requestPush()},""" +
        """action:function(name,data){n.action(String(name),j(data||{}))}};})();</script>"""

    // <header> · <html-foo> 같은 다른 태그와 헷갈리지 않게 이름 뒤는 공백이나 > 만
    private val HEAD = Regex("<head(\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    private val HTML_TAG = Regex("<html(\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    private val DOCTYPE = Regex("^\\s*<!doctype[^>]*>", RegexOption.IGNORE_CASE)

    fun inject(html: String): String {
        HEAD.find(html)?.let { return html.substring(0, it.range.last + 1) + SHIM + html.substring(it.range.last + 1) }
        HTML_TAG.find(html)?.let { return html.substring(0, it.range.last + 1) + SHIM + html.substring(it.range.last + 1) }
        DOCTYPE.find(html)?.let { return html.substring(0, it.range.last + 1) + SHIM + html.substring(it.range.last + 1) }
        return SHIM + html
    }
}
