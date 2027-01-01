package im.onecloud.onesdk.sample

import android.app.Application
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import im.onecloud.onesdk.chat.ChatClient
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** 들어온 사람의 연결. 화면을 돌려도 끊기지 않게 앱이 들고 있다 */
class Session(val name: String, val server: String, val client: ChatClient, val lobbyId: String)

private class SignedIn(val userId: String, val token: String, val channelId: String, val host: String)

/**
 * 내 서버에서 토큰을 받는다. 예제 서버는 콘솔의 예제 앱 이다.
 * 채팅 서버 키는 서버에만 있다. 앱에 넣으면 누구나 꺼내 쓸 수 있다.
 */
private fun signIn(server: String, name: String): SignedIn {
    val c = URL(server.trimEnd('/') + "/sign-in").openConnection() as HttpURLConnection
    try {
        c.requestMethod = "POST"
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        c.doOutput = true
        c.setRequestProperty("content-type", "application/json")
        c.outputStream.use { it.write(JSONObject().put("name", name).toString().toByteArray()) }
        if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
        val r = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        return SignedIn(r.getString("userId"), r.getString("token"), r.getString("channelId"), r.getString("host"))
    } finally {
        c.disconnect()
    }
}

class SampleApp : Application() {
    var session by mutableStateOf<Session?>(null)
        private set
    val design = Design()
    private val main = Handler(Looper.getMainLooper())
    private val saved: SharedPreferences by lazy { getSharedPreferences("sample", MODE_PRIVATE) }

    val lastName: String get() = saved.getString("name", null).orEmpty()

    /** 에뮬레이터에서 10.0.2.2 는 내 컴퓨터다 */
    val lastServer: String get() = saved.getString("server", null) ?: "http://10.0.2.2:8080"

    /** 이름으로 들어간다. 실패하면 까닭을 알려 준다 */
    fun enter(server: String, name: String, failed: (String) -> Unit) {
        thread {
            val r = runCatching { signIn(server, name) }
            main.post {
                r.onFailure { failed(it.message ?: it.javaClass.simpleName) }.onSuccess { first ->
                    // 처음 받은 토큰을 먼저 쓰고, 끝나기 전에 SDK 가 다시 부르면 새로 받는다
                    val token = AtomicReference<String?>(first.token)
                    val client = ChatClient(this, first.userId, { token.getAndSet(null) ?: signIn(server, name).token }, first.host)
                    client.connect { _, e ->
                        if (e != null) {
                            client.disconnect()
                            return@connect failed(e.message ?: e.code)
                        }
                        saved.edit { putString("name", name).putString("server", server) }
                        session = Session(name, server, client, first.channelId)
                    }
                }
            }
        }
    }

    fun signOut() {
        session?.client?.disconnect()
        session = null
        saved.edit { remove("name") }
    }
}
