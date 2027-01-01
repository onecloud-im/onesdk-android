package im.onecloud.onesdk.internal.android

import android.webkit.JavascriptInterface
import im.onecloud.onesdk.internal.BridgeDispatcher
import im.onecloud.onesdk.internal.Json
import im.onecloud.onesdk.internal.SdkInfo

/**
 * `OneSDK.attachWebView(webView)` 가 넣는 JS 인터페이스 `window.OneSDKBridge`.
 * 앱 안 웹페이지의 웹 SDK 가 이것을 찾으면 사용자 · 이벤트 · 태그 · 프로필 · 동의 · 푸시 호출을 네이티브로 넘긴다.
 * JS 인터페이스는 문자열 · 숫자 · 불리언만 받으므로 객체는 JSON 문자열로 넘긴다.
 * (JS 쪽에서 부르는 스레드는 WebView 의 백그라운드 스레드 — SDK 공개 메서드는 스레드 안전)
 */
internal class WebViewBridge(private val dispatcher: BridgeDispatcher, private val deviceId: () -> String?, private val userId: () -> String?) {
    @JavascriptInterface
    fun setUserId(userId: String?) = dispatcher.setUserId(userId)

    @JavascriptInterface
    fun track(name: String?, propsJson: String?) = dispatcher.track(name, propsJson)

    @JavascriptInterface
    fun setTags(tagsJson: String?) = dispatcher.setTags(tagsJson)

    @JavascriptInterface
    fun updateTags(opsJson: String?) = dispatcher.updateTags(opsJson)

    @JavascriptInterface
    fun setProfile(profileJson: String?) = dispatcher.setProfile(profileJson)

    @JavascriptInterface
    fun setConsent(channel: String?, granted: Boolean) = dispatcher.setConsent(channel, granted)

    @JavascriptInterface
    fun showInApp(trigger: String?) = dispatcher.showInApp(trigger)

    @JavascriptInterface
    fun trackScreen(name: String?, propsJson: String?) = dispatcher.trackScreen(name, propsJson)

    @JavascriptInterface
    fun removeTags(keysJson: String?) = dispatcher.removeTags(keysJson)

    @JavascriptInterface
    fun setPushSubscribed(subscribed: Boolean) = dispatcher.setPushSubscribed(subscribed)

    @JavascriptInterface
    fun requestPushPermission() = dispatcher.requestPushPermission()

    /** 웹 SDK 방식 `{"method":"track","args":["…",{…}]}` 또는 `{"method":"track","args":{"name":"…","props":{…}}}` */
    @JavascriptInterface
    fun postMessage(message: String?) = dispatcher.postMessage(message)

    @JavascriptInterface
    fun getDeviceId(): String? = deviceId()

    @JavascriptInterface
    fun getUserId(): String? = userId()

    @JavascriptInterface
    fun getPlatform(): String = SdkInfo.PLATFORM

    @JavascriptInterface
    fun getVersion(): String = SdkInfo.VERSION

    /** 웹 SDK 가 브리지 여부 · 기능을 확인할 때: `{"platform":"android","version":"1.0.0","methods":[…]}` */
    @JavascriptInterface
    fun getInfo(): String = Json.stringify(
        linkedMapOf(
            "platform" to SdkInfo.PLATFORM,
            "version" to SdkInfo.VERSION,
            "methods" to listOf(
                "setUserId", "track", "trackScreen", "setTags", "updateTags", "removeTags", "setProfile", "setConsent",
                "setPushSubscribed", "requestPushPermission", "showInApp", "postMessage",
            ),
        ),
    )

    companion object {
        const val NAME = "OneSDKBridge"
    }
}

/** HTML 인앱 안의 네이티브 객체(`__OneSDKInAppNative`) — HtmlInjector 의 `OneSDKInApp` 이 감싼다 */
internal class HtmlInAppBridge(private val listener: Listener) {
    interface Listener {
        fun onTrack(name: String, props: Map<String, Any?>?)
        fun onSetTags(tags: Map<String, Any?>)
        fun onOpenUrl(url: String)
        fun onClose(days: Int?)
        fun onRequestPush()
        fun onAction(name: String, data: Map<String, Any?>)
    }

    @JavascriptInterface
    fun track(name: String?, propsJson: String?) {
        if (name.isNullOrBlank()) return
        val props = Json.parseObject(propsJson)
        MainThread.post { listener.onTrack(name, props) }
    }

    @JavascriptInterface
    fun setTags(tagsJson: String?) {
        val tags = Json.parseObject(tagsJson) ?: return
        MainThread.post { listener.onSetTags(tags) }
    }

    @JavascriptInterface
    fun openUrl(url: String?) {
        if (url.isNullOrBlank()) return
        MainThread.post { listener.onOpenUrl(url) }
    }

    @JavascriptInterface
    fun close(days: Int) {
        MainThread.post { listener.onClose(days.takeIf { it > 0 }) }
    }

    @JavascriptInterface
    fun requestPush() {
        MainThread.post { listener.onRequestPush() }
    }

    @JavascriptInterface
    fun action(name: String?, dataJson: String?) {
        if (name.isNullOrBlank()) return
        val data = Json.parseObject(dataJson) ?: emptyMap()
        MainThread.post { listener.onAction(name, data) }
    }
}
