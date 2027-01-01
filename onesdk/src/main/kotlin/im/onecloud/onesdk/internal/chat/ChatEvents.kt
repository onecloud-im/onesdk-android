package im.onecloud.onesdk.internal.chat

import im.onecloud.onesdk.chat.ChatCallback
import im.onecloud.onesdk.internal.SdkLog
import java.util.concurrent.CopyOnWriteArrayList

/** 리스너 모음. 앱의 오류가 채팅을 끊지 않게 한다 */
internal class Listeners<L : Any> {
    private val all = CopyOnWriteArrayList<L>()

    fun add(listener: L) {
        all.addIfAbsent(listener)
    }

    fun remove(listener: L) {
        all.remove(listener)
    }

    fun emit(call: (L) -> Unit) {
        for (l in all) guarded { call(l) }
    }
}

internal inline fun guarded(block: () -> Unit) {
    try {
        block()
    } catch (e: Exception) {
        SdkLog.logger.e("채팅 콜백에서 오류가 났습니다", e)
    }
}

internal fun <T> ChatCallback<T>?.done(): Done<T> = { r ->
    if (this != null) guarded { onResult(r.getOrNull(), r.exceptionOrNull()?.asChat()) }
}
