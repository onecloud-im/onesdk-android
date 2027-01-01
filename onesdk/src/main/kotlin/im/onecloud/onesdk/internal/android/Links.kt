package im.onecloud.onesdk.internal.android

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import im.onecloud.onesdk.internal.SdkLog
import java.util.Locale

/** 알림 · 인앱에서 주소 · 딥링크 · 앱 열기 */
internal object Links {
    /** 앱이 읽을 수 있게 런처 · 딥링크 Intent 에 넣는 원본 페이로드 */
    const val EXTRA_PAYLOAD = "im.onecloud.onesdk.extra.PAYLOAD"

    private val BLOCKED_SCHEMES = setOf("javascript", "file", "content", "data")

    /**
     * http(s) · 사용자 스킴(myapp://…) 모두 ACTION_VIEW. 앱 자신이 처리할 수 있으면 앱 안에서 먼저 연다.
     * 열었으면 true
     */
    fun open(context: Context, url: String, extras: Map<String, String>? = null, payload: String? = null): Boolean {
        val uri = try {
            Uri.parse(url.trim())
        } catch (e: Exception) {
            return false
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme.isNullOrEmpty() || scheme in BLOCKED_SCHEMES) {
            SdkLog.logger.w("열 수 없는 주소입니다: $url")
            return false
        }
        val base = Intent(Intent.ACTION_VIEW, uri)
        if (context !is Activity) base.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        extras?.forEach { (k, v) -> base.putExtra(k, v) }
        payload?.let { base.putExtra(EXTRA_PAYLOAD, it) }

        val own = Intent(base).setPackage(context.packageName)
        try {
            if (own.resolveActivity(context.packageManager) != null) {
                context.startActivity(own)
                return true
            }
        } catch (e: Exception) {
            SdkLog.logger.d("앱 안에서 열지 못했습니다: $url", e)
        }
        return try {
            context.startActivity(base)
            true
        } catch (e: ActivityNotFoundException) {
            SdkLog.logger.w("이 주소를 열 앱이 없습니다: $url")
            false
        } catch (e: SecurityException) {
            SdkLog.logger.w("주소를 열 권한이 없습니다: $url")
            false
        }
    }

    /** 런처 화면 실행(이미 떠 있으면 앞으로) */
    fun launchApp(context: Context, extras: Map<String, String>? = null, payload: String? = null): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        extras?.forEach { (k, v) -> intent.putExtra(k, v) }
        payload?.let { intent.putExtra(EXTRA_PAYLOAD, it) }
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            SdkLog.logger.w("앱을 열지 못했습니다", e)
            false
        }
    }
}
