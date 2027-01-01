package im.onecloud.onesdk.internal

import im.onecloud.onesdk.NotificationButton
import im.onecloud.onesdk.OneSDKNotification

internal class OmButton(val id: String, val label: String, val url: String?)

/** 푸시 페이로드 `om`(api.md 2절). 서버가 빠뜨린 필드는 null */
internal class OmPush(
    val version: Int,
    val deliveryId: String?,
    /** 서명 토큰 `k` — 영수증 · notification_opened 에 그대로 */
    val token: String?,
    val title: String?,
    val body: String?,
    val subtitle: String?,
    val image: String?,
    val icon: String?,
    val url: String?,
    val buttons: List<OmButton>,
    val channel: String?,
    val sound: String?,
    val tag: String?,
    val data: Map<String, String>,
    /** 원본 JSON — 트램펄린 Intent 로 그대로 넘긴다 */
    val raw: String,
) {
    fun toPublic(actionId: String?): OneSDKNotification = OneSDKNotification(
        deliveryId = deliveryId,
        title = title,
        body = body,
        subtitle = subtitle,
        imageUrl = image,
        url = actionId?.let { id -> buttons.firstOrNull { it.id == id }?.url } ?: url,
        actionId = actionId,
        buttons = buttons.map { NotificationButton(it.id, it.label, it.url) },
        data = data,
        tag = tag,
        channelId = channel,
    )
}

internal object OmPushParser {
    const val DATA_KEY = "om"
    const val MAX_BUTTONS = 3

    /** FCM 데이터 메시지(`data.om` = JSON 문자열) → OmPush. OneMessage 메시지가 아니면 null */
    fun fromData(data: Map<String, String>?): OmPush? = parse(data?.get(DATA_KEY))

    fun parse(json: String?): OmPush? {
        val m = Json.parseObject(json) ?: return null
        val buttons = m.list("btn").orEmpty().mapNotNull { b ->
            @Suppress("UNCHECKED_CAST")
            val bm = b as? Map<String, Any?> ?: return@mapNotNull null
            val id = bm.text("id") ?: return@mapNotNull null
            OmButton(id, bm.str("l") ?: id, bm.text("u"))
        }.take(MAX_BUTTONS)
        val data = LinkedHashMap<String, String>()
        m.obj("data")?.forEach { (k, v) ->
            if (v != null) data[k] = if (v is String) v else Json.stringify(v)
        }
        return OmPush(
            version = m.int("v") ?: 1,
            deliveryId = m.text("d"),
            token = m.text("k"),
            title = m.text("t"),
            body = m.text("b"),
            subtitle = m.text("st"),
            image = m.text("img"),
            icon = m.text("ic"),
            url = m.text("u"),
            buttons = buttons,
            channel = m.text("ch"),
            sound = m.text("snd"),
            tag = m.text("tag"),
            data = data,
            raw = json!!,
        )
    }
}
