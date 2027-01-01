package im.onecloud.onesdk.internal

/** `/v1/sdk/init` 응답의 config 중 앱 SDK 가 쓰는 값 */
internal class RemoteConfig(
    val flushIntervalMs: Long?,
    val maxBatchSize: Int?,
    val sessionTimeoutMs: Long?,
    val inAppEnabled: Boolean?,
    val trackScreens: Boolean?,
) {
    companion object {
        fun parse(config: Map<String, Any?>?): RemoteConfig? {
            if (config == null) return null
            return RemoteConfig(
                flushIntervalMs = config.long("flushIntervalMs")?.takeIf { it > 0 },
                maxBatchSize = config.int("maxBatchSize")?.takeIf { it > 0 },
                sessionTimeoutMs = config.long("sessionTimeoutMs")?.takeIf { it > 0 },
                inAppEnabled = config.obj("inApp")?.bool("enabled"),
                trackScreens = config.bool("trackScreens"),
            )
        }
    }
}
