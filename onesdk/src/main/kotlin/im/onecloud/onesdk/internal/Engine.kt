package im.onecloud.onesdk.internal

import im.onecloud.onesdk.BuildConfig
import im.onecloud.onesdk.OneSDKConfig
import java.io.IOException
import java.util.Random
import java.util.concurrent.atomic.AtomicBoolean

/** 엔진이 플랫폼(Android)에 부탁하는 것 — 시험에서는 가짜로 바꾼다 */
internal interface PlatformHooks {
    /** `{ version, build, bundleId }` */
    fun appInfo(): Map<String, Any?>

    /** `{ os, osVersion, model, manufacturer, locale, timezone }` */
    fun deviceInfo(): Map<String, Any?>

    /** 인앱 메시지를 지금 화면에 띄워 달라(네트워크 스레드에서 부름) */
    fun presentInApp(message: InAppMessage)
}

internal object SdkInfo {
    const val NAME = "onesdk-android"
    const val PLATFORM = "android"
    val VERSION: String = BuildConfig.SDK_VERSION
}

/**
 * SDK 의 핵심 로직(Android 화면 · 시스템 API 없음).
 * - 공개 API 작업은 state 실행기(직렬, OneSDK 가 CallGate 로 넘김)에서, HTTP 는 net 실행기에서 돈다.
 * - 큐 · 배치 · 재시도, 세션, 원격 설정, 인앱 조회를 맡는다.
 */
internal class Engine(
    private val config: OneSDKConfig,
    private val store: KeyValueStore,
    val queue: EventQueue,
    private val api: ApiClient,
    private val net: TaskRunner,
    private val platform: PlatformHooks,
    private val clock: Clock = WallClock,
    ids: IdGenerator = UuidGenerator,
    random: Random = Random(),
    private val receipts: ReceiptSender? = null,
    private val log: Logger = SdkLog.logger,
) {
    private val items = ItemFactory(clock, ids)
    private val backoff = Backoff(random)
    val deviceId: String = Identity.ensureDeviceId(store, ids)
    val dispatcher = Dispatcher(queue, api, clock, backoff, { deviceId }, log)
    private val sessions = SessionTracker(store, clock, config.sessionTimeoutMs)
    private val throttle = InAppThrottle(clock)
    private val dismissed = DismissStore(store, clock)

    @Volatile var flushIntervalMs: Long = config.flushIntervalMs
        private set

    @Volatile var maxBatchSize: Int = config.maxBatchSize
        private set

    @Volatile var inAppRemoteEnabled: Boolean = true
        private set

    @Volatile var trackScreensRemote: Boolean = true
        private set

    @Volatile var inAppPaused: Boolean = false

    @Volatile var optedOut: Boolean = store.getBoolean(Keys.OPT_OUT, false)
        private set

    @Volatile private var periodic: Cancelable? = null
    private var retry: Cancelable? = null // net 스레드에서만
    private var initAttempt = 0 // net 스레드에서만
    private val flushQueued = AtomicBoolean(false)

    /** start() 를 마쳤는지(state 스레드) — 그 전의 앱 열림 인앱 조회는 start() 뒤로 미룬다 */
    var started: Boolean = false
        private set
    private var deferredAppOpen = false

    init {
        queue.setMaxSize(config.maxQueueSize)
        dispatcher.maxBatchSize = maxBatchSize
        // 지난번에 받은 원격 설정부터 적용
        RemoteConfig.parse(Json.parseObject(store.getString(Keys.REMOTE_CONFIG)))?.let(::applyRemote)
    }

    val userId: String? get() = store.getString(Keys.USER_ID)

    // ───────────────────────── 시작 ─────────────────────────

    /**
     * init() 전에 쌓인 호출(setUserId · optOut 등)이 모두 반영된 뒤 부른다:
     * 첫 실행 이벤트 → `/v1/sdk/init` → 주기 전송 시작.
     */
    fun start() {
        if (started) return
        started = true
        if (config.autoTrackAppLifecycle && !store.getBoolean(Keys.FIRST_OPEN_DONE, false)) {
            if (enqueue(items.track(FIRST_OPEN, null))) store.putBoolean(Keys.FIRST_OPEN_DONE, true)
        }
        if (!optedOut) sendInit()
        schedulePeriodic()
        if (queue.size() > 0) requestFlush()
        if (deferredAppOpen) {
            deferredAppOpen = false
            maybeInApp("app_open", null, null, manual = false)
        }
    }

    fun initBody(): Map<String, Any?> = linkedMapOf(
        "deviceId" to deviceId,
        "platform" to SdkInfo.PLATFORM,
        "sdk" to linkedMapOf("name" to SdkInfo.NAME, "version" to SdkInfo.VERSION, "wrapper" to config.wrapper),
        "app" to platform.appInfo(),
        "device" to platform.deviceInfo(),
        "userId" to userId,
    )

    private fun sendInit() {
        val body = initBody()
        net.post { doInit(body) }
    }

    private fun doInit(body: Map<String, Any?>) {
        val response = try {
            api.post(ApiClient.PATH_INIT, body)
        } catch (e: IOException) {
            log.d("초기화 요청 실패(네트워크): ${e.message}")
            null
        } catch (e: RuntimeException) {
            log.w("초기화 요청 실패", e)
            null
        }
        if (response != null && response.isSuccess) {
            initAttempt = 0
            val cfg = Json.parseObject(response.body)?.obj("config")
            if (cfg != null) {
                store.putString(Keys.REMOTE_CONFIG, Json.stringify(cfg))
                RemoteConfig.parse(cfg)?.let(::applyRemote)
            }
            log.i("OneSDK 초기화 완료(deviceId=$deviceId)")
            return
        }
        if (response != null && response.code in 400..499 && response.code != 429) {
            log.e("초기화가 거부됐습니다(HTTP ${response.code}) — 클라이언트 키와 endpoint 를 확인하세요")
            return
        }
        initAttempt++
        val wait = if (response?.code == 429) Backoff.retryAfterMs(response.header("Retry-After"), clock.now()) else null
        net.postDelayed(wait ?: backoff.delayMs(initAttempt)) { doInit(body) }
    }

    fun applyRemote(rc: RemoteConfig) {
        rc.flushIntervalMs?.let {
            flushIntervalMs = it.coerceIn(OneSDKConfig.MIN_FLUSH_INTERVAL_MS, OneSDKConfig.MAX_FLUSH_INTERVAL_MS)
        }
        rc.maxBatchSize?.let {
            maxBatchSize = it.coerceIn(1, OneSDKConfig.MAX_BATCH_SIZE)
            dispatcher.maxBatchSize = maxBatchSize
        }
        rc.sessionTimeoutMs?.let { sessions.timeoutMs = it.coerceAtLeast(1_000L) }
        rc.inAppEnabled?.let { inAppRemoteEnabled = it }
        rc.trackScreens?.let { trackScreensRemote = it }
    }

    // ───────────────────────── 사용자 ─────────────────────────

    fun setUserId(id: String?) {
        val v = id?.trim()?.takeIf { it.isNotEmpty() }
        store.putString(Keys.USER_ID, v)
        if ((store.getString(Keys.IDENTIFIED_USER) ?: "") == (v ?: "")) return
        if (enqueue(items.identify(v))) store.putString(Keys.IDENTIFIED_USER, v ?: "")
    }

    fun setProfile(set: Map<String, Any?>) {
        if (set.isEmpty()) return
        enqueue(items.profile(set))
    }

    fun updateTags(ops: List<Map<String, Any?>>) {
        if (ops.isEmpty()) return
        ops.chunked(MAX_TAG_OPS_PER_ITEM).forEach { enqueue(items.tags(it)) }
    }

    fun setConsent(channel: String, granted: Boolean) {
        val c = channel.trim().lowercase()
        if (c !in Validation.CONSENT_CHANNELS) {
            log.w("알 수 없는 동의 채널이라 버립니다: $channel")
            return
        }
        enqueue(items.consent(c, granted))
    }

    fun reset() {
        store.putString(Keys.USER_ID, null)
        store.putString(Keys.IDENTIFIED_USER, "")
        enqueue(items.identify(null))
        throttle.clear()
    }

    fun setOptOut(value: Boolean) {
        val was = optedOut
        optedOut = value
        store.putBoolean(Keys.OPT_OUT, value)
        if (value) {
            queue.clear()
            receipts?.clear()
            log.i("수집 · 전송을 멈췄습니다(optOut)")
        } else if (was) {
            sendInit()
        }
    }

    // ───────────────────────── 이벤트 ─────────────────────────

    /** reserved = SDK 가 직접 보내는 `$` 이벤트 */
    fun track(name: String, props: Map<String, Any?>?, reserved: Boolean = false) {
        if (!Validation.isValidName(name)) {
            log.w("이벤트 이름 규칙 위반으로 버립니다: ${name.take(60)}")
            return
        }
        if (!reserved && name.startsWith("$")) {
            log.w("'$' 로 시작하는 이벤트 이름은 SDK 예약이라 버립니다: $name")
            return
        }
        val clean = Validation.sanitizeProps(props, log)
        if (!enqueue(items.track(name, clean))) return
        if (!reserved) maybeInApp("event", name, clean, manual = false)
    }

    /** 자동(Activity resume) — 설정 · 원격 설정이 켜져 있을 때만 보낸다 */
    fun onScreen(name: String) {
        if (config.autoTrackScreens && trackScreensRemote) enqueue(items.screen(name, null))
        maybeInApp("screen", name, null, manual = false)
    }

    /** 앱이 직접 부른 화면 조회 — 항상 보낸다 */
    fun trackScreen(name: String, props: Map<String, Any?>?) {
        val n = name.trim().take(Validation.MAX_NAME)
        if (n.isEmpty()) {
            log.w("화면 이름이 비어 버립니다")
            return
        }
        enqueue(items.screen(n, props))
        maybeInApp("screen", n, null, manual = false)
    }

    fun onForeground() {
        val t = sessions.onForeground()
        if (config.autoTrackSessions) {
            t.endedDurationMs?.let { enqueue(items.sessionEnd(it)) }
            if (t.started) enqueue(items.sessionStart())
        }
        if (t.started) {
            throttle.clear()
            maybeInApp("app_open", null, null, manual = false)
        }
    }

    fun onBackground() {
        sessions.onBackground()
        requestFlush()
    }

    // ───────────────────────── 푸시 ─────────────────────────

    fun setPushToken(token: String) {
        val t = token.trim()
        if (t.isEmpty()) return
        store.putString(Keys.PUSH_TOKEN, t)
        if (store.getString(Keys.PUSH_TOKEN_SENT) == t) return
        if (enqueue(items.pushToken(t))) {
            store.putString(Keys.PUSH_TOKEN_SENT, t)
            requestFlush()
        }
    }

    fun setPushSubscribed(subscribed: Boolean) {
        store.putBoolean(Keys.PUSH_SUBSCRIBED, subscribed)
        enqueue(items.subscription(subscribed))
    }

    /** OS 권한 상태가 바뀌었을 때만 보고(force 면 항상) */
    fun reportPermission(status: String, force: Boolean = false) {
        if (!force && store.getString(Keys.PUSH_PERMISSION) == status) return
        if (enqueue(items.pushPermission(status))) store.putString(Keys.PUSH_PERMISSION, status)
    }

    fun notificationOpened(token: String?, actionId: String?) {
        if (!config.autoTrackNotifications || token.isNullOrEmpty()) return
        if (enqueue(items.notificationOpened(token, actionId))) requestFlush()
    }

    // ───────────────────────── 인앱 ─────────────────────────

    fun showInApp(trigger: String?) {
        maybeInApp("manual", trigger?.trim()?.takeIf { it.isNotEmpty() }, null, manual = true)
    }

    fun inAppRequestBody(kind: String, name: String?, props: Map<String, Any?>?): Map<String, Any?> {
        val trigger = linkedMapOf<String, Any?>("kind" to kind)
        if (name != null) trigger["name"] = name
        return linkedMapOf(
            "deviceId" to deviceId,
            "userId" to userId,
            "platform" to SdkInfo.PLATFORM,
            "trigger" to trigger,
            "props" to (props ?: emptyMap<String, Any?>()),
        )
    }

    private fun maybeInApp(kind: String, name: String?, props: Map<String, Any?>?, manual: Boolean) {
        if (!started) {
            // 첫 실행에서 기기 등록(init)보다 먼저 조회하지 않도록
            if (kind == "app_open") deferredAppOpen = true
            return
        }
        if (optedOut || inAppPaused) return
        if (!config.inAppEnabled || !inAppRemoteEnabled) return
        if (!manual && !config.inAppAutoDisplay) return
        if (!throttle.tryAcquire(kind, name)) return
        val body = inAppRequestBody(kind, name, props)
        net.post { fetchInApp(body) }
    }

    private fun fetchInApp(body: Map<String, Any?>) {
        val response = try {
            api.post(ApiClient.PATH_INAPP, body)
        } catch (e: IOException) {
            log.d("인앱 조회 실패(네트워크): ${e.message}")
            return
        } catch (e: RuntimeException) {
            log.w("인앱 조회 실패", e)
            return
        }
        if (!response.isSuccess) {
            log.d("인앱 조회 실패(HTTP ${response.code})")
            return
        }
        val message = InAppParser.parse(response.body, log).firstOrNull { !dismissed.isDismissed(it.id) } ?: return
        if (inAppPaused || optedOut) return
        platform.presentInApp(message)
    }

    fun onInAppShown(message: InAppMessage) {
        enqueue(items.inAppImpression(message.id, message.token))
    }

    fun onInAppAction(message: InAppMessage, plan: InAppActionPlan) {
        if (plan.reportClick) enqueue(items.inAppClick(message.id, plan.buttonId, message.token))
        if (plan.reportClose) enqueue(items.inAppClose(message.id, plan.dismissDays, message.token))
        plan.dismissDays?.let { if (it > 0) dismissed.dismiss(message.id, it) }
        plan.trackName?.let { track(it, plan.trackProps) }
    }

    fun isDismissed(messageId: String): Boolean = dismissed.isDismissed(messageId)

    // ───────────────────────── 전송 ─────────────────────────

    private fun enqueue(item: Map<String, Any?>): Boolean {
        if (optedOut) return false
        if (!queue.add(item)) return false
        sessions.touch()
        if (queue.size() >= maxBatchSize) requestFlush()
        return true
    }

    fun flush() = requestFlush()

    private fun requestFlush() {
        if (optedOut) return
        if (!flushQueued.compareAndSet(false, true)) return
        net.post {
            flushQueued.set(false)
            runFlush()
        }
    }

    /** net 스레드 */
    private fun runFlush() {
        if (optedOut) return
        receipts?.flushPending()
        when (val r = dispatcher.flush()) {
            is FlushResult.Retry -> {
                retry?.cancel()
                retry = net.postDelayed(r.delayMs) { runFlush() }
            }
            is FlushResult.Waiting -> Unit // 이미 예약된 재시도가 보낸다
            is FlushResult.Done -> Unit
        }
    }

    private fun schedulePeriodic() {
        periodic = net.postDelayed(flushIntervalMs) {
            if (queue.size() > 0 || (receipts?.pendingCount() ?: 0) > 0) runFlush()
            schedulePeriodic()
        }
    }

    fun shutdown() {
        periodic?.cancel()
    }

    companion object {
        const val FIRST_OPEN = "\$first_open"
        const val MAX_TAG_OPS_PER_ITEM = 100
    }
}
