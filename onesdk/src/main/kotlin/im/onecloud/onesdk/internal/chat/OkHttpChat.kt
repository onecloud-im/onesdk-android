package im.onecloud.onesdk.internal.chat

import im.onecloud.onesdk.chat.ChatUpload
import im.onecloud.onesdk.internal.HttpResponse
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.BufferedSink
import java.util.concurrent.TimeUnit

/**
 * 채팅의 HTTP 와 WebSocket. Android 에는 WebSocket 이 들어 있지 않아 OkHttp 를 쓴다.
 * 스레드와 연결은 모든 [im.onecloud.onesdk.chat.ChatClient] 가 함께 쓴다.
 */
internal class OkHttpChat(private val userAgent: String) {
    fun background(task: () -> Unit) = client.dispatcher.executorService.execute(task)

    private fun request(url: String, headers: Map<String, String>): Request.Builder {
        val b = Request.Builder().url(url).header("User-Agent", userAgent)
        for ((k, v) in headers) b.header(k, v)
        return b
    }

    fun http(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse {
        val sending = when {
            body != null -> body.toRequestBody(JSON)
            // 이 셋은 몸통이 꼭 있어야 한다
            method == "POST" || method == "PUT" || method == "PATCH" -> ByteArray(0).toRequestBody()
            else -> null
        }
        val r = request(url, headers).header("Accept", "application/json").method(method, sending).build()
        return client.newCall(r).execute().use { HttpResponse(it.code, it.body?.string()) }
    }

    fun upload(url: String, headers: Map<String, String>, file: ChatUpload, onProgress: (Double) -> Unit): Int {
        val body = object : RequestBody() {
            // 형식은 headers 의 Content-Type 으로 보낸다
            override fun contentType() = null
            override fun contentLength(): Long = file.size
            override fun writeTo(sink: BufferedSink) {
                file.open().use { input ->
                    val buf = ByteArray(64 * 1024)
                    var sent = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        sink.write(buf, 0, n)
                        sent += n
                        if (file.size > 0) onProgress(minOf(1.0, sent.toDouble() / file.size))
                    }
                }
            }
        }
        return client.newCall(request(url, headers).put(body).build()).execute().use { it.code }
    }

    fun socket(url: String, listener: ChatSocket.Listener): ChatSocket {
        val ws = client.newWebSocket(request(url, emptyMap()).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = listener.onOpen()
            override fun onMessage(webSocket: WebSocket, text: String) = listener.onText(text)
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                listener.onClosed()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = listener.onClosed()
        })
        return object : ChatSocket {
            override fun send(text: String) {
                ws.send(text)
            }

            override fun close() {
                if (!ws.close(1000, null)) ws.cancel()
            }
        }
    }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()

        val client: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build()
        }
    }
}
