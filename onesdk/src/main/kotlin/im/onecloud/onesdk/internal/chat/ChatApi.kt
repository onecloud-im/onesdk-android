package im.onecloud.onesdk.internal.chat

import im.onecloud.onesdk.chat.ChatException
import im.onecloud.onesdk.chat.ChatFile
import im.onecloud.onesdk.chat.ChatTokenProvider
import im.onecloud.onesdk.chat.ChatUpload
import im.onecloud.onesdk.internal.Cancelable
import im.onecloud.onesdk.internal.Clock
import im.onecloud.onesdk.internal.HttpResponse
import im.onecloud.onesdk.internal.Json
import im.onecloud.onesdk.internal.TaskRunner
import im.onecloud.onesdk.internal.int
import im.onecloud.onesdk.internal.long
import im.onecloud.onesdk.internal.obj
import im.onecloud.onesdk.internal.str
import java.io.IOException
import java.net.URLEncoder

internal typealias Done<T> = (Result<T>) -> Unit

/** 연결 하나. 콜백은 어느 스레드에서 와도 된다 */
internal interface ChatSocket {
    fun send(text: String)
    fun close()

    interface Listener {
        fun onOpen()
        fun onText(text: String)
        fun onClosed()
    }
}

/** 채팅이 밖에 기대는 것 — 시험에서 바꿔 끼운다 */
internal interface ChatPlatform {
    val clock: Clock

    /** 메인 스레드. 이미 메인 스레드면 post 는 바로 실행한다 */
    val ui: TaskRunner

    /** 0 이상 1 미만 */
    fun random(): Double

    /** 네트워크를 기다려도 되는 스레드에서 */
    fun background(task: () -> Unit)

    /** 끝날 때까지 기다린다 */
    @Throws(IOException::class)
    fun http(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse

    @Throws(IOException::class)
    fun upload(url: String, headers: Map<String, String>, file: ChatUpload, onProgress: (Double) -> Unit): Int

    fun socket(url: String, listener: ChatSocket.Listener): ChatSocket

    /** 앱이 앞으로 나오거나 네트워크가 돌아오면 부른다 */
    fun watch(onWake: () -> Unit): Cancelable
}

internal fun encode(segment: String): String = URLEncoder.encode(segment, "UTF-8").replace("+", "%20")

internal fun Throwable.asChat(): ChatException = this as? ChatException ?: ChatException(0, "NETWORK", "네트워크에 연결할 수 없습니다", cause = this)

/** `/api/v1/chat/v1` 호출. 메인 스레드에서 부르고 메인 스레드에서 답한다 */
internal class ChatApi(
    val platform: ChatPlatform,
    host: String,
    private val userId: String,
    private val source: ChatTokenProvider,
    renewable: Boolean,
) {
    val base: String = baseOf(host)

    val userToken = TokenCache(platform.clock, renewable) { done ->
        background(done) {
            val token = source.fetchToken(userId)
            val ours = if (ChatTokens.isCustomerToken(token)) exchange(platform, base, "/auth/token", mapOf("token" to token)) else token
            Token(ours, ChatTokens.expiryOf(ours))
        }
    }

    private var sent = 0

    /** 보내는 글마다 하나. 다시 보낼 때도 같은 값을 쓴다 */
    fun clientId(): String =
        "c_${java.lang.Long.toString(platform.clock.now(), 36)}${java.lang.Long.toString((platform.random() * RANDOM_RANGE).toLong(), 36)}${sent++}"

    /** 올릴 곳을 받아 올리고, 글에 넣을 값을 돌려준다 */
    fun upload(path: String, file: ChatUpload, onProgress: ((Double) -> Unit)?, end: Done<ChatFile>) {
        val body = mapOf("name" to file.name, "type" to file.type, "size" to file.size)
        request("POST", path, body = body, done = { r: Result<Triple<ChatFile, String, Map<String, String>>> ->
            r.fold({ (saved, url, headers) ->
                background(end) {
                    val status = platform.upload(url, headers, file) { p -> if (onProgress != null) platform.ui.post { onProgress(p) } }
                    if (status !in 200..299) throw ChatException(status, "UPLOAD_FAILED", "파일을 올리지 못했습니다")
                    saved
                }
            }, { end(Result.failure(it)) })
        }) { m ->
            val upload = m.obj("upload").orEmpty()
            val headers = linkedMapOf("Content-Type" to file.type)
            for ((k, v) in upload.obj("headers").orEmpty()) if (v is String) headers[k] = v
            Triple(ChatParsing.file(m.obj("file").orEmpty()), upload.str("url").orEmpty(), headers)
        }
    }

    /** 백그라운드에서 하고 메인 스레드로 돌려준다 */
    fun <T> background(done: Done<T>, work: () -> T) {
        platform.background {
            val r = try {
                Result.success(work())
            } catch (e: Exception) {
                Result.failure(e.asChat())
            }
            platform.ui.post { done(r) }
        }
    }

    /** [read] 는 백그라운드에서 응답을 모델로 바꾼다. [token] 이 있으면 사용자 토큰 대신 쓴다 */
    fun <T> request(
        method: String,
        path: String,
        query: Map<String, Any?> = emptyMap(),
        body: Map<String, Any?>? = null,
        token: String? = null,
        done: Done<T>,
        read: (JsonMap) -> T,
    ) {
        val url = path + queryString(query)
        fun run(with: String, end: Done<T>) = background(end) { read(call(platform, base, method, url, with, body)) }
        if (token != null) return run(token, done)
        userToken.get { t ->
            t.fold({ value ->
                run(value) { r ->
                    // 사용자 토큰이 끝났으면 한 번만 새로 받아 다시 한다
                    if (userToken.renewable && (r.exceptionOrNull() as? ChatException)?.status == 401) {
                        userToken.get(fresh = true) { again -> again.fold({ run(it, done) }, { done(Result.failure(it)) }) }
                    } else {
                        done(r)
                    }
                }
            }, { done(Result.failure(it)) })
        }
    }

    companion object {
        private const val PREFIX = "/api/v1/chat/v1"

        /** 36진수 여덟 자리 */
        private const val RANDOM_RANGE = 2_821_109_907_456.0

        fun baseOf(host: String): String = host.trimEnd('/') + PREFIX

        fun queryString(query: Map<String, Any?>): String {
            val parts = query.filterValues { it != null }.map { (k, v) -> "${encode(k)}=${encode(v.toString())}" }
            return if (parts.isEmpty()) "" else parts.joinToString("&", "?")
        }

        /** 다른 토큰을 우리 사용자 토큰으로 바꾼다 */
        fun exchange(platform: ChatPlatform, base: String, path: String, body: Map<String, Any?>): String =
            call(platform, base, "POST", path, null, body).str("token") ?: throw ChatException(0, "INVALID_RESPONSE", "토큰을 받지 못했습니다")

        private fun call(platform: ChatPlatform, base: String, method: String, path: String, token: String?, body: Map<String, Any?>?): JsonMap {
            val headers = LinkedHashMap<String, String>()
            if (token != null) headers["Authorization"] = "Bearer $token"
            val res = platform.http(method, base + path, headers, body?.let(Json::stringify))
            val json = Json.parseObject(res.body).orEmpty()
            if (res.isSuccess) return json
            throw ChatException(
                status = res.code,
                code = json.str("code") ?: "HTTP_${res.code}",
                message = json.str("message") ?: "HTTP ${res.code}",
                retryAfterSec = json.obj("details")?.int("retryAfterSec"),
                requestId = json.str("requestId"),
            )
        }
    }
}

/** 올린 파일을 볼 수 있는 주소. 끝나기 전까지 기억한다 */
internal class FileUrls(private val api: ChatApi) {
    private val urls = HashMap<String, Token>()

    fun get(path: String, file: ChatFile, done: Done<String>) {
        val key = file.key ?: return done(Result.success(file.url.orEmpty()))
        val clock = api.platform.clock
        val known = urls[key]
        if (known != null && known.until > clock.now()) return done(Result.success(known.value))
        api.request("GET", path, mapOf("key" to key), done = { r: Result<Pair<String, Long>> ->
            r.onSuccess { (url, sec) -> urls[key] = Token(url, clock.now() + sec * 900L) }
            done(r.map { it.first })
        }) { it.str("url").orEmpty() to (it.long("expiresIn") ?: 0L) }
    }
}
