package im.onecloud.onesdk.internal

import im.onecloud.onesdk.LogLevel
import java.io.IOException

/** 시험용 시계 */
internal class FakeClock(var t: Long = 1_765_929_600_000L) : Clock {
    override fun now(): Long = t
    fun advance(ms: Long) {
        t += ms
    }
}

/** 차례로 번호를 붙이는 ID */
internal class SeqIds(private val prefix: String = "id-") : IdGenerator {
    private var n = 0
    override fun newId(): String = prefix + (++n)
}

internal class RecordedRequest(val url: String, val headers: Map<String, String>, val body: String) {
    val path: String get() = url.substringAfter("://").substringAfter('/', "").let { "/$it" }

    @Suppress("UNCHECKED_CAST")
    val json: Map<String, Any?> get() = Json.parseObject(body) ?: error("JSON 아님: $body")

    @Suppress("UNCHECKED_CAST")
    val items: List<Map<String, Any?>> get() = (json["items"] as List<Map<String, Any?>>)
}

/** 요청을 기록하고, 경로별 응답 함수(없으면 202)를 돌려준다 */
internal class FakeTransport : HttpTransport {
    val requests = mutableListOf<RecordedRequest>()
    var handler: (RecordedRequest) -> HttpResponse = { HttpResponse(202, "{\"accepted\":1,\"rejected\":[]}") }

    override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse {
        val r = RecordedRequest(url, headers, body)
        requests.add(r)
        return handler(r)
    }

    fun byPath(path: String): List<RecordedRequest> = requests.filter { it.path == path }

    fun failWithNetwork() {
        handler = { throw IOException("offline") }
    }
}

/** 수동 실행기 — 시계에 맞춰 예약 작업을 돌린다 */
internal class ManualRunner(private val clock: FakeClock) : TaskRunner {
    private class Task(val at: Long, val seq: Long, val block: () -> Unit) {
        var canceled = false
    }

    private val tasks = mutableListOf<Task>()
    private var seq = 0L

    override fun post(task: () -> Unit) {
        tasks.add(Task(clock.now(), seq++, task))
    }

    override fun postDelayed(delayMs: Long, task: () -> Unit): Cancelable {
        val t = Task(clock.now() + delayMs, seq++, task)
        tasks.add(t)
        return Cancelable { t.canceled = true }
    }

    /** 지금 할 수 있는 작업을 모두 돌린다 */
    fun runDue(): Int {
        var ran = 0
        while (true) {
            val next = tasks.filter { !it.canceled && it.at <= clock.now() }.minWithOrNull(compareBy<Task>({ it.at }, { it.seq })) ?: break
            tasks.remove(next)
            next.block()
            ran++
        }
        tasks.removeAll { it.canceled }
        return ran
    }

    /** ms 만큼 시계를 진행하며 그 사이 예약 작업을 차례로 돌린다 */
    fun advance(ms: Long) {
        val end = clock.now() + ms
        while (true) {
            runDue()
            val next = tasks.filter { !it.canceled && it.at <= end }.minByOrNull { it.at } ?: break
            clock.t = maxOf(clock.t, next.at)
        }
        clock.t = end
        runDue()
    }

    val pending: Int get() = tasks.count { !it.canceled }
}

/** 로그 모으기 */
internal class CapturingSink : LogSink {
    val lines = mutableListOf<String>()
    override fun write(level: LogLevel, message: String, error: Throwable?) {
        lines.add("${level.name}: $message")
    }
}

internal fun testLogger(): Logger = Logger(LogLevel.DEBUG, CapturingSink())

internal fun ok(body: String = "{\"accepted\":1,\"rejected\":[]}"): HttpResponse = HttpResponse(202, body)
