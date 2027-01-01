package im.onecloud.onesdk.internal.android

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import im.onecloud.onesdk.internal.SdkLog

/** Android 13+ POST_NOTIFICATIONS 요청 — 앱 Activity 를 건드리지 않도록 투명 Activity 에서 요청한다 */
internal class OneSDKPermissionActivity : Activity() {
    private var completed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // 다시 만들어졌으면 결과는 onRequestPermissionsResult 로 온다
        if (Build.VERSION.SDK_INT < 33) {
            finishWith(PermissionRequests.isGranted(this))
            return
        }
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_CODE)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_CODE) return
        finishWith(grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED)
    }

    override fun onDestroy() {
        // 결과 없이 닫히면(시스템이 정리 등) 현재 상태로 끝낸다
        if (!completed && isFinishing) PermissionRequests.complete(PermissionRequests.isGranted(this))
        super.onDestroy()
    }

    private fun finishWith(granted: Boolean) {
        if (!completed) {
            completed = true
            PermissionRequests.complete(granted)
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private companion object {
        const val REQUEST_CODE = 0x0E5D
    }
}

/** 권한 요청 대기열 — 동시에 여러 번 불러도 시스템 창은 하나 */
internal object PermissionRequests {
    private val callbacks = ArrayList<(Boolean) -> Unit>()
    private var inFlight = false

    fun isGranted(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

    /** 결과는 메인 스레드에서. onAsk 는 시스템 창을 실제로 띄울 때 한 번 불린다 */
    fun request(activity: Activity, onAsk: () -> Unit, callback: (Boolean) -> Unit) {
        val context = activity.applicationContext
        if (isGranted(context)) {
            MainThread.post { callback(true) }
            return
        }
        if (Build.VERSION.SDK_INT < 33) {
            // Android 12 이하는 요청할 권한이 없다(설정에서 알림을 끈 상태)
            MainThread.post { callback(false) }
            return
        }
        synchronized(this) {
            callbacks.add(callback)
            if (inFlight) return
            inFlight = true
        }
        onAsk()
        try {
            activity.startActivity(
                Intent(activity, OneSDKPermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION),
            )
        } catch (t: Throwable) {
            SdkLog.logger.w("알림 권한 화면을 열지 못했습니다", t)
            complete(false)
        }
    }

    fun complete(granted: Boolean) {
        val list = synchronized(this) {
            inFlight = false
            ArrayList(callbacks).also { callbacks.clear() }
        }
        MainThread.post { list.forEach { it(granted) } }
    }
}
