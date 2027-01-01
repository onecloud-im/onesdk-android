package im.onecloud.onesdk.internal

/** 작은 영구 저장소 — Android 는 SharedPreferences, 시험은 메모리 */
internal interface KeyValueStore {
    fun getString(key: String): String?

    /** null 이면 지운다 */
    fun putString(key: String, value: String?)
    fun getLong(key: String, default: Long): Long
    fun putLong(key: String, value: Long)
    fun getBoolean(key: String, default: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
}

internal class MemoryStore : KeyValueStore {
    private val map = HashMap<String, Any>()

    @Synchronized override fun getString(key: String): String? = map[key] as? String

    @Synchronized override fun putString(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
    }

    @Synchronized override fun getLong(key: String, default: Long): Long = map[key] as? Long ?: default

    @Synchronized override fun putLong(key: String, value: Long) {
        map[key] = value
    }

    @Synchronized override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default

    @Synchronized override fun putBoolean(key: String, value: Boolean) {
        map[key] = value
    }
}

/** 저장 키 — 바꾸면 기존 설치의 값을 잃는다 */
internal object Keys {
    const val DEVICE_ID = "deviceId"

    /** 앱이 마지막으로 지정한 사용자 ID(getUserId) */
    const val USER_ID = "userId"

    /** 서버에 identify 로 마지막으로 보낸 사용자 ID("" = 익명) */
    const val IDENTIFIED_USER = "identifiedUser"
    const val FIRST_OPEN_DONE = "firstOpenDone"
    const val OPT_OUT = "optOut"
    const val ENDPOINT = "endpoint"
    const val REMOTE_CONFIG = "remoteConfig"
    const val PUSH_TOKEN = "pushToken"

    /** push_token 항목으로 마지막으로 보낸 토큰 */
    const val PUSH_TOKEN_SENT = "pushTokenSent"
    const val PUSH_SUBSCRIBED = "pushSubscribed"

    /** 마지막으로 보고한 권한 상태(granted|denied|default) */
    const val PUSH_PERMISSION = "pushPermission"

    /** Android 13+ 알림 권한을 한 번이라도 요청했는지 */
    const val PERMISSION_ASKED = "permissionAsked"
    const val SESSION_START = "sessionStart"
    const val SESSION_LAST = "sessionLast"
    const val INAPP_DISMISSED = "inAppDismissed"
    const val PENDING_RECEIPTS = "pendingReceipts"
}

internal object Identity {
    /** 저장된 기기 ID 를 읽거나 새로 만든다(UUID v4, 영구 저장) */
    fun ensureDeviceId(store: KeyValueStore, ids: IdGenerator): String {
        store.getString(Keys.DEVICE_ID)?.takeIf { it.isNotBlank() }?.let { return it }
        val id = ids.newId()
        store.putString(Keys.DEVICE_ID, id)
        return id
    }
}
