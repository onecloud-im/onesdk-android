package im.onecloud.onesdk.internal.android

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.core.app.NotificationManagerCompat
import im.onecloud.onesdk.OneSDK
import im.onecloud.onesdk.internal.OmPushParser
import im.onecloud.onesdk.internal.SdkLog

/**
 * 알림 클릭 트램펄린(투명, 화면에 남지 않음).
 * 열림 보고(notification_opened) → 열림 핸들러 → 주소 · 딥링크 열기, 없으면 앱 실행.
 */
internal class OneSDKNotificationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            try {
                handle(intent)
            } catch (t: Throwable) {
                SdkLog.logger.e("알림 열기 처리 중 오류", t)
            }
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun handle(intent: Intent?) {
        if (intent == null) return
        val raw = intent.getStringExtra(OpenIntents.EXTRA_PAYLOAD)
        val actionId = intent.getStringExtra(OpenIntents.EXTRA_ACTION_ID)
        val url = intent.getStringExtra(OpenIntents.EXTRA_URL)
        val tag = intent.getStringExtra(OpenIntents.EXTRA_TAG)

        // 버튼을 누른 경우는 자동으로 사라지지 않으므로 직접 지운다
        if (tag != null) NotificationManagerCompat.from(this).cancel(tag, NotificationRenderer.NOTIFICATION_ID)

        val push = OmPushParser.parse(raw)
        if (push != null) OneSDK.notificationOpened(applicationContext, push, actionId)

        val opened = url != null && Links.open(this, url, push?.data, raw)
        if (!opened) Links.launchApp(this, push?.data, raw)
    }
}
