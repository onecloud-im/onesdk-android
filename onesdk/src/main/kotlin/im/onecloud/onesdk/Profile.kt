package im.onecloud.onesdk

/**
 * 표준 사용자 프로필 — `OneSDK.setProfile(profile)`. null 인 필드는 보내지 않는다(기존 값 유지).
 *
 * ```kotlin
 * OneSDK.setProfile(Profile(email = "a@b.com", name = "홍길동"))
 * // Java
 * OneSDK.setProfile(Profile.builder().email("a@b.com").name("홍길동").build());
 * ```
 */
public class Profile @JvmOverloads constructor(
    public val email: String? = null,
    /** E.164 권장(국내 010… 도 받아 서버가 +82 로 바꾼다) */
    public val phone: String? = null,
    public val name: String? = null,
    /** YYYY-MM-DD */
    public val birthDate: String? = null,
    /** IANA 시간대(예: Asia/Seoul) */
    public val timezone: String? = null,
    /** ISO 3166-1 alpha-2(예: KR) */
    public val country: String? = null,
    /** BCP 47(예: ko-KR) */
    public val language: String? = null,
) {
    /** 빈 문자열은 보내지 않는다(값을 지우는 것은 서버 콘솔 · 서버 API 에서) */
    internal fun toMap(): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        fun put(key: String, value: String?) {
            value?.trim()?.takeIf { it.isNotEmpty() }?.let { m[key] = it }
        }
        put("email", email)
        put("phone", phone)
        put("name", name)
        put("birthDate", birthDate)
        put("timezone", timezone)
        put("country", country)
        put("language", language)
        return m
    }

    public fun toBuilder(): Builder = Builder()
        .email(email).phone(phone).name(name).birthDate(birthDate)
        .timezone(timezone).country(country).language(language)

    override fun toString(): String =
        "Profile(email=$email, phone=$phone, name=$name, birthDate=$birthDate, timezone=$timezone, country=$country, language=$language)"

    public class Builder {
        private var email: String? = null
        private var phone: String? = null
        private var name: String? = null
        private var birthDate: String? = null
        private var timezone: String? = null
        private var country: String? = null
        private var language: String? = null

        public fun email(value: String?): Builder = apply { email = value }
        public fun phone(value: String?): Builder = apply { phone = value }
        public fun name(value: String?): Builder = apply { name = value }
        public fun birthDate(value: String?): Builder = apply { birthDate = value }
        public fun timezone(value: String?): Builder = apply { timezone = value }
        public fun country(value: String?): Builder = apply { country = value }
        public fun language(value: String?): Builder = apply { language = value }

        public fun build(): Profile = Profile(email, phone, name, birthDate, timezone, country, language)
    }

    public companion object {
        @JvmStatic
        public fun builder(): Builder = Builder()

        /** 래퍼 SDK · 웹뷰 브리지용: `{ email, phone, name, birthDate, timezone, country, language }` */
        @JvmStatic
        public fun fromMap(map: Map<String, Any?>): Profile {
            fun s(key: String): String? = (map[key] as? String)?.takeIf { it.isNotEmpty() }
            return Profile(s("email"), s("phone"), s("name"), s("birthDate"), s("timezone"), s("country"), s("language"))
        }
    }
}
