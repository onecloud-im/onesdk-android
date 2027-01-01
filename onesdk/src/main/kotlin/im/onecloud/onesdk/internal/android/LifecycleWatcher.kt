package im.onecloud.onesdk.internal.android

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import im.onecloud.onesdk.internal.SdkLog
import java.lang.ref.WeakReference

/**
 * 앱 포그라운드 · 백그라운드(ProcessLifecycleOwner ON_START/ON_STOP)와 현재 Activity 를 지켜본다.
 * ProcessLifecycleOwner 를 쓸 수 없으면(App Startup 을 끈 앱) 시작된 Activity 수로 판단한다.
 */
internal class LifecycleWatcher(
    private val app: Application,
    private val listener: Listener,
    /** SDK 자신의 투명 Activity 처럼 화면 · 현재 Activity 로 치지 않을 것 */
    private val ignore: (Activity) -> Boolean = { false },
) : Application.ActivityLifecycleCallbacks, DefaultLifecycleObserver {

    interface Listener {
        fun onForeground()
        fun onBackground()
        fun onActivityResumed(activity: Activity)
        fun onActivityDestroyed(activity: Activity)
    }

    @Volatile
    var isForeground: Boolean = false
        private set

    @Volatile
    private var current: WeakReference<Activity>? = null

    @Volatile
    private var useFallback = false
    private var startedCount = 0

    /** 지금 보이는(마지막으로 resume 된) Activity */
    val currentActivity: Activity?
        get() = current?.get()?.takeUnless { it.isFinishing }

    /**
     * init() 이 화면이 뜬 뒤에 불린 경우(Flutter · React Native 처럼 앱 코드가 늦게 시작) 이미 resume 된
     * Activity 를 알려 준다. 그 Activity 의 resume 콜백은 다시 오지 않기 때문.
     */
    fun seed(activity: Activity) {
        if (ignore(activity) || activity.isFinishing) return
        if (current?.get() == null) current = WeakReference(activity)
        if (useFallback && startedCount == 0) startedCount = 1
    }

    fun start() {
        app.registerActivityLifecycleCallbacks(this)
        MainThread.run {
            try {
                ProcessLifecycleOwner.get().lifecycle.addObserver(this)
            } catch (t: Throwable) {
                SdkLog.logger.w("ProcessLifecycleOwner 를 쓸 수 없어 Activity 수로 포그라운드를 판단합니다", t)
                useFallback = true
            }
        }
    }

    /** 그만 지켜본다 */
    fun stop() {
        app.unregisterActivityLifecycleCallbacks(this)
        MainThread.run {
            try {
                ProcessLifecycleOwner.get().lifecycle.removeObserver(this)
            } catch (t: Throwable) {
                SdkLog.logger.d("ProcessLifecycleOwner 에서 빼지 못했습니다", t)
            }
        }
    }

    // ───── ProcessLifecycleOwner ─────

    override fun onStart(owner: LifecycleOwner) {
        if (useFallback) return
        enterForeground()
    }

    override fun onStop(owner: LifecycleOwner) {
        if (useFallback) return
        enterBackground()
    }

    private fun enterForeground() {
        if (isForeground) return
        isForeground = true
        listener.onForeground()
    }

    private fun enterBackground() {
        if (!isForeground) return
        isForeground = false
        listener.onBackground()
    }

    // ───── Activity ─────

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

    override fun onActivityStarted(activity: Activity) {
        startedCount++
        if (useFallback && startedCount == 1) enterForeground()
    }

    override fun onActivityResumed(activity: Activity) {
        if (ignore(activity)) return
        current = WeakReference(activity)
        listener.onActivityResumed(activity)
    }

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivityStopped(activity: Activity) {
        startedCount = (startedCount - 1).coerceAtLeast(0)
        if (useFallback && startedCount == 0 && !activity.isChangingConfigurations) enterBackground()
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) {
        if (current?.get() === activity) current = null
        listener.onActivityDestroyed(activity)
    }
}
