package im.onecloud.onesdk

/** SDK 로그 수준(Logcat 태그 `OneSDK`). 아래로 갈수록 자세하다 */
public enum class LogLevel(public val value: String) {
    NONE("none"),
    ERROR("error"),
    WARN("warn"),
    INFO("info"),
    DEBUG("debug");

    public companion object {
        /** `"none" | "error" | "warn" | "info" | "debug"` → 값. 모르는 값이면 WARN */
        @JvmStatic
        public fun fromValue(value: String?): LogLevel =
            entries.firstOrNull { it.value.equals(value, ignoreCase = true) || it.name.equals(value, ignoreCase = true) } ?: WARN
    }
}
