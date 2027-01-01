package im.onecloud.onesdk.internal

/** 포그라운드 진입 결과 */
internal class SessionTransition(
    /** 이전 세션이 끝났으면 그 길이(ms) */
    val endedDurationMs: Long?,
    /** 새 세션이 시작됐는지 */
    val started: Boolean,
)

/**
 * 세션: 포그라운드 진입 때 마지막 활동이 timeout 보다 오래면 이전 세션 끝 + 새 세션 시작.
 * 시작 · 마지막 활동 시각을 저장해 앱이 다시 시작돼도 이어 판단한다.
 */
internal class SessionTracker(
    private val store: KeyValueStore,
    private val clock: Clock,
    timeoutMs: Long = 1_800_000L,
) {
    @Volatile
    var timeoutMs: Long = timeoutMs

    val currentStart: Long? get() = store.getLong(Keys.SESSION_START, 0L).takeIf { it > 0 }

    fun onForeground(): SessionTransition {
        val now = clock.now()
        val start = store.getLong(Keys.SESSION_START, 0L)
        val last = store.getLong(Keys.SESSION_LAST, 0L)
        return when {
            start <= 0L -> {
                begin(now)
                SessionTransition(null, true)
            }
            now - last > timeoutMs -> {
                val duration = (last - start).coerceAtLeast(0L)
                begin(now)
                SessionTransition(duration, true)
            }
            else -> {
                store.putLong(Keys.SESSION_LAST, now)
                SessionTransition(null, false)
            }
        }
    }

    fun onBackground() {
        store.putLong(Keys.SESSION_LAST, clock.now())
    }

    /** 활동(이벤트)마다 마지막 활동 시각 갱신 */
    fun touch() {
        if (store.getLong(Keys.SESSION_START, 0L) > 0L) store.putLong(Keys.SESSION_LAST, clock.now())
    }

    private fun begin(now: Long) {
        store.putLong(Keys.SESSION_START, now)
        store.putLong(Keys.SESSION_LAST, now)
    }
}
