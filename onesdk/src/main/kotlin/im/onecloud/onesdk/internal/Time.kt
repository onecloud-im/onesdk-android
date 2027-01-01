package im.onecloud.onesdk.internal

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/** 현재 시각(ms) — 시험에서 바꿔 끼운다 */
internal fun interface Clock {
    fun now(): Long
}

internal object WallClock : Clock {
    override fun now(): Long = System.currentTimeMillis()
}

/** 항목 · 기기 ID 생성기(UUID v4) */
internal fun interface IdGenerator {
    fun newId(): String
}

internal object UuidGenerator : IdGenerator {
    override fun newId(): String = UUID.randomUUID().toString()
}

/** ISO 8601 UTC(`2026-12-17T03:00:00.000Z`) — API 26 미만에서도 되도록 SimpleDateFormat */
internal object Iso {
    private val formatter = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
    }

    fun format(epochMs: Long): String = formatter.get()!!.format(Date(epochMs))
}
