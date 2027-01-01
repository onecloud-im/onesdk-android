package im.onecloud.onesdk.chat

/** 이 앱의 활동 피드 설정. 켜져 있을 때만 [ChatFeeds] 를 쓴다 (꺼져 있으면 409 FEEDS_OFF) */
public data class ChatFeedSettings @JvmOverloads constructor(
    val enabled: Boolean = false,
    /** 글 하나의 최대 글자 수 */
    val postMax: Int = 0,
    /** 댓글 하나의 최대 글자 수 */
    val commentMax: Int = 0,
)

/** 글의 순서. FORYOU 는 내 관심에 맞춘 추천 순서 */
public enum class ChatPostSort { LATEST, POPULAR, FORYOU }

/** 비슷한 글 묶기. 최신 순서에서만 묶인다 */
public enum class ChatPostAggregate(public val key: String) {
    NONE("none"),
    /** 같은 사람이 같은 날 쓴 같은 종류의 글 */
    USER_DAY("user_day"),
    /** 같은 날 올라온 같은 종류의 글 */
    TYPE_DAY("type_day"),
}

/** 피드의 글을 볼 수 있는 사람 */
public enum class ChatFeedVisibility { PUBLIC, FOLLOWERS, PRIVATE }

/** 피드에 글을 쓸 수 있는 사람. OWNER 는 주인과 운영자 */
public enum class ChatFeedPoster { OWNER, FOLLOWERS, ANYONE }

/** PENDING 은 주인이 받아 주기를 기다리는 중 */
public enum class ChatFollowStatus { ACTIVE, PENDING }

public data class ChatPostCounts @JvmOverloads constructor(
    /** 반응 → 누른 사람 수 */
    val reactions: Map<String, Int> = emptyMap(),
    val reactionTotal: Int = 0,
    val comments: Int = 0,
    val reposts: Int = 0,
    val bookmarks: Int = 0,
    val views: Int = 0,
)

/** 글에 내가 한 일 */
public data class ChatPostMine @JvmOverloads constructor(
    val reactions: List<String> = emptyList(),
    val bookmarked: Boolean = false,
    val seen: Boolean = false,
)

/** 공유한 원래 글. post 가 null 이면 지워졌거나 볼 수 없는 글이다 */
public data class ChatRepost(val id: String, val post: ChatPost?)

public data class ChatPost @JvmOverloads constructor(
    val id: String,
    /** 따로 정하지 않으면 post */
    val type: String,
    val user: ChatUser,
    val text: String,
    val files: List<ChatFile> = emptyList(),
    val data: Map<String, Any?> = emptyMap(),
    val tags: List<String> = emptyList(),
    /** 쓴 시각 (ISO 8601) */
    val createdAt: String = "",
    val editedAt: String? = null,
    /** 이 글이 있는 피드의 ID */
    val feeds: List<String> = emptyList(),
    /** 누구나 볼 수 있다. 공유할 수 있는 글이기도 하다 */
    val isPublic: Boolean = false,
    /** 부른 사람의 ID */
    val mentions: List<String> = emptyList(),
    val repostOf: ChatRepost? = null,
    val counts: ChatPostCounts = ChatPostCounts(),
    val mine: ChatPostMine = ChatPostMine(),
    /** 감춘 글. 쓴 사람에게만 보인다 */
    val hidden: Boolean = false,
    /** 저절로 사라지는 시각 (스토리) */
    val expiresAt: String? = null,
)

/** 비슷한 글 묶음. posts 는 그 가운데 새 글 몇 개, count 는 모두 몇 개인지 */
public data class ChatPostGroup(val key: String, val count: Int, val users: List<ChatUser>, val posts: List<ChatPost>)

public data class ChatComment @JvmOverloads constructor(
    val id: String,
    val postId: String,
    /** 답글이면 원래 댓글의 ID */
    val parentId: String? = null,
    /** 댓글은 0, 답글은 1부터 */
    val depth: Int = 0,
    val user: ChatUser? = null,
    val text: String = "",
    val files: List<ChatFile> = emptyList(),
    val mentions: List<String> = emptyList(),
    /** 반응 → 누른 사람 수 */
    val reactions: Map<String, Int> = emptyMap(),
    /** 내가 누른 반응 */
    val mine: List<String> = emptyList(),
    /** 달린 답글 수 */
    val replies: Int = 0,
    /** 지웠지만 답글이 남아 있어 자리만 있다 */
    val deleted: Boolean = false,
    val hidden: Boolean = false,
    val createdAt: String = "",
    val editedAt: String? = null,
)

/** 바뀐 댓글. 바뀌지 않은 것은 null 이다 */
public data class ChatCommentChange(
    val postId: String,
    val commentId: String,
    val text: String?,
    val editedAt: String?,
    val reactions: Map<String, Int>,
    val mine: List<String>?,
) {
    /** 가지고 있는 댓글에 반영한다 */
    public fun applyTo(comment: ChatComment): ChatComment = comment.copy(
        text = text ?: comment.text,
        editedAt = editedAt ?: comment.editedAt,
        reactions = reactions,
        mine = mine ?: comment.mine,
    )
}

public data class ChatFeed(
    /** `종류:ID` (user:kim, group:hiking) */
    val id: String,
    val roomId: String,
    val group: String,
    val name: String,
    val description: String?,
    val coverUrl: String?,
    val metadata: Map<String, Any?>,
    val visibility: ChatFeedVisibility,
    val post: ChatFeedPoster,
    val owner: ChatUser?,
    val followers: Int,
    /** 내가 팔로우하는지. 아니면 null */
    val following: ChatFollowStatus?,
    /** 이 피드에서의 나 (owner · operator · member). 아니면 null */
    val role: String?,
    val canPost: Boolean,
    val canManage: Boolean,
    val createdAt: String,
    val updatedAt: String,
)

public data class ChatFollower(
    val id: String,
    val name: String,
    val avatarUrl: String?,
    /** operator 또는 member */
    val role: String,
    val status: ChatFollowStatus,
    val at: String,
)

/** 내 소식. 같은 글에 온 같은 일은 한 줄로 모인다 */
public data class ChatNotice(
    val id: String,
    /** follow · follow_request · follow_accepted · reaction · comment · reply · mention · repost */
    val type: String,
    /** 가장 최근 사람부터 몇 명 */
    val users: List<ChatUser>,
    /** 모두 몇 명인지 */
    val count: Int,
    val postId: String?,
    val commentId: String?,
    val feed: String?,
    val text: String?,
    val read: Boolean,
    val at: String,
)

/** nextCursor 가 null 이면 끝이다. unread 는 100 까지만 센다 */
public data class ChatNoticePage(val items: List<ChatNotice>, val nextCursor: String?, val unread: Int)

/** 방금 온 소식 */
public data class ChatNoticeEvent(val type: String, val userId: String, val postId: String?, val feed: String?)

/** 추천 순서에 쓰는 태그. learned 는 내가 반응한 글에서 저절로 배운 것 */
public data class ChatInterests(val liked: List<String>, val hidden: List<String>, val learned: List<String>)

/** 번역한 글. source 는 원래 글의 언어 (알 수 없으면 null) */
public data class ChatPostTranslation(val target: String, val text: String, val source: String?)

/** 글 목록에서 고를 것 */
public data class ChatPostQuery @JvmOverloads constructor(
    val sort: ChatPostSort = ChatPostSort.LATEST,
    /** 이 종류의 피드만 (타임라인에서만). 스토리처럼 사라지는 글은 종류를 정해야 나온다 */
    val group: String? = null,
    val types: List<String> = emptyList(),
    /** 이 가운데 하나라도 있는 글 */
    val tags: List<String> = emptyList(),
    val userId: String? = null,
    val q: String? = null,
    /** 이때부터 (ISO 8601) */
    val since: String? = null,
    /** 이때 전까지 (ISO 8601) */
    val until: String? = null,
    /** data 의 값으로 거르기. 5개까지 */
    val where: Map<String, Any?> = emptyMap(),
    /** 넣지 않으면 콘솔에서 피드 종류마다 정한 대로 */
    val aggregate: ChatPostAggregate? = null,
    /** 한 번에 받을 글 수 (100까지) */
    val limit: Int = 20,
) {
    /** 거르지 않은 최신 순서인가 — 그러면 새 글을 맨 위에 끼워 넣어도 된다 */
    internal val isPlain: Boolean
        get() = sort == ChatPostSort.LATEST && types.isEmpty() && tags.isEmpty() && userId == null && q == null && since == null && until == null && where.isEmpty()
}

/** 새 피드. 콘솔에서 앱 사용자가 만들 수 있게 한 종류만 된다 */
public data class ChatCreateFeed @JvmOverloads constructor(
    val group: String,
    val name: String,
    /** 넣지 않으면 서버가 정한다 */
    val id: String? = null,
    val description: String? = null,
    val coverUrl: String? = null,
    val metadata: Map<String, Any?>? = null,
    val visibility: ChatFeedVisibility? = null,
    val post: ChatFeedPoster? = null,
)

/** 고칠 것만 넣는다. description 과 coverUrl 은 빈 문자열이면 뺀다 */
public data class ChatFeedUpdate @JvmOverloads constructor(
    val name: String? = null,
    val description: String? = null,
    val coverUrl: String? = null,
    val metadata: Map<String, Any?>? = null,
    val visibility: ChatFeedVisibility? = null,
    val post: ChatFeedPoster? = null,
)

/** 새 글 */
public data class ChatCreatePost @JvmOverloads constructor(
    val text: String = "",
    /** 올릴 피드 (5개까지). 넣지 않으면 내 피드 */
    val feeds: List<String> = emptyList(),
    val files: List<ChatFile> = emptyList(),
    val tags: List<String> = emptyList(),
    val mentions: List<String> = emptyList(),
    val data: Map<String, Any?>? = null,
    val type: String? = null,
    /** 공유할 글의 ID */
    val repostOf: String? = null,
    val expiresInHours: Int? = null,
    /** 실패한 글을 같은 값으로 다시 보내면 두 번 저장되지 않는다. 넣지 않으면 SDK 가 정한다 */
    val clientId: String? = null,
)

/** 고칠 것만 넣는다 */
public data class ChatPostUpdate @JvmOverloads constructor(
    val text: String? = null,
    val files: List<ChatFile>? = null,
    val tags: List<String>? = null,
    val mentions: List<String>? = null,
    val data: Map<String, Any?>? = null,
)

/** 새 댓글 */
public data class ChatCreateComment @JvmOverloads constructor(
    val text: String = "",
    /** 답글이면 원래 댓글의 ID */
    val parentId: String? = null,
    val files: List<ChatFile> = emptyList(),
    val mentions: List<String> = emptyList(),
    /** 실패한 댓글을 같은 값으로 다시 보내면 두 번 저장되지 않는다. 넣지 않으면 SDK 가 정한다 */
    val clientId: String? = null,
)

public enum class ChatCommentSort { LATEST, OLDEST, POPULAR }

public data class ChatCommentQuery @JvmOverloads constructor(
    /** 이 댓글의 답글만. 넣지 않으면 글에 바로 달린 댓글 */
    val parentId: String? = null,
    val sort: ChatCommentSort = ChatCommentSort.LATEST,
    val cursor: String? = null,
    val limit: Int = 50,
)
