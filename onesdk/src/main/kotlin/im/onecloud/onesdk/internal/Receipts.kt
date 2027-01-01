package im.onecloud.onesdk.internal

import java.io.IOException

/**
 * 푸시 영수증 `POST /v1/sdk/receipts`(키 없음, 페이로드 `k` 로 검증).
 * 보낼 것을 저장해 두었다가 보내고, 네트워크 · 5xx · 429 면 다음 기회(다음 flush)에 다시 보낸다.
 */
internal class ReceiptSender(
    private val store: KeyValueStore,
    private val api: ApiClient,
    private val clock: Clock,
    private val ids: IdGenerator = UuidGenerator,
    private val log: Logger = SdkLog.logger,
) {
    private val sendLock = Any()

    /** event: received | opened | dismissed */
    @Synchronized
    fun add(token: String, event: String, actionId: String? = null) {
        val list = load()
        val r = linkedMapOf<String, Any?>("_id" to ids.newId(), "token" to token, "event" to event)
        if (actionId != null) r["actionId"] = actionId
        r["at"] = Iso.format(clock.now())
        list.add(r)
        while (list.size > MAX_PENDING) list.removeAt(0)
        save(list)
    }

    @Synchronized
    fun pendingCount(): Int = load().size

    @Synchronized
    fun clear() = store.putString(Keys.PENDING_RECEIPTS, null)

    /** 쌓인 영수증을 보낸다. 다 보냈거나 버렸으면 true */
    fun flushPending(): Boolean = synchronized(sendLock) {
        val batch = synchronized(this) { load() }.take(MAX_PER_REQUEST)
        if (batch.isEmpty()) return true
        val body = linkedMapOf("receipts" to batch.map { r -> r.filterKeys { it != "_id" } })
        val response = try {
            api.post(ApiClient.PATH_RECEIPTS, body, auth = false)
        } catch (e: IOException) {
            log.d("영수증 전송 실패(네트워크): ${e.message}")
            return false
        } catch (e: RuntimeException) {
            log.w("영수증 전송 실패", e)
            return false
        }
        val retry = response.code == 429 || response.code >= 500
        if (retry) return false
        if (!response.isSuccess) log.w("영수증이 거부돼 버립니다(HTTP ${response.code})")
        val sent = batch.mapNotNull { it["_id"] as? String }.toHashSet()
        synchronized(this) { save(load().filterNot { (it["_id"] as? String) in sent }.toMutableList()) }
        return true
    }

    private fun load(): MutableList<Map<String, Any?>> {
        val out = ArrayList<Map<String, Any?>>()
        Json.parseArray(store.getString(Keys.PENDING_RECEIPTS))?.forEach { r ->
            @Suppress("UNCHECKED_CAST")
            (r as? Map<String, Any?>)?.let(out::add)
        }
        return out
    }

    private fun save(list: List<Map<String, Any?>>) {
        store.putString(Keys.PENDING_RECEIPTS, if (list.isEmpty()) null else Json.stringify(list))
    }

    companion object {
        const val MAX_PENDING = 50
        const val MAX_PER_REQUEST = 50
    }
}
