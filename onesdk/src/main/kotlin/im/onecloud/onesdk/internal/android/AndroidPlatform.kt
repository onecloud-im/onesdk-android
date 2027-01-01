package im.onecloud.onesdk.internal.android

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import im.onecloud.onesdk.internal.KeyValueStore
import im.onecloud.onesdk.internal.SdkInfo
import im.onecloud.onesdk.internal.SdkLog
import java.util.Locale
import java.util.TimeZone

/** SharedPreferences 저장소 */
internal class SharedPrefsStore(private val prefs: SharedPreferences) : KeyValueStore {
    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String?) {
        prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }

    override fun getLong(key: String, default: Long): Long = try {
        prefs.getLong(key, default)
    } catch (e: ClassCastException) {
        default
    }

    override fun putLong(key: String, value: Long) {
        prefs.edit().putLong(key, value).apply()
    }

    override fun getBoolean(key: String, default: Boolean): Boolean = try {
        prefs.getBoolean(key, default)
    } catch (e: ClassCastException) {
        default
    }

    override fun putBoolean(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
    }

    companion object {
        const val NAME = "im.onecloud.onesdk"

        fun from(context: Context): SharedPrefsStore =
            SharedPrefsStore(context.getSharedPreferences(NAME, Context.MODE_PRIVATE))
    }
}

/** 앱 · 기기 정보(`/v1/sdk/init` 의 app · device) */
internal object DeviceInfo {
    fun app(context: Context): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        try {
            val info = packageInfo(context)
            m["version"] = info.versionName
            val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
            m["build"] = code.toString()
        } catch (e: Exception) {
            SdkLog.logger.d("앱 버전을 읽지 못했습니다", e)
        }
        m["bundleId"] = context.packageName
        return m
    }

    fun device(): Map<String, Any?> = linkedMapOf(
        "os" to "Android",
        "osVersion" to Build.VERSION.RELEASE,
        "model" to Build.MODEL,
        "manufacturer" to Build.MANUFACTURER,
        "locale" to Locale.getDefault().toLanguageTag(),
        "timezone" to TimeZone.getDefault().id,
    )

    fun userAgent(wrapper: String?): String {
        val extra = if (wrapper.isNullOrEmpty()) "" else "; $wrapper"
        return "${SdkInfo.NAME}/${SdkInfo.VERSION} (Android ${Build.VERSION.RELEASE}; ${Build.MODEL}$extra)"
    }

    private fun packageInfo(context: Context): PackageInfo =
        if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
}

/** 메인 스레드 실행 — 핸들러 · UI 는 여기서 */
internal object MainThread {
    private val handler by lazy { Handler(Looper.getMainLooper()) }

    fun isMain(): Boolean = Looper.myLooper() == Looper.getMainLooper()

    fun post(block: () -> Unit) {
        handler.post { runSafely(block) }
    }

    fun postDelayed(delayMs: Long, block: () -> Unit) {
        handler.postDelayed({ runSafely(block) }, delayMs)
    }

    /** 메인 스레드면 바로, 아니면 넘긴다 */
    fun run(block: () -> Unit) {
        if (isMain()) runSafely(block) else post(block)
    }

    private fun runSafely(block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            SdkLog.logger.e("OneSDK 메인 스레드 작업 오류", t)
        }
    }
}
