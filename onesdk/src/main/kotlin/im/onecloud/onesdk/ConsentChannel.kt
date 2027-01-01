package im.onecloud.onesdk

/** 마케팅 수신 동의 채널 — `setConsent(channel, granted)` */
public enum class ConsentChannel(public val value: String) {
    PUSH("push"),
    SMS("sms"),
    KAKAO("kakao"),
    EMAIL("email"),

    /** 야간(21~08시) 광고성 수신 동의 */
    NIGHT("night");

    public companion object {
        /** `"push" | "sms" | "kakao" | "email" | "night"` → 값. 모르면 null */
        @JvmStatic
        public fun fromValue(value: String?): ConsentChannel? =
            entries.firstOrNull { it.value.equals(value, ignoreCase = true) || it.name.equals(value, ignoreCase = true) }
    }
}
