package im.onecloud.onesdk.internal.android

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import im.onecloud.onesdk.chat.ChatUpload
import im.onecloud.onesdk.internal.Cancelable
import im.onecloud.onesdk.internal.Clock
import im.onecloud.onesdk.internal.HttpResponse
import im.onecloud.onesdk.internal.SdkLog
import im.onecloud.onesdk.internal.TaskRunner
import im.onecloud.onesdk.internal.WallClock
import im.onecloud.onesdk.internal.chat.ChatPlatform
import im.onecloud.onesdk.internal.chat.ChatSocket
import im.onecloud.onesdk.internal.chat.OkHttpChat

/** 메인 스레드. 이미 메인 스레드면 바로 실행한다 */
internal object MainRunner : TaskRunner {
    private val handler by lazy { Handler(Looper.getMainLooper()) }

    override fun post(task: () -> Unit) = MainThread.run(task)

    override fun postDelayed(delayMs: Long, task: () -> Unit): Cancelable {
        val r = Runnable { MainThread.run(task) }
        handler.postDelayed(r, delayMs)
        return Cancelable { handler.removeCallbacks(r) }
    }
}

/** 채팅이 쓰는 Android 기능 — OkHttp, 앱 포그라운드, 네트워크 변화 */
internal class AndroidChatPlatform(context: Context) : ChatPlatform {
    private val app: Context = context.applicationContext ?: context
    private val net = OkHttpChat(DeviceInfo.userAgent(null))

    override val clock: Clock = WallClock
    override val ui: TaskRunner = MainRunner

    override fun random(): Double = Math.random()

    override fun background(task: () -> Unit) = net.background(task)

    override fun http(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse =
        net.http(method, url, headers, body)

    override fun upload(url: String, headers: Map<String, String>, file: ChatUpload, onProgress: (Double) -> Unit): Int =
        net.upload(url, headers, file, onProgress)

    override fun socket(url: String, listener: ChatSocket.Listener): ChatSocket = net.socket(url, listener)

    override fun watch(onWake: () -> Unit): Cancelable {
        val lifecycle = (app as? Application)?.let { LifecycleWatcher(it, Foreground(onWake)) }
        lifecycle?.start()
        val network = watchNetwork(onWake)
        return Cancelable {
            lifecycle?.stop()
            network?.cancel()
        }
    }

    private class Foreground(private val onWake: () -> Unit) : LifecycleWatcher.Listener {
        override fun onForeground() = onWake()
        override fun onBackground() = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    /** 매니페스트에서 권한을 뺀 앱이면 지켜보지 않는다 — 그래도 늦어도 20초 안에 다시 붙는다 */
    @SuppressLint("MissingPermission")
    private fun watchNetwork(onWake: () -> Unit): Cancelable? = try {
        val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onWake()
        }
        if (Build.VERSION.SDK_INT >= 24) {
            manager.registerDefaultNetworkCallback(callback)
        } else {
            manager.registerNetworkCallback(
                NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                callback,
            )
        }
        Cancelable {
            try {
                manager.unregisterNetworkCallback(callback)
            } catch (e: IllegalArgumentException) {
                SdkLog.logger.d("네트워크 콜백을 빼지 못했습니다", e)
            }
        }
    } catch (e: RuntimeException) {
        SdkLog.logger.w("네트워크 변화를 지켜볼 수 없습니다", e)
        null
    }
}
