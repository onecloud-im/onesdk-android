package im.onecloud.onesdk

/**
 * `OneSDK.init(context, clientKey, config)` 옵션.
 *
 * ```kotlin
 * val config = OneSDKConfig.builder()
 *     .flushIntervalMs(10_000)
 *     .logLevel(LogLevel.DEBUG)
 *     .build()
 * ```
 * 범위를 벗어난 값은 허용 범위로 맞춘다. `flushIntervalMs` · `maxBatchSize` · `sessionTimeoutMs` 는 원격 설정(`/v1/sdk/init`)이 덮어쓴다.
 */
public class OneSDKConfig private constructor(builder: Builder) {
    /** 수집 서버 주소. 기본 `https://msg.onecloud.im` */
    public val endpoint: String = builder.endpoint.trim().trimEnd('/')

    /** 큐를 주기적으로 보내는 간격(1000~60000ms). 기본 10000 */
    public val flushIntervalMs: Long = builder.flushIntervalMs.coerceIn(MIN_FLUSH_INTERVAL_MS, MAX_FLUSH_INTERVAL_MS)

    /** 한 번에 보내는 항목 수(1~100). 큐가 이만큼 쌓이면 바로 보낸다. 기본 50 */
    public val maxBatchSize: Int = builder.maxBatchSize.coerceIn(1, MAX_BATCH_SIZE)

    /** 기기에 쌓아 두는 최대 항목 수(1~1000). 넘으면 가장 오래된 것부터 버린다. 기본 1000 */
    public val maxQueueSize: Int = builder.maxQueueSize.coerceIn(1, MAX_QUEUE_SIZE)

    /** 백그라운드가 이만큼 지나면 새 세션(최소 1000ms). 기본 1800000(30분) */
    public val sessionTimeoutMs: Long = builder.sessionTimeoutMs.coerceAtLeast(1_000L)

    /** 세션 시작 · 끝 자동 수집 */
    public val autoTrackSessions: Boolean = builder.autoTrackSessions

    /** 화면(Activity) 조회 자동 수집 — 이름은 Activity 클래스의 simpleName */
    public val autoTrackScreens: Boolean = builder.autoTrackScreens

    /** 알림 수신 · 열림 자동 보고 */
    public val autoTrackNotifications: Boolean = builder.autoTrackNotifications

    /** 첫 실행(`$first_open`) 자동 수집 */
    public val autoTrackAppLifecycle: Boolean = builder.autoTrackAppLifecycle

    /** 인앱 메시지 사용 */
    public val inAppEnabled: Boolean = builder.inAppEnabled

    /** 앱 열림 · 이벤트 · 화면 전환 때 인앱을 자동으로 조회 · 표시. false 면 `showInApp()` 으로만 보인다 */
    public val inAppAutoDisplay: Boolean = builder.inAppAutoDisplay

    /** 첫 화면이 열리면 알림 권한을 바로 요청 */
    public val requestPushOnInit: Boolean = builder.requestPushOnInit

    /** 로그 수준. 기본 WARN */
    public val logLevel: LogLevel = builder.logLevel

    /** 래퍼 SDK 이름(`flutter` · `react-native`). 앱에서 직접 쓸 때는 null */
    public val wrapper: String? = builder.wrapper?.trim()?.takeIf { it.isNotEmpty() }

    public fun newBuilder(): Builder = Builder()
        .endpoint(endpoint)
        .flushIntervalMs(flushIntervalMs)
        .maxBatchSize(maxBatchSize)
        .maxQueueSize(maxQueueSize)
        .sessionTimeoutMs(sessionTimeoutMs)
        .autoTrackSessions(autoTrackSessions)
        .autoTrackScreens(autoTrackScreens)
        .autoTrackNotifications(autoTrackNotifications)
        .autoTrackAppLifecycle(autoTrackAppLifecycle)
        .inAppEnabled(inAppEnabled)
        .inAppAutoDisplay(inAppAutoDisplay)
        .requestPushOnInit(requestPushOnInit)
        .logLevel(logLevel)
        .wrapper(wrapper)

    public class Builder {
        internal var endpoint: String = DEFAULT_ENDPOINT
        internal var flushIntervalMs: Long = 10_000L
        internal var maxBatchSize: Int = 50
        internal var maxQueueSize: Int = 1_000
        internal var sessionTimeoutMs: Long = 1_800_000L
        internal var autoTrackSessions: Boolean = true
        internal var autoTrackScreens: Boolean = true
        internal var autoTrackNotifications: Boolean = true
        internal var autoTrackAppLifecycle: Boolean = true
        internal var inAppEnabled: Boolean = true
        internal var inAppAutoDisplay: Boolean = true
        internal var requestPushOnInit: Boolean = false
        internal var logLevel: LogLevel = LogLevel.WARN
        internal var wrapper: String? = null

        public fun endpoint(value: String): Builder = apply { endpoint = value }
        public fun flushIntervalMs(value: Long): Builder = apply { flushIntervalMs = value }
        public fun maxBatchSize(value: Int): Builder = apply { maxBatchSize = value }
        public fun maxQueueSize(value: Int): Builder = apply { maxQueueSize = value }
        public fun sessionTimeoutMs(value: Long): Builder = apply { sessionTimeoutMs = value }
        public fun autoTrackSessions(value: Boolean): Builder = apply { autoTrackSessions = value }
        public fun autoTrackScreens(value: Boolean): Builder = apply { autoTrackScreens = value }
        public fun autoTrackNotifications(value: Boolean): Builder = apply { autoTrackNotifications = value }
        public fun autoTrackAppLifecycle(value: Boolean): Builder = apply { autoTrackAppLifecycle = value }

        /** 자동 수집을 한꺼번에 켜거나 끈다(세션 · 화면 · 알림 · 첫 실행) */
        public fun autoTrack(value: Boolean): Builder = apply {
            autoTrackSessions = value
            autoTrackScreens = value
            autoTrackNotifications = value
            autoTrackAppLifecycle = value
        }

        public fun inAppEnabled(value: Boolean): Builder = apply { inAppEnabled = value }
        public fun inAppAutoDisplay(value: Boolean): Builder = apply { inAppAutoDisplay = value }
        public fun requestPushOnInit(value: Boolean): Builder = apply { requestPushOnInit = value }
        public fun logLevel(value: LogLevel): Builder = apply { logLevel = value }

        /** 래퍼 SDK 전용(`flutter` · `react-native`) — `/v1/sdk/init` 의 `sdk.wrapper` 로 간다 */
        public fun wrapper(value: String?): Builder = apply { wrapper = value }

        public fun build(): OneSDKConfig = OneSDKConfig(this)
    }

    public companion object {
        public const val DEFAULT_ENDPOINT: String = "https://msg.onecloud.im"
        internal const val MIN_FLUSH_INTERVAL_MS: Long = 1_000L
        internal const val MAX_FLUSH_INTERVAL_MS: Long = 60_000L
        internal const val MAX_BATCH_SIZE: Int = 100
        internal const val MAX_QUEUE_SIZE: Int = 1_000

        @JvmStatic
        public fun builder(): Builder = Builder()

        /** 기본값 설정 */
        @JvmStatic
        public fun defaults(): OneSDKConfig = Builder().build()
    }
}
