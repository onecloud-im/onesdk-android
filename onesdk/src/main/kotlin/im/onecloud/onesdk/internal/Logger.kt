package im.onecloud.onesdk.internal

import im.onecloud.onesdk.LogLevel

/** 로그를 실제로 쓰는 곳 — 기본은 Logcat, 시험에서는 바꿔 끼운다 */
internal fun interface LogSink {
    fun write(level: LogLevel, message: String, error: Throwable?)
}

internal object AndroidLogSink : LogSink {
    private const val TAG = "OneSDK"

    override fun write(level: LogLevel, message: String, error: Throwable?) {
        when (level) {
            LogLevel.ERROR -> android.util.Log.e(TAG, message, error)
            LogLevel.WARN -> android.util.Log.w(TAG, message, error)
            LogLevel.INFO -> android.util.Log.i(TAG, message, error)
            LogLevel.DEBUG -> android.util.Log.d(TAG, message, error)
            LogLevel.NONE -> Unit
        }
    }
}

internal class Logger(
    @Volatile var level: LogLevel = LogLevel.WARN,
    @Volatile var sink: LogSink = AndroidLogSink,
) {
    fun enabled(at: LogLevel): Boolean =
        level != LogLevel.NONE && at != LogLevel.NONE && at.ordinal <= level.ordinal

    fun e(message: String, error: Throwable? = null) = log(LogLevel.ERROR, message, error)
    fun w(message: String, error: Throwable? = null) = log(LogLevel.WARN, message, error)
    fun i(message: String, error: Throwable? = null) = log(LogLevel.INFO, message, error)
    fun d(message: String, error: Throwable? = null) = log(LogLevel.DEBUG, message, error)

    private fun log(at: LogLevel, message: String, error: Throwable?) {
        if (!enabled(at)) return
        try {
            sink.write(at, message, error)
        } catch (_: Throwable) {
            // 로그 실패로 앱이 죽지 않게
        }
    }
}

/** SDK 전체가 함께 쓰는 로거 */
internal object SdkLog {
    val logger: Logger = Logger()
}
