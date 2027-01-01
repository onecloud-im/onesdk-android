package im.onecloud.onesdk.internal

import java.io.IOException

internal sealed class FlushResult {
    /** 큐를 다 보냈다(또는 비어 있었다) */
    class Done(val sent: Int) : FlushResult()

    /** 실패 — delayMs 뒤 다시 */
    class Retry(val delayMs: Long, val reason: String) : FlushResult()

    /** 아직 백오프 중 — delayMs 남음 */
    class Waiting(val delayMs: Long) : FlushResult()
}

/**
 * 큐 → `POST /v1/sdk/batch`. 네트워크 스레드에서만 부른다.
 * - 2xx: 보낸 항목 지움(서버가 rejected 로 돌려준 항목도 다시 보내지 않음, 로그만)
 * - 429: Retry-After 만큼(없으면 백오프) 기다림
 * - 5xx · 네트워크 오류: 지수 백오프
 * - 그 밖의 4xx: 그 배치를 버리고 로그
 */
internal class Dispatcher(
    private val queue: EventQueue,
    private val api: ApiClient,
    private val clock: Clock,
    private val backoff: Backoff,
    private val deviceId: () -> String,
    private val log: Logger = SdkLog.logger,
) {
    @Volatile
    var maxBatchSize: Int = 50

    /** 연속 실패 횟수 */
    var attempt: Int = 0
        private set

    /** 이 시각 전에는 보내지 않는다 */
    var nextAttemptAt: Long = 0L
        private set

    @Synchronized
    fun flush(): FlushResult {
        val now = clock.now()
        if (now < nextAttemptAt) return FlushResult.Waiting(nextAttemptAt - now)
        var sent = 0
        while (true) {
            val batch = queue.peek(maxBatchSize.coerceIn(1, MAX_ITEMS), MAX_BODY_BYTES - ENVELOPE_BYTES)
            if (batch.isEmpty()) {
                attempt = 0
                nextAttemptAt = 0L
                return FlushResult.Done(sent)
            }
            val body = buildBody(batch)
            val response = try {
                api.postJson(ApiClient.PATH_BATCH, body)
            } catch (e: IOException) {
                log.d("배치 전송 실패(네트워크): ${e.message}")
                return fail(null, "network")
            } catch (e: RuntimeException) {
                // 잘못된 주소 등 — 재시도해도 같지만 큐를 지키기 위해 백오프
                log.w("배치 전송 실패", e)
                return fail(null, "error")
            }
            val ids = batch.map { it.id }
            when {
                response.isSuccess -> {
                    queue.remove(ids)
                    attempt = 0
                    nextAttemptAt = 0L
                    sent += batch.size
                    logRejected(response.body)
                    log.d("항목 ${batch.size}개 전송")
                }
                response.code == 429 -> {
                    val wait = Backoff.retryAfterMs(response.header("Retry-After"), clock.now())
                    log.i("전송 제한(429) — ${wait ?: "백오프"}ms 뒤 다시")
                    return fail(wait, "rate_limited")
                }
                response.code >= 500 -> {
                    log.d("서버 오류 ${response.code} — 다시 시도")
                    return fail(null, "server_${response.code}")
                }
                response.code in 400..499 -> {
                    queue.remove(ids)
                    log.e("배치가 거부돼 항목 ${batch.size}개를 버립니다(HTTP ${response.code}): ${errorMessage(response.body)}")
                }
                else -> return fail(null, "http_${response.code}")
            }
        }
    }

    fun buildBody(batch: List<QueuedItem>): String {
        val sb = StringBuilder(batch.sumOf { it.json.length + 1 } + 128)
        sb.append("{\"deviceId\":").append(Json.quote(deviceId()))
        sb.append(",\"sentAt\":").append(Json.quote(Iso.format(clock.now())))
        sb.append(",\"items\":[")
        batch.forEachIndexed { i, item ->
            if (i > 0) sb.append(',')
            sb.append(item.json)
        }
        sb.append("]}")
        return sb.toString()
    }

    private fun fail(retryAfterMs: Long?, reason: String): FlushResult {
        attempt++
        val delay = retryAfterMs ?: backoff.delayMs(attempt)
        nextAttemptAt = clock.now() + delay
        return FlushResult.Retry(delay, reason)
    }

    private fun logRejected(body: String?) {
        val rejected = Json.parseObject(body)?.list("rejected") ?: return
        for (r in rejected) {
            @Suppress("UNCHECKED_CAST")
            val m = r as? Map<String, Any?> ?: continue
            log.w("서버가 항목을 거부했습니다 id=${m.str("id")} code=${m.str("code")}: ${m.str("message")}")
        }
    }

    private fun errorMessage(body: String?): String {
        val err = Json.parseObject(body)?.obj("error") ?: return body?.take(200) ?: ""
        return "${err.str("code")}: ${err.str("message")}"
    }

    companion object {
        const val MAX_ITEMS = 100
        const val MAX_BODY_BYTES = 256 * 1024
        const val ENVELOPE_BYTES = 512
    }
}
