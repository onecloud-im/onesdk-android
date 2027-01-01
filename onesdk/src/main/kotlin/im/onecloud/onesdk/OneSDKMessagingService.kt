package im.onecloud.onesdk

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * SDK 매니페스트에 들어 있는 FCM 수신 서비스(앱에서 따로 선언할 필요 없음).
 * - 새 토큰 → OneMessage 에 등록
 * - OneMessage 메시지(`data.om`) → 알림 표시 · 수신 보고
 *
 * 다른 푸시도 함께 받는다면 이 클래스를 상속해 [onUnhandledMessage] · [onNewPushToken] 을 덮어쓰고,
 * 앱 매니페스트에 하위 클래스를 MESSAGING_EVENT 서비스로 선언한다(README 참고).
 */
public open class OneSDKMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        OneSDK.setPushTokenFromService(applicationContext, token)
        onNewPushToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        if (!OneSDK.handleRemoteMessage(this, message)) onUnhandledMessage(message)
    }

    /** OneMessage 가 아닌 메시지 */
    public open fun onUnhandledMessage(message: RemoteMessage) {}

    /** 새 FCM 토큰(OneSDK 에는 이미 등록됨) */
    public open fun onNewPushToken(token: String) {}
}
