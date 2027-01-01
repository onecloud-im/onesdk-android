package im.onecloud.onesdk.internal

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

internal class HttpResponse(
    val code: Int,
    val body: String?,
    headers: Map<String, String> = emptyMap(),
) {
    private val headers: Map<String, String> = headers.mapKeys { it.key.lowercase() }

    fun header(name: String): String? = headers[name.lowercase()]

    val isSuccess: Boolean get() = code in 200..299
}

/** HTTP 전송 — Android 는 HttpURLConnection, 시험은 가짜 */
internal interface HttpTransport {
    @Throws(IOException::class)
    fun post(url: String, headers: Map<String, String>, body: String): HttpResponse
}

internal class UrlConnectionTransport(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 15_000,
) : HttpTransport {
    override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.doOutput = true
            conn.useCaches = false
            conn.instanceFollowRedirects = false
            for ((k, v) in headers) conn.setRequestProperty(k, v)
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            val stream: InputStream? = try {
                if (code >= 400) conn.errorStream else conn.inputStream
            } catch (e: IOException) {
                conn.errorStream
            }
            val text = stream?.use { readLimited(it, MAX_RESPONSE_BYTES) }
            val responseHeaders = HashMap<String, String>()
            for ((k, v) in conn.headerFields) {
                if (k != null && !v.isNullOrEmpty()) responseHeaders[k] = v.first()
            }
            return HttpResponse(code, text, responseHeaders)
        } finally {
            conn.disconnect()
        }
    }

    private fun readLimited(input: InputStream, limit: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > limit) break
            out.write(buf, 0, n)
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 1024 * 1024
    }
}

/** OneMessage 클라이언트 경로(`/v1/sdk/…`) 호출 */
internal class ApiClient(
    private val transport: HttpTransport,
    private val endpoint: () -> String,
    private val clientKey: String?,
    private val userAgent: () -> String,
) {
    @Throws(IOException::class)
    fun post(path: String, body: Any?, auth: Boolean = true): HttpResponse =
        postJson(path, Json.stringify(body), auth)

    @Throws(IOException::class)
    fun postJson(path: String, json: String, auth: Boolean = true): HttpResponse {
        val headers = linkedMapOf(
            "Content-Type" to "application/json; charset=utf-8",
            "Accept" to "application/json",
            "User-Agent" to userAgent(),
        )
        if (auth && !clientKey.isNullOrEmpty()) headers["Authorization"] = "Bearer $clientKey"
        return transport.post(endpoint().trimEnd('/') + path, headers, json)
    }

    companion object {
        const val PATH_INIT = "/v1/sdk/init"
        const val PATH_BATCH = "/v1/sdk/batch"
        const val PATH_INAPP = "/v1/sdk/inapp"
        const val PATH_RECEIPTS = "/v1/sdk/receipts"
    }
}
