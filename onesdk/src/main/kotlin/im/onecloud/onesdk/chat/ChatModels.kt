package im.onecloud.onesdk.chat

/** 채널 종류 */
public enum class ChatChannelType { DIRECT, GROUP, OPEN }

/** 채널에서의 역할. 콘솔에서 만든 역할은 ChatRole("key") 로 쓴다 */
public data class ChatRole(val key: String) {
    public companion object {
        @JvmField public val OPERATOR: ChatRole = ChatRole("operator")
        @JvmField public val MEMBER: ChatRole = ChatRole("member")
    }
}

/** 채널 안에서 할 수 있는 일. 역할마다 콘솔에서 정한다 */
public enum class ChatPermission(public val key: String) {
    /** 글 쓰기 */
    MESSAGE_SEND("message.send"),
    /** 내 글 고치기 */
    MESSAGE_EDIT("message.edit"),
    /** 내 글 지우기 */
    MESSAGE_DELETE("message.delete"),
    /** 반응 남기기 */
    MESSAGE_REACT("message.react"),
    /** 글 번역 */
    MESSAGE_TRANSLATE("message.translate"),
    /** 글 고정 */
    MESSAGE_PIN("message.pin"),
    /** 남의 글 지우기 · 신고 처리 */
    MESSAGE_MODERATE("message.moderate"),
    /** 파일 보내기 */
    FILE_SEND("file.send"),
    /** 멤버 목록 보기 */
    MEMBER_LIST("member.list"),
    /** 멤버 초대 */
    MEMBER_ADD("member.add"),
    /** 멤버 내보내기 */
    MEMBER_REMOVE("member.remove"),
    /** 역할 바꾸기 */
    MEMBER_ROLE("member.role"),
    /** 사용자 차단 · 쓰기 제한 */
    USER_BAN("user.ban"),
    /** 채널 정보 바꾸기 */
    CHANNEL_UPDATE("channel.update"),
    /** 채널 삭제 */
    CHANNEL_DELETE("channel.delete"),
    /** 통화 시작 */
    CALL_START("call.start"),
    /** 통화 참여 */
    CALL_JOIN("call.join"),
    /** 통화에서 말하기 */
    CALL_SPEAK("call.speak"),
    /** 카메라 켜기 */
    CALL_VIDEO("call.video"),
    /** 화면 공유 */
    CALL_SCREEN("call.screen"),
    /** 통화 관리 */
    CALL_MANAGE("call.manage"),
    /** 슬로 모드 · 도배 제한을 받지 않기 */
    LIMITS_BYPASS("limits.bypass"),
}

/** 번역한 글. source 는 원래 글의 언어 (알 수 없으면 null) */
public data class ChatTranslation(val seq: Long, val text: String, val source: String?)

/** 연결 상태. STOPPED 는 끊었거나, 다시 해도 안 되는 오류로 멈춘 것이다 */
public enum class ChatConnectionStatus { IDLE, CONNECTING, OPEN, RETRYING, STOPPED }

public data class ChatUser @JvmOverloads constructor(
    val id: String,
    val name: String,
    val avatarUrl: String? = null,
)

/** 나 */
public data class ChatMe(
    val id: String,
    val name: String,
    val avatarUrl: String?,
    val metadata: Map<String, Any?>,
    /** 내가 차단한 사람의 ID */
    val blocked: List<String>,
    /** 알림을 받지 않는 사람의 ID. 글은 그대로 온다 */
    val mutes: List<String>,
    val filesEnabled: Boolean,
    /** 파일 하나의 최대 크기 (MB) */
    val fileMaxMb: Int,
    /** 보낼 수 있는 파일 형식. 비었으면 모든 형식을 보낼 수 있다 */
    val fileTypes: List<String>,
    /** 글을 번역할 수 있는 언어. 번역을 쓰지 않는 앱이면 비어 있다 */
    val translateLanguages: List<String>,
    /** 글 하나의 최대 글자 수 */
    val messageMax: Int,
    /** 내 알림함 */
    val inbox: String,
    /** 활동 피드. 피드를 모르는 서버면 꺼져 있다 */
    val feeds: ChatFeedSettings = ChatFeedSettings(),
    /** 보낼 수 있는 확장자 (점 없는 소문자). 비었으면 모든 확장자를 보낼 수 있다 */
    val fileExtensions: List<String> = emptyList(),
    /** 늘 막는 확장자 (점 없는 소문자) */
    val fileBlockedExtensions: List<String> = emptyList(),
) {
    /** 올리기 전에 [fileProblem] 으로 확인할 때 넣는 값 */
    val fileLimits: ChatFileLimits get() = ChatFileLimits(fileMaxMb, fileTypes, fileExtensions, fileBlockedExtensions)
}

/** 글에 붙은 파일 */
public data class ChatFile @JvmOverloads constructor(
    /** 채팅에 올린 파일. 주소는 [ChatChannel.fileUrl] 로 받는다 */
    val key: String? = null,
    /** 밖에 있는 파일의 https 주소 */
    val url: String? = null,
    val name: String = "",
    val type: String? = null,
    val size: Long? = null,
    /** 음성 메시지의 길이 (밀리초) */
    val durationMs: Long? = null,
    /** 음성 메시지의 소리 크기 (0–100, 100개까지) */
    val waveform: List<Int> = emptyList(),
)

/** 만들 투표. [ChatSendOptions.poll] 에 넣는다 */
public data class ChatPollInput @JvmOverloads constructor(
    val question: String,
    /** 보기 2–12개. 같은 말을 두 번 넣을 수 없다 */
    val options: List<String>,
    /** 여러 개를 고를 수 있다 */
    val multiple: Boolean = false,
    /** 끝나는 시각 (ISO 8601). 없으면 만든 사람이 끝낼 때까지 */
    val closesAt: String? = null,
)

public data class ChatPollOption(val text: String, val votes: Int)

/** 글 속의 투표 */
public data class ChatPoll @JvmOverloads constructor(
    val question: String,
    val options: List<ChatPollOption>,
    /** 투표한 사람 수 */
    val voters: Int = 0,
    val multiple: Boolean = false,
    /** 끝나는 시각 (ISO 8601) */
    val closesAt: String? = null,
    /** 만든 사람이나 운영자가 끝냈다. [closesAt] 이 지났는지는 따로 본다 */
    val closed: Boolean = false,
)

/** 글 속 첫 링크의 제목 · 설명 · 그림. 콘솔에서 켠 앱에만 있다 */
public data class ChatLinkPreview @JvmOverloads constructor(
    val url: String,
    val title: String,
    val description: String? = null,
    val image: String? = null,
    val site: String? = null,
)

/** 글쓴이. role 은 moderator 또는 viewer */
public data class ChatAuthor(val id: String, val name: String, val role: String)

/** 답글이 가리키는 글 */
public data class ChatQuote(val name: String?, val text: String?)

public enum class ChatSendState { SENDING, FAILED }

/** 보내는 중이거나 실패한 내 글 */
public data class ChatLocal(val id: String, val state: ChatSendState, val error: ChatException? = null)

public data class ChatMessage @JvmOverloads constructor(
    /** 채널 안에서 1부터 오르는 번호. 보내는 중인 글은 0 */
    val seq: Long,
    /** 사람이 쓴 글은 text, 안내 글은 system */
    val kind: String,
    val text: String,
    /** 쓴 시각 (ISO 8601) */
    val at: String,
    val user: ChatAuthor? = null,
    /** 답글이면 원래 글의 번호 */
    val replyTo: Long? = null,
    val quote: ChatQuote? = null,
    val files: List<ChatFile> = emptyList(),
    /** 부른 사람의 ID */
    val mentions: List<String> = emptyList(),
    val data: Map<String, Any?>? = null,
    /** 달린 답글 수 */
    val replies: Int = 0,
    /** 반응 → 누른 사람 수 */
    val reactions: Map<String, Int> = emptyMap(),
    val pinned: Boolean = false,
    val editedAt: String? = null,
    /** 내가 누른 반응 */
    val mine: List<String> = emptyList(),
    /** 보내는 중이거나 실패했을 때만 있다 */
    val local: ChatLocal? = null,
    /** 다른 대화에서 전달한 글 */
    val forwarded: Boolean = false,
    /** 투표. text 에는 질문과 보기가 글로 들어 있다 */
    val poll: ChatPoll? = null,
    /** 내가 고른 보기의 번호 (0부터) */
    val voted: List<Int> = emptyList(),
    val preview: ChatLinkPreview? = null,
)

public data class ChatLastMessage(val seq: Long, val text: String, val userId: String?, val name: String?, val at: String)

/** 아직 받지 않은 전화 */
public data class ChatRinging(val video: Boolean, val from: ChatUser)

/** 채널에서 지금 하는 통화. ringing 이 있으면 내가 아직 받지 않은 전화다 */
public data class ChatCallInfo(val id: String, val startedAt: String, val startedBy: String, val ringing: ChatRinging? = null)

/** 채널에서의 나 */
public data class ChatMembership(
    val role: ChatRole,
    /** 알림을 껐다 */
    val muted: Boolean,
    val readSeq: Long,
    val unread: Long,
    /** 안 읽은 글 가운데 나를 부른 글이 있다 */
    val mentioned: Boolean,
    /** 이 번호까지의 글은 나에게 보이지 않는다 */
    val fromSeq: Long,
    /** 내 목록 맨 위에 고정했다 */
    val starred: Boolean = false,
    /** 내 목록에서 감췄다. 새 글이 오면 돌아온다 (알림을 끈 채널은 그대로다) */
    val archived: Boolean = false,
)

public data class ChatChannelInfo(
    val id: String,
    val type: ChatChannelType,
    val name: String,
    val description: String,
    val coverUrl: String?,
    val metadata: Map<String, Any?>,
    /** 우리 서비스에서 쓰는 이름 */
    val key: String?,
    val joinable: Boolean,
    val frozen: Boolean,
    val slowModeSec: Int,
    val members: Int,
    /** 1:1 대화의 두 사람 */
    val users: List<ChatUser>,
    /** 고정한 글의 번호 */
    val pins: List<Long>,
    /** 마지막 글의 번호 */
    val seq: Long,
    val lastMessage: ChatLastMessage?,
    val call: ChatCallInfo?,
    val lastAt: String?,
    val createdAt: String,
    /** 내가 이 채널에서 할 수 있는 일 */
    val permissions: Set<ChatPermission>,
    /** 내가 멤버일 때만 있다 */
    val my: ChatMembership?,
)

public data class ChatMember(
    val id: String,
    val name: String,
    val avatarUrl: String?,
    val role: ChatRole,
    val readSeq: Long,
    val online: Boolean,
    val joinedAt: String,
)

public data class ChatUnread(val channels: Int, val messages: Long)

/** 걸려 온 전화 */
public data class ChatIncomingCall(val channelId: String, val callId: String, val video: Boolean, val from: ChatUser)

/** 채널의 통화가 시작되었거나 끝났거나 사람 수가 바뀌었다 */
public data class ChatCallEvent(
    val callId: String,
    val active: Boolean,
    val count: Int?,
    val startedBy: String?,
    /** 받지 않겠다고 한 사람 */
    val declined: String?,
    val locked: Boolean?,
    val reason: String?,
)

/** nextCursor 가 null 이면 끝이다 */
public data class ChatPage<T>(val items: List<T>, val nextCursor: String?)

/** 내 대화 전체에서 찾은 글 — 채널마다 최근 것 몇 개 */
public data class ChatSearchHit(
    val channel: ChatChannel,
    val messages: List<ChatMessage>,
    /** 이 채널에 더 있다. [ChatChannel.search] 로 이어서 본다 */
    val hasMore: Boolean,
)

/** nextCursor 가 null 이면 끝이다 */
public data class ChatSearchResult(
    val items: List<ChatSearchHit>,
    val nextCursor: String?,
    /** 글이 아주 많아 다 보지 못한 채널이 있다 */
    val partial: Boolean,
)

/** 전달한 결과 */
public data class ChatForwardResult(
    val messages: List<ChatMessage>,
    /** 보내지 못한 글의 수 */
    val skipped: Int,
)

/** 서버가 거절했거나 닿지 못했다 */
public class ChatException @JvmOverloads constructor(
    /** HTTP 상태. 0 이면 네트워크 오류 */
    public val status: Int,
    public val code: String,
    message: String,
    /** 이만큼 기다린 뒤 다시 할 수 있다 (초) */
    public val retryAfterSec: Int? = null,
    public val requestId: String? = null,
    cause: Throwable? = null,
) : Exception(message, cause) {
    /** 다시 해도 같은 답이 오는 오류 (4xx, 429 제외) */
    internal val isFinal: Boolean get() = status in 400..499 && status != 429
}

/** 결과를 메인 스레드에서 받는다. 실패면 error 가 있다 */
public fun interface ChatCallback<T> {
    public fun onResult(value: T?, error: ChatException?)
}

/**
 * 새 사용자 토큰을 가져온다. 고객 서버가 서명한 JWT(머리에 kid 가 있다)를 그대로 줘도 된다.
 * 백그라운드 스레드에서 부르므로 네트워크를 기다려도 된다. 예외를 던지면 잠시 뒤 다시 부른다.
 */
public fun interface ChatTokenProvider {
    @Throws(Exception::class)
    public fun fetchToken(userId: String): String
}

/** 보낼 때 함께 넣는 것 */
public data class ChatSendOptions @JvmOverloads constructor(
    val replyTo: Long? = null,
    val files: List<ChatFile> = emptyList(),
    val mentions: List<String> = emptyList(),
    val data: Map<String, Any?>? = null,
    /** 투표를 만든다. 보내는 글 대신 질문이 본문이 된다 */
    val poll: ChatPollInput? = null,
)

/** 새 채널 */
public data class ChatCreateChannel @JvmOverloads constructor(
    val type: ChatChannelType,
    val name: String? = null,
    val description: String? = null,
    /** 우리 서비스에서 쓰는 이름. 같은 key 로는 하나만 만들 수 있다 (있으면 409 CHANNEL_KEY_EXISTS) */
    val key: String? = null,
    val userIds: List<String> = emptyList(),
    val operatorIds: List<String> = emptyList(),
    val metadata: Map<String, Any?>? = null,
    val coverUrl: String? = null,
    val joinable: Boolean? = null,
    val slowModeSec: Int? = null,
)

/** 고칠 것만 넣는다 */
public data class ChatChannelUpdate @JvmOverloads constructor(
    val name: String? = null,
    val description: String? = null,
    /** 빈 문자열이면 사진을 뺀다 */
    val coverUrl: String? = null,
    val metadata: Map<String, Any?>? = null,
    val joinable: Boolean? = null,
    val slowModeSec: Int? = null,
    val frozen: Boolean? = null,
)
