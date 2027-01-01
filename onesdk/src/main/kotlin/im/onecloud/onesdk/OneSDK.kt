package im.onecloud.onesdk

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.webkit.WebView
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.RemoteMessage
import im.onecloud.onesdk.internal.ApiClient
import im.onecloud.onesdk.internal.BridgeDispatcher
import im.onecloud.onesdk.internal.BridgeTarget
import im.onecloud.onesdk.internal.CallGate
import im.onecloud.onesdk.internal.Engine
import im.onecloud.onesdk.internal.EventQueue
import im.onecloud.onesdk.internal.ExecutorRunner
import im.onecloud.onesdk.internal.HttpTransport
import im.onecloud.onesdk.internal.Identity
import im.onecloud.onesdk.internal.InAppActionPlan
import im.onecloud.onesdk.internal.InAppMessage
import im.onecloud.onesdk.internal.KeyValueStore
import im.onecloud.onesdk.internal.Keys
import im.onecloud.onesdk.internal.OmPush
import im.onecloud.onesdk.internal.OmPushParser
import im.onecloud.onesdk.internal.PlatformHooks
import im.onecloud.onesdk.internal.ReceiptSender
import im.onecloud.onesdk.internal.SdkLog
import im.onecloud.onesdk.internal.UrlConnectionTransport
import im.onecloud.onesdk.internal.UuidGenerator
import im.onecloud.onesdk.internal.Validation
import im.onecloud.onesdk.internal.WallClock
import im.onecloud.onesdk.internal.android.DeviceInfo
import im.onecloud.onesdk.internal.android.ImageLoader
import im.onecloud.onesdk.internal.android.InAppPresenter
import im.onecloud.onesdk.internal.android.LifecycleWatcher
import im.onecloud.onesdk.internal.android.Links
import im.onecloud.onesdk.internal.android.MainThread
import im.onecloud.onesdk.internal.android.NotificationRenderer
import im.onecloud.onesdk.internal.android.OneSDKNotificationActivity
import im.onecloud.onesdk.internal.android.OneSDKPermissionActivity
import im.onecloud.onesdk.internal.android.PermissionRequests
import im.onecloud.onesdk.internal.android.SharedPrefsStore
import im.onecloud.onesdk.internal.android.WebViewBridge
import java.io.File

/**
 * OneSDK for Android — OneMessage 앱 푸시(FCM) · 인앱 메시지 · 이벤트 수집.
 *
 * ```kotlin
 * class App : Application() {
 *     override fun onCreate() {
 *         super.onCreate()
 *         OneSDK.init(this, "omk_pub_…")
 *     }
 * }
 * ```
 * - 모든 메서드는 아무 스레드에서 불러도 안전하다(내부 직렬 실행기). 핸들러 · 콜백은 메인 스레드에서 불린다.
 * - init() 전에 부른 메서드는 쌓였다가 init() 뒤에 실행된다(예외를 던지지 않는다).
 */
public object OneSDK {
    /** SDK 버전 */
    public const val VERSION: String = BuildConfig.SDK_VERSION

    private const val MAX_PENDING_OPENED = 10

    private val log get() = SdkLog.logger
    private val gate = CallGate()
    private val lock = Any()

    /** init 없이도(푸시 수신 · 알림 열림) 필요한 것 */
    private class Base(
        val app: Context,
        val store: KeyValueStore,
        val transport: HttpTransport,
        val receipts: ReceiptSender,
    )

    // Application 컨텍스트만 잡는다(Activity 아님)
    @SuppressLint("StaticFieldLeak")
    @Volatile private var base: Base? = null
    @Volatile private var config: OneSDKConfig? = null
    @Volatile private var engine: Engine? = null
    @Volatile private var netRunner: ExecutorRunner? = null
    @Volatile private var lifecycle: LifecycleWatcher? = null
    @Volatile private var presenter: InAppPresenter? = null
    @Volatile private var initialized = false

    @Volatile private var openedHandler: NotificationOpenedHandler? = null
    @Volatile private var receivedHandler: NotificationReceivedHandler? = null
    @Volatile private var inAppActionHandler: InAppActionHandler? = null
    private val pendingOpened = ArrayList<OneSDKNotification>()

    @Volatile private var inAppPaused = false
    @Volatile private var pushPromptPending = false

    // ───────────────────────── 초기화 ─────────────────────────

    /**
     * SDK 를 시작한다. `Application.onCreate()` 에서 한 번 부른다.
     * @param clientKey 콘솔 > 연동의 클라이언트 키(`omk_pub_…`). 서버 키(`omk_srv_…`)는 앱에 넣지 말 것
     */
    @JvmStatic
    @JvmOverloads
    public fun init(context: Context, clientKey: String, config: OneSDKConfig = OneSDKConfig.defaults()) {
        log.level = config.logLevel
        val key = clientKey.trim()
        if (key.startsWith("omk_srv_")) {
            log.e("서버 키(omk_srv_…)는 앱에 넣으면 안 됩니다 — 콘솔 > 연동의 클라이언트 키(omk_pub_…)를 쓰세요")
            return
        }
        if (key.isEmpty()) {
            log.e("클라이언트 키가 비었습니다")
            return
        }
        if (!key.startsWith("omk_pub_")) log.w("클라이언트 키 형식(omk_pub_…)이 아닙니다 — 키를 확인하세요")
        synchronized(lock) {
            if (initialized) {
                log.w("OneSDK.init() 은 한 번만 부르세요 — 두 번째 호출은 무시합니다")
                return
            }
            initialized = true
        }

        val b = ensureBase(context)
        this.config = config
        b.store.putString(Keys.ENDPOINT, config.endpoint)
        Identity.ensureDeviceId(b.store, UuidGenerator)

        val state = ExecutorRunner("OneSDK")
        val net = ExecutorRunner("OneSDK-net")
        netRunner = net
        val api = ApiClient(b.transport, { config.endpoint }, key, { DeviceInfo.userAgent(config.wrapper) })
        presenter = InAppPresenter(presenterCallbacks)

        state.post {
            val queue = EventQueue(File(File(b.app.filesDir, "onesdk"), "queue.jsonl"), config.maxQueueSize)
            val e = Engine(config, b.store, queue, api, net, AndroidHooks(b.app), receipts = b.receipts)
            e.inAppPaused = inAppPaused
            engine = e
            // init() 전에 쌓인 호출을 먼저 반영하고(setUserId · optOut …) 그 뒤에 시작
            gate.open(state)
            state.post { e.start() }
        }

        pushPromptPending = config.requestPushOnInit
        val application = b.app as? Application
        if (application != null) {
            val watcher = LifecycleWatcher(application, lifecycleListener) { isInternalActivity(it) }
            lifecycle = watcher
            // Activity 로 부르면(화면이 뜬 뒤 초기화하는 래퍼 SDK) 그 화면을 현재 화면으로 — resume 콜백이 다시 오지 않는다
            (context as? Activity)?.let { activity ->
                watcher.seed(activity)
                if (pushPromptPending) {
                    pushPromptPending = false
                    MainThread.post { requestPushPermission(activity, null) }
                }
            }
            watcher.start()
        } else {
            log.w("Application 컨텍스트가 아니라 세션 · 화면 자동 수집과 인앱 표시를 쓸 수 없습니다")
        }
        NotificationRenderer.ensureDefaultChannel(b.app)
        fetchPushToken()
        log.i("OneSDK $VERSION 시작(endpoint=${config.endpoint})")
    }

    /** init() 을 불렀는지 */
    @JvmStatic
    public fun isInitialized(): Boolean = initialized

    private fun ensureBase(context: Context): Base {
        base?.let { return it }
        synchronized(lock) {
            base?.let { return it }
            val app = context.applicationContext ?: context
            val store = SharedPrefsStore.from(app)
            val transport = UrlConnectionTransport()
            val receiptApi = ApiClient(
                transport,
                { store.getString(Keys.ENDPOINT) ?: OneSDKConfig.DEFAULT_ENDPOINT },
                null,
                { DeviceInfo.userAgent(config?.wrapper) },
            )
            val created = Base(app, store, transport, ReceiptSender(store, receiptApi, WallClock))
            base = created
            return created
        }
    }

    private inline fun withEngine(crossinline block: (Engine) -> Unit) {
        gate.submit { engine?.let { block(it) } }
    }

    // ───────────────────────── 사용자 ─────────────────────────

    /** 사용자 ID 를 저장한다. 회원 연결은 서버의 POST /v1/device-identity 로만 된다. null 이면 기기를 새 익명 사용자로 되돌린다 */
    @JvmStatic
    public fun setUserId(userId: String?) {
        val v = userId?.trim()?.takeIf { it.isNotEmpty() }
        base?.store?.putString(Keys.USER_ID, v)
        withEngine { it.setUserId(v) }
    }

    @JvmStatic
    public fun getUserId(): String? = base?.store?.getString(Keys.USER_ID)

    /** 기기 ID(UUID v4, 앱을 지우기 전까지 유지). init() 전이면 null */
    @JvmStatic
    public fun getDeviceId(): String? = base?.store?.getString(Keys.DEVICE_ID)

    /** 표준 프로필. 회원과 연결된 기기에서는 적용되지 않는다(서버 API 로 저장) */
    @JvmStatic
    public fun setProfile(profile: Profile) {
        val set = profile.toMap()
        withEngine { it.setProfile(set) }
    }

    /** 각 키를 지정한다(값이 null 이면 지운다) */
    @JvmStatic
    public fun setTags(tags: Map<String, Any?>) {
        val ops = TagOperations.fromMap(tags).ops
        withEngine { it.updateTags(ops) }
    }

    @JvmStatic
    public fun updateTags(operations: TagOperations) {
        val ops = operations.ops
        withEngine { it.updateTags(ops) }
    }

    @JvmStatic
    public fun removeTags(keys: Collection<String>) {
        val builder = TagOperations.builder()
        keys.forEach { builder.unset(it) }
        val ops = builder.build().ops
        withEngine { it.updateTags(ops) }
    }

    @JvmStatic
    public fun removeTags(vararg keys: String): Unit = removeTags(keys.asList())

    // ───────────────────────── 이벤트 ─────────────────────────

    /** 행동 이벤트. 이름 규칙(영문 · 숫자 · `_` `-` `.`, 128자)을 어기면 경고 후 버린다. `$` 로 시작하는 이름은 SDK 예약 */
    @JvmStatic
    @JvmOverloads
    public fun track(name: String, properties: Map<String, Any?>? = null) {
        val props = Validation.sanitizeProps(properties)
        withEngine { it.track(name, props) }
    }

    /**
     * 화면 조회(`$screen`)를 직접 보낸다 — Activity 하나에 화면이 여럿인 앱(Compose · Fragment · Flutter)용.
     * 화면 이동 인앱 트리거도 함께 확인한다.
     */
    @JvmStatic
    @JvmOverloads
    public fun trackScreen(name: String, properties: Map<String, Any?>? = null) {
        val props = Validation.sanitizeProps(properties)
        withEngine { it.trackScreen(name, props) }
    }

    /** `product_viewed` */
    @JvmStatic
    public fun trackProductViewed(product: Product): Unit = track(CommerceEvents.PRODUCT_VIEWED, product.toProps())

    /** `cart_item_added` */
    @JvmStatic
    public fun trackCartItemAdded(item: Product): Unit = track(CommerceEvents.CART_ITEM_ADDED, item.toProps())

    /** `checkout_started` */
    @JvmStatic
    public fun trackCheckoutStarted(order: Order): Unit = track(CommerceEvents.CHECKOUT_STARTED, order.toProps())

    /** `order_completed` — 전환 · 매출 집계 기준 */
    @JvmStatic
    public fun trackOrderCompleted(order: Order): Unit = track(CommerceEvents.ORDER_COMPLETED, order.toProps())

    /** 마케팅 수신 동의 */
    @JvmStatic
    public fun setConsent(channel: ConsentChannel, granted: Boolean): Unit = setConsent(channel.value, granted)

    /** 마케팅 수신 동의(`push` · `sms` · `kakao` · `email` · `night`) */
    @JvmStatic
    public fun setConsent(channel: String, granted: Boolean) {
        withEngine { it.setConsent(channel, granted) }
    }

    // ───────────────────────── 푸시 ─────────────────────────

    /**
     * 알림 권한 요청(Android 13+ POST_NOTIFICATIONS). 이미 허용됐으면 바로 true.
     * Android 12 이하는 요청할 권한이 없어 현재 상태(설정의 알림 켜짐 여부)를 돌려준다.
     */
    @JvmStatic
    @JvmOverloads
    public fun requestPushPermission(activity: Activity, callback: PushPermissionCallback? = null) {
        val b = ensureBase(activity)
        PermissionRequests.request(activity, onAsk = { b.store.putBoolean(Keys.PERMISSION_ASKED, true) }) { granted ->
            val status = permissionStatus(b)
            withEngine { it.reportPermission(status) }
            if (granted) fetchPushToken()
            if (callback != null) {
                try {
                    callback.onResult(granted)
                } catch (t: Throwable) {
                    log.e("알림 권한 콜백 오류", t)
                }
            }
        }
    }

    /** 알림 권한 + 앱 안 "알림 받기" 설정 + 토큰이 모두 있으면 true */
    @JvmStatic
    public fun isPushEnabled(): Boolean {
        val b = base ?: return false
        return NotificationManagerCompat.from(b.app).areNotificationsEnabled() &&
            b.store.getBoolean(Keys.PUSH_SUBSCRIBED, true) &&
            !b.store.getString(Keys.PUSH_TOKEN).isNullOrEmpty()
    }

    /** 앱 안 "알림 받기" 설정 */
    @JvmStatic
    public fun setPushSubscribed(subscribed: Boolean) {
        base?.store?.putBoolean(Keys.PUSH_SUBSCRIBED, subscribed)
        withEngine { it.setPushSubscribed(subscribed) }
    }

    /** 앱이 FCM 을 직접 다룰 때 토큰을 넘긴다(자체 FirebaseMessagingService.onNewToken 에서) */
    @JvmStatic
    public fun setPushToken(token: String) {
        val t = token.trim()
        if (t.isEmpty()) return
        base?.store?.putString(Keys.PUSH_TOKEN, t)
        withEngine { it.setPushToken(t) }
    }

    internal fun setPushTokenFromService(context: Context, token: String) {
        ensureBase(context)
        setPushToken(token)
    }

    /**
     * FCM 메시지를 처리한다. OneMessage 메시지(`data.om`)면 알림을 띄우고 true, 아니면 아무것도 안 하고 false.
     * 앱에 자체 FirebaseMessagingService 가 있을 때 onMessageReceived 에서 부른다.
     */
    @JvmStatic
    public fun handleRemoteMessage(context: Context, message: RemoteMessage): Boolean =
        handlePushData(context, message.data)

    /** [handleRemoteMessage] 와 같지만 데이터 Map 을 받는다(다른 푸시 라이브러리 · 래퍼 SDK 용) */
    @JvmStatic
    public fun handlePushData(context: Context, data: Map<String, String>): Boolean {
        val push = OmPushParser.fromData(data) ?: return false
        val b = ensureBase(context)
        if (MainThread.isMain()) {
            ImageLoader.executor.execute { processPush(b, push) }
        } else {
            processPush(b, push)
        }
        return true
    }

    private fun processPush(b: Base, push: OmPush) {
        val reporting = (config?.autoTrackNotifications ?: true) && !b.store.getBoolean(Keys.OPT_OUT, false)
        val token = push.token
        if (reporting && token != null) b.receipts.add(token, "received")
        val handler = receivedHandler
        if (handler != null && lifecycle?.isForeground == true) {
            val event = NotificationReceivedEvent(push.toPublic(null)) {
                ImageLoader.executor.execute { NotificationRenderer.display(b.app, push) }
            }
            MainThread.post { handler.onNotificationReceived(event) }
        } else {
            NotificationRenderer.display(b.app, push)
        }
        if (reporting) {
            if (MainThread.isMain()) ImageLoader.executor.execute { b.receipts.flushPending() } else b.receipts.flushPending()
        }
    }

    /** 알림을 눌렀을 때(메인 스레드). 등록 전에 눌린 알림은 등록할 때 전달된다 */
    @JvmStatic
    public fun onNotificationOpened(handler: NotificationOpenedHandler?) {
        val pending: List<OneSDKNotification>
        synchronized(lock) {
            openedHandler = handler
            pending = if (handler != null) ArrayList(pendingOpened).also { pendingOpened.clear() } else emptyList()
        }
        if (handler != null) pending.forEach { n -> MainThread.post { handler.onNotificationOpened(n) } }
    }

    /** 앱이 앞에 있을 때 받은 알림(메인 스레드). `event.display()` 를 불러야 표시된다 */
    @JvmStatic
    public fun onNotificationReceived(handler: NotificationReceivedHandler?) {
        receivedHandler = handler
    }

    internal fun notificationOpened(context: Context, push: OmPush, actionId: String?) {
        ensureBase(context)
        val token = push.token
        withEngine { it.notificationOpened(token, actionId) }
        val notification = push.toPublic(actionId)
        val handler: NotificationOpenedHandler?
        synchronized(lock) {
            handler = openedHandler
            if (handler == null) {
                pendingOpened.add(notification)
                while (pendingOpened.size > MAX_PENDING_OPENED) pendingOpened.removeAt(0)
            }
        }
        if (handler != null) MainThread.post { handler.onNotificationOpened(notification) }
    }

    private fun fetchPushToken() {
        try {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    task.result?.let { setPushToken(it) }
                } else {
                    log.w("FCM 토큰을 받지 못했습니다", task.exception)
                }
            }
        } catch (t: Throwable) {
            log.w("Firebase 가 초기화되지 않아 푸시 토큰을 받을 수 없습니다 — google-services 설정을 확인하세요", t)
        }
    }

    private fun permissionStatus(b: Base): String {
        if (NotificationManagerCompat.from(b.app).areNotificationsEnabled()) return "granted"
        if (Build.VERSION.SDK_INT >= 33 && !b.store.getBoolean(Keys.PERMISSION_ASKED, false)) return "default"
        return "denied"
    }

    // ───────────────────────── 인앱 ─────────────────────────

    /** 수동 트리거로 인앱을 조회 · 표시(같은 트리거는 2초 안에 다시 조회하지 않음) */
    @JvmStatic
    @JvmOverloads
    public fun showInApp(trigger: String? = null) {
        withEngine { it.showInApp(trigger) }
    }

    /** 인앱 `custom` 동작(메인 스레드) */
    @JvmStatic
    public fun onInAppAction(handler: InAppActionHandler?) {
        inAppActionHandler = handler
    }

    /** 결제 화면 등에서 인앱을 막는다 */
    @JvmStatic
    public fun pauseInApp() {
        inAppPaused = true
        engine?.inAppPaused = true
    }

    @JvmStatic
    public fun resumeInApp() {
        inAppPaused = false
        engine?.inAppPaused = false
    }

    private fun showInAppOnMain(message: InAppMessage) {
        if (inAppPaused) return
        val activity = lifecycle?.currentActivity
        if (activity == null) {
            log.d("인앱을 띄울 화면이 없습니다(id=${message.id})")
            return
        }
        presenter?.show(activity, message)
    }

    private fun isInternalActivity(activity: Activity): Boolean =
        activity is OneSDKNotificationActivity || activity is OneSDKPermissionActivity

    private class AndroidHooks(private val app: Context) : PlatformHooks {
        override fun appInfo(): Map<String, Any?> = DeviceInfo.app(app)
        override fun deviceInfo(): Map<String, Any?> = DeviceInfo.device()
        override fun presentInApp(message: InAppMessage) {
            MainThread.post { OneSDK.showInAppOnMain(message) }
        }
    }

    private val presenterCallbacks = object : InAppPresenter.Callbacks {
        override fun onShown(message: InAppMessage) {
            withEngine { it.onInAppShown(message) }
        }

        override fun onAction(activity: Activity, message: InAppMessage, plan: InAppActionPlan) {
            withEngine { it.onInAppAction(message, plan) }
            plan.openUrl?.let { Links.open(activity, it) }
            if (plan.requestPush) requestPushPermission(activity, null)
            plan.customName?.let { name ->
                val handler = inAppActionHandler
                if (handler != null) {
                    handler.onInAppAction(InAppAction(message.id, plan.buttonId, name, plan.customData))
                } else {
                    log.w("인앱 custom 동작($name)을 받을 onInAppAction 핸들러가 없습니다")
                }
            }
        }

        override fun onHtmlTrack(name: String, props: Map<String, Any?>?) = track(name, props)

        override fun onHtmlSetTags(tags: Map<String, Any?>) = setTags(tags)
    }

    // ───────────────────────── 웹뷰 ─────────────────────────

    /**
     * 앱 안 웹페이지에 JS 인터페이스 `OneSDKBridge` 를 넣는다(JavaScript 를 켠다).
     * 페이지를 불러오기 전(loadUrl 전)에 부른다. 신뢰하는 내 웹페이지에만 붙일 것.
     */
    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface", "AddJavascriptInterface")
    @JvmStatic
    public fun attachWebView(webView: WebView) {
        MainThread.run {
            webView.settings.javaScriptEnabled = true
            webView.addJavascriptInterface(
                WebViewBridge(BridgeDispatcher(bridgeTarget), { getDeviceId() }, { getUserId() }),
                WebViewBridge.NAME,
            )
        }
    }

    @JvmStatic
    public fun detachWebView(webView: WebView) {
        MainThread.run { webView.removeJavascriptInterface(WebViewBridge.NAME) }
    }

    private val bridgeTarget = object : BridgeTarget {
        override fun setUserId(userId: String?) = OneSDK.setUserId(userId)
        override fun track(name: String, props: Map<String, Any?>?) = OneSDK.track(name, props)
        override fun trackScreen(name: String, props: Map<String, Any?>?) = OneSDK.trackScreen(name, props)
        override fun setTags(tags: Map<String, Any?>) = OneSDK.setTags(tags)
        override fun updateTags(ops: TagOperations) = OneSDK.updateTags(ops)
        override fun removeTags(keys: List<String>) = OneSDK.removeTags(keys)
        override fun setProfile(profile: Profile) = OneSDK.setProfile(profile)
        override fun setConsent(channel: String, granted: Boolean) = OneSDK.setConsent(channel, granted)
        override fun setPushSubscribed(subscribed: Boolean) = OneSDK.setPushSubscribed(subscribed)
        override fun requestPushPermission() {
            // 웹뷰가 떠 있는 화면에서 묻는다(결과는 웹으로 돌려주지 않는다 — 웹 SDK 도 기다리지 않음)
            MainThread.post {
                val activity = lifecycle?.currentActivity
                if (activity != null) requestPushPermission(activity, null) else log.w("알림 권한: 현재 화면이 없어 묻지 못했습니다")
            }
        }
        override fun showInApp(trigger: String?) = OneSDK.showInApp(trigger)
        override fun getUserId(): String? = OneSDK.getUserId()
        override fun getDeviceId(): String? = OneSDK.getDeviceId()
    }

    // ───────────────────────── 기타 ─────────────────────────

    /** 큐를 바로 보낸다 */
    @JvmStatic
    public fun flush() {
        withEngine { it.flush() }
    }

    /** 저장한 사용자 ID 를 지운다(기기 ID 는 유지). 로그아웃할 때 회원 연결은 서버에서 끊는다 */
    @JvmStatic
    public fun reset() {
        base?.store?.putString(Keys.USER_ID, null)
        withEngine { it.reset() }
    }

    /** true 면 수집 · 전송을 멈추고 쌓인 항목을 지운다(개인정보 거부). 저장되어 다음 실행에도 유지 */
    @JvmStatic
    public fun optOut(optOut: Boolean) {
        base?.store?.putBoolean(Keys.OPT_OUT, optOut)
        withEngine { it.setOptOut(optOut) }
    }

    @JvmStatic
    public fun setLogLevel(level: LogLevel) {
        log.level = level
    }

    // ───────────────────────── 생명주기 ─────────────────────────

    private val lifecycleListener = object : LifecycleWatcher.Listener {
        override fun onForeground() {
            val status = base?.let { permissionStatus(it) }
            withEngine { e ->
                e.onForeground()
                if (status != null) e.reportPermission(status)
            }
        }

        override fun onBackground() {
            withEngine { it.onBackground() }
        }

        override fun onActivityResumed(activity: Activity) {
            val name = activity.javaClass.simpleName
            withEngine { it.onScreen(name) }
            if (pushPromptPending) {
                pushPromptPending = false
                requestPushPermission(activity, null)
            }
        }

        override fun onActivityDestroyed(activity: Activity) {
            presenter?.onActivityDestroyed(activity)
        }
    }
}
