package im.onecloud.onesdk

import java.util.concurrent.atomic.AtomicBoolean

/** 알림 버튼 */
public class NotificationButton internal constructor(
    public val id: String,
    public val label: String,
    public val url: String?,
) {
    public fun toMap(): Map<String, Any?> = linkedMapOf("id" to id, "label" to label, "url" to url)

    override fun toString(): String = "NotificationButton(id=$id, label=$label, url=$url)"
}

/** OneMessage 푸시 알림(페이로드 `om`) 정보 */
public class OneSDKNotification internal constructor(
    /** 발송 건 ID(`d`) */
    public val deliveryId: String?,
    public val title: String?,
    public val body: String?,
    public val subtitle: String?,
    public val imageUrl: String?,
    /** 누르면 열 주소 · 딥링크(`u`) */
    public val url: String?,
    /** 눌린 버튼 ID — 본문을 눌렀으면 null */
    public val actionId: String?,
    public val buttons: List<NotificationButton>,
    /** 발송 때 넣은 사용자 데이터 */
    public val data: Map<String, String>,
    public val tag: String?,
    public val channelId: String?,
) {
    /** 래퍼 SDK(Flutter · React Native)로 넘길 때 쓰는 모양 */
    public fun toMap(): Map<String, Any?> = linkedMapOf(
        "deliveryId" to deliveryId,
        "title" to title,
        "body" to body,
        "subtitle" to subtitle,
        "imageUrl" to imageUrl,
        "url" to url,
        "actionId" to actionId,
        "buttons" to buttons.map { it.toMap() },
        "data" to data,
        "tag" to tag,
        "channelId" to channelId,
    )

    override fun toString(): String =
        "OneSDKNotification(deliveryId=$deliveryId, title=$title, url=$url, actionId=$actionId, data=$data)"
}

/**
 * 앱이 앞에 있을 때 받은 알림. 핸들러가 [display] 를 불러야 알림이 표시된다
 * (핸들러를 등록하지 않았으면 SDK 가 바로 표시한다).
 */
public class NotificationReceivedEvent internal constructor(
    public val notification: OneSDKNotification,
    private val onDisplay: () -> Unit,
) {
    private val displayed = AtomicBoolean(false)

    /** 알림을 표시한다(여러 번 불러도 한 번만). 어느 스레드에서 불러도 된다 */
    public fun display() {
        if (displayed.compareAndSet(false, true)) onDisplay()
    }
}

/** 인앱 메시지의 `custom` 버튼 · HTML `OneSDKInApp.action(name, data)` */
public class InAppAction internal constructor(
    public val messageId: String,
    /** 버튼 ID(HTML action 은 이름과 같다) */
    public val buttonId: String?,
    /** 버튼 action.value 또는 HTML action 이름 */
    public val name: String,
    public val data: Map<String, Any?>,
) {
    public fun toMap(): Map<String, Any?> = linkedMapOf(
        "messageId" to messageId,
        "buttonId" to buttonId,
        "name" to name,
        "data" to data,
    )

    override fun toString(): String = "InAppAction(messageId=$messageId, buttonId=$buttonId, name=$name, data=$data)"
}

/** 알림을 눌렀을 때(메인 스레드) */
public fun interface NotificationOpenedHandler {
    public fun onNotificationOpened(notification: OneSDKNotification)
}

/** 앱이 앞에 있을 때 알림을 받았을 때(메인 스레드) — `event.display()` 를 불러야 표시 */
public fun interface NotificationReceivedHandler {
    public fun onNotificationReceived(event: NotificationReceivedEvent)
}

/** 인앱 `custom` 동작(메인 스레드) */
public fun interface InAppActionHandler {
    public fun onInAppAction(action: InAppAction)
}

/** 알림 권한 요청 결과(메인 스레드) */
public fun interface PushPermissionCallback {
    public fun onResult(granted: Boolean)
}
