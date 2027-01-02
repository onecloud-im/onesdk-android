package im.onecloud.onesdk.internal.chat

import im.onecloud.onesdk.chat.ChatAuthor
import im.onecloud.onesdk.chat.ChatCallInfo
import im.onecloud.onesdk.chat.ChatChannelInfo
import im.onecloud.onesdk.chat.ChatChannelType
import im.onecloud.onesdk.chat.ChatComment
import im.onecloud.onesdk.chat.ChatFeed
import im.onecloud.onesdk.chat.ChatFeedPoster
import im.onecloud.onesdk.chat.ChatFeedSettings
import im.onecloud.onesdk.chat.ChatFeedVisibility
import im.onecloud.onesdk.chat.ChatFile
import im.onecloud.onesdk.chat.ChatFollowStatus
import im.onecloud.onesdk.chat.ChatFollower
import im.onecloud.onesdk.chat.ChatLastMessage
import im.onecloud.onesdk.chat.ChatLinkPreview
import im.onecloud.onesdk.chat.ChatMe
import im.onecloud.onesdk.chat.ChatMember
import im.onecloud.onesdk.chat.ChatMembership
import im.onecloud.onesdk.chat.ChatMessage
import im.onecloud.onesdk.chat.ChatNotice
import im.onecloud.onesdk.chat.ChatPoll
import im.onecloud.onesdk.chat.ChatPollInput
import im.onecloud.onesdk.chat.ChatPollOption
import im.onecloud.onesdk.chat.ChatPost
import im.onecloud.onesdk.chat.ChatPostCounts
import im.onecloud.onesdk.chat.ChatPostGroup
import im.onecloud.onesdk.chat.ChatPostMine
import im.onecloud.onesdk.chat.ChatQuote
import im.onecloud.onesdk.chat.ChatPermission
import im.onecloud.onesdk.chat.ChatRepost
import im.onecloud.onesdk.chat.ChatRinging
import im.onecloud.onesdk.chat.ChatRole
import im.onecloud.onesdk.chat.ChatUser
import im.onecloud.onesdk.internal.bool
import im.onecloud.onesdk.internal.int
import im.onecloud.onesdk.internal.list
import im.onecloud.onesdk.internal.long
import im.onecloud.onesdk.internal.obj
import im.onecloud.onesdk.internal.str

/** 서버가 준 JSON → 채팅 모델. 모르는 값이 와도 예외를 던지지 않는다 */
internal typealias JsonMap = Map<String, Any?>

@Suppress("UNCHECKED_CAST")
internal fun JsonMap.objects(key: String): List<JsonMap> = list(key).orEmpty().mapNotNull { it as? JsonMap }

internal fun JsonMap.strings(key: String): List<String> = list(key).orEmpty().mapNotNull { it as? String }

internal fun JsonMap.longs(key: String): List<Long> = list(key).orEmpty().mapNotNull { (it as? Number)?.toLong() }

internal fun JsonMap.ints(key: String): List<Int> = list(key).orEmpty().mapNotNull { (it as? Number)?.toInt() }

internal object ChatParsing {
    fun user(m: JsonMap): ChatUser = ChatUser(m.str("id").orEmpty(), m.str("name").orEmpty(), m.str("avatarUrl"))

    fun me(m: JsonMap): ChatMe {
        val files = m.obj("files").orEmpty()
        return ChatMe(
            id = m.str("id").orEmpty(),
            name = m.str("name").orEmpty(),
            avatarUrl = m.str("avatarUrl"),
            metadata = m.obj("metadata").orEmpty(),
            blocked = m.strings("blocked"),
            mutes = m.strings("mutes"),
            filesEnabled = files.bool("enabled") ?: false,
            fileMaxMb = files.int("maxMb") ?: 0,
            fileTypes = files.strings("types"),
            translateLanguages = m.obj("translate")?.takeIf { it.bool("enabled") == true }?.strings("languages").orEmpty(),
            messageMax = m.int("messageMax") ?: 0,
            inbox = m.str("inbox").orEmpty(),
            feeds = m.obj("feeds")?.let { ChatFeedSettings(it.bool("enabled") ?: false, it.int("postMax") ?: 0, it.int("commentMax") ?: 0) } ?: ChatFeedSettings(),
            fileExtensions = files.strings("extensions"),
            fileBlockedExtensions = files.strings("blockedExtensions"),
        )
    }

    fun file(m: JsonMap): ChatFile =
        ChatFile(m.str("key"), m.str("url"), m.str("name").orEmpty(), m.str("type"), m.long("size"), m.long("durationMs"), m.ints("waveform"))

    fun fileBody(f: ChatFile): Map<String, Any?> =
        linkedMapOf("key" to f.key, "url" to f.url, "name" to f.name, "type" to f.type, "size" to f.size, "durationMs" to f.durationMs, "waveform" to f.waveform.ifEmpty { null }).filterValues { it != null }

    fun poll(m: JsonMap): ChatPoll = ChatPoll(
        question = m.str("question").orEmpty(),
        options = m.objects("options").map { ChatPollOption(it.str("text").orEmpty(), it.int("votes") ?: 0) },
        voters = m.int("voters") ?: 0,
        multiple = m.bool("multiple") ?: false,
        closesAt = m.str("closesAt"),
        closed = m.bool("closed") ?: false,
    )

    /** 아직 보내지 않은 투표. 아무도 투표하지 않은 모양으로 보인다 */
    fun draft(p: ChatPollInput): ChatPoll = ChatPoll(p.question, p.options.map { ChatPollOption(it, 0) }, multiple = p.multiple, closesAt = p.closesAt)

    fun pollBody(p: ChatPoll): Map<String, Any?> =
        linkedMapOf("question" to p.question, "options" to p.options.map { it.text }, "multiple" to if (p.multiple) true else null, "closesAt" to p.closesAt).filterValues { it != null }

    fun reactions(m: JsonMap?): Map<String, Int> = m.orEmpty().mapNotNull { (k, v) -> (v as? Number)?.let { k to it.toInt() } }.toMap()

    fun message(m: JsonMap): ChatMessage = ChatMessage(
        seq = m.long("seq") ?: 0L,
        kind = m.str("kind") ?: "text",
        text = m.str("text").orEmpty(),
        at = m.str("at").orEmpty(),
        user = m.obj("user")?.let { ChatAuthor(it.str("id").orEmpty(), it.str("name").orEmpty(), it.str("role").orEmpty()) },
        replyTo = m.long("replyTo"),
        quote = m.obj("quote")?.let { ChatQuote(it.str("name"), it.str("text")) },
        files = m.objects("files").map(::file),
        mentions = m.strings("mentions"),
        data = m.obj("data"),
        replies = m.int("replies") ?: 0,
        reactions = reactions(m.obj("reactions")),
        pinned = m.bool("pinned") ?: false,
        editedAt = m.str("editedAt"),
        forwarded = m.bool("forwarded") ?: false,
        poll = m.obj("poll")?.let(::poll),
        preview = m.obj("preview")?.let { ChatLinkPreview(it.str("url").orEmpty(), it.str("title").orEmpty(), it.str("description"), it.str("image"), it.str("site")) },
    )

    fun member(m: JsonMap): ChatMember = ChatMember(
        id = m.str("id").orEmpty(),
        name = m.str("name").orEmpty(),
        avatarUrl = m.str("avatarUrl"),
        role = role(m.str("role")),
        readSeq = m.long("readSeq") ?: 0L,
        online = m.bool("online") ?: false,
        joinedAt = m.str("joinedAt").orEmpty(),
    )

    fun role(v: String?): ChatRole = v?.let(::ChatRole) ?: ChatRole.MEMBER

    private val permissions = ChatPermission.values().associateBy { it.key }

    /** 모르는 권한은 버린다 — 새 서버와 옛 앱 */
    private fun permissions(keys: List<String>): Set<ChatPermission> = keys.mapNotNullTo(LinkedHashSet()) { permissions[it] }

    fun lastMessage(m: JsonMap): ChatLastMessage =
        ChatLastMessage(m.long("seq") ?: 0L, m.str("text").orEmpty(), m.str("userId"), m.str("name"), m.str("at").orEmpty())

    fun channel(m: JsonMap): ChatChannelInfo = ChatChannelInfo(
        id = m.str("id").orEmpty(),
        type = when (m.str("type")) {
            "direct" -> ChatChannelType.DIRECT
            "open" -> ChatChannelType.OPEN
            else -> ChatChannelType.GROUP
        },
        name = m.str("name").orEmpty(),
        description = m.str("description").orEmpty(),
        coverUrl = m.str("coverUrl"),
        metadata = m.obj("metadata").orEmpty(),
        key = m.str("key"),
        joinable = m.bool("joinable") ?: false,
        frozen = m.bool("frozen") ?: false,
        slowModeSec = m.int("slowModeSec") ?: 0,
        members = m.int("members") ?: 0,
        users = m.objects("users").map(::user),
        pins = m.longs("pins"),
        seq = m.long("seq") ?: 0L,
        lastMessage = m.obj("lastMessage")?.let(::lastMessage),
        call = m.obj("call")?.let { c ->
            ChatCallInfo(
                id = c.str("id").orEmpty(),
                startedAt = c.str("startedAt").orEmpty(),
                startedBy = c.str("startedBy").orEmpty(),
                ringing = c.obj("ringing")?.let { ChatRinging(it.bool("video") ?: false, user(it.obj("from").orEmpty())) },
            )
        },
        lastAt = m.str("lastAt"),
        createdAt = m.str("createdAt").orEmpty(),
        permissions = permissions(m.strings("permissions")),
        my = m.obj("my")?.let {
            ChatMembership(
                role = role(it.str("role")),
                muted = it.bool("muted") ?: false,
                readSeq = it.long("readSeq") ?: 0L,
                unread = it.long("unread") ?: 0L,
                mentioned = it.bool("mentioned") ?: false,
                fromSeq = it.long("fromSeq") ?: 0L,
                starred = it.bool("starred") ?: false,
                archived = it.bool("archived") ?: false,
            )
        },
    )

    // ───────── 피드 ─────────

    fun postCounts(m: JsonMap): ChatPostCounts {
        val reactions = reactions(m.obj("reactions"))
        return ChatPostCounts(
            reactions = reactions,
            reactionTotal = m.int("reactionTotal") ?: reactions.values.sum(),
            comments = m.int("comments") ?: 0,
            reposts = m.int("reposts") ?: 0,
            bookmarks = m.int("bookmarks") ?: 0,
            views = m.int("views") ?: 0,
        )
    }

    fun post(m: JsonMap): ChatPost = ChatPost(
        id = m.str("id").orEmpty(),
        type = m.str("type") ?: "post",
        user = user(m.obj("user").orEmpty()),
        text = m.str("text").orEmpty(),
        files = m.objects("files").map(::file),
        data = m.obj("data").orEmpty(),
        tags = m.strings("tags"),
        createdAt = m.str("createdAt").orEmpty(),
        editedAt = m.str("editedAt"),
        feeds = m.strings("feeds"),
        isPublic = m.bool("public") ?: false,
        mentions = m.strings("mentions"),
        repostOf = m.obj("repostOf")?.let { ChatRepost(it.str("id").orEmpty(), it.obj("post")?.let(::post)) },
        counts = postCounts(m.obj("counts").orEmpty()),
        mine = m.obj("mine")?.let { ChatPostMine(it.strings("reactions"), it.bool("bookmarked") ?: false, it.bool("seen") ?: false) } ?: ChatPostMine(),
        hidden = m.bool("hidden") ?: false,
        expiresAt = m.str("expiresAt"),
    )

    fun postGroup(m: JsonMap): ChatPostGroup {
        val posts = m.objects("posts").map(::post)
        return ChatPostGroup(m.str("key").orEmpty(), m.int("count") ?: posts.size, m.objects("users").map(::user), posts)
    }

    fun comment(m: JsonMap): ChatComment = ChatComment(
        id = m.str("id").orEmpty(),
        postId = m.str("postId").orEmpty(),
        parentId = m.str("parentId"),
        depth = m.int("depth") ?: 0,
        user = m.obj("user")?.let(::user),
        text = m.str("text").orEmpty(),
        files = m.objects("files").map(::file),
        mentions = m.strings("mentions"),
        reactions = reactions(m.obj("reactions")),
        mine = m.strings("mine"),
        replies = m.int("replies") ?: 0,
        deleted = m.bool("deleted") ?: false,
        hidden = m.bool("hidden") ?: false,
        createdAt = m.str("createdAt").orEmpty(),
        editedAt = m.str("editedAt"),
    )

    fun followStatus(v: String?): ChatFollowStatus? = when (v) {
        "active" -> ChatFollowStatus.ACTIVE
        "pending" -> ChatFollowStatus.PENDING
        else -> null
    }

    /** 모르는 공개 범위는 가장 좁은 것으로 본다 */
    fun feed(m: JsonMap): ChatFeed = ChatFeed(
        id = m.str("id").orEmpty(),
        roomId = m.str("roomId").orEmpty(),
        group = m.str("group").orEmpty(),
        name = m.str("name").orEmpty(),
        description = m.str("description"),
        coverUrl = m.str("coverUrl"),
        metadata = m.obj("metadata").orEmpty(),
        visibility = when (m.str("visibility")) {
            "public" -> ChatFeedVisibility.PUBLIC
            "followers" -> ChatFeedVisibility.FOLLOWERS
            else -> ChatFeedVisibility.PRIVATE
        },
        post = when (m.str("post")) {
            "anyone" -> ChatFeedPoster.ANYONE
            "followers" -> ChatFeedPoster.FOLLOWERS
            else -> ChatFeedPoster.OWNER
        },
        owner = m.obj("owner")?.let(::user),
        followers = m.int("followers") ?: 0,
        following = followStatus(m.str("following")),
        role = m.str("role"),
        canPost = m.bool("canPost") ?: false,
        canManage = m.bool("canManage") ?: false,
        createdAt = m.str("createdAt").orEmpty(),
        updatedAt = m.str("updatedAt").orEmpty(),
    )

    fun follower(m: JsonMap): ChatFollower = ChatFollower(
        id = m.str("id").orEmpty(),
        name = m.str("name").orEmpty(),
        avatarUrl = m.str("avatarUrl"),
        role = m.str("role") ?: "member",
        status = followStatus(m.str("status")) ?: ChatFollowStatus.ACTIVE,
        at = m.str("at").orEmpty(),
    )

    fun notice(m: JsonMap): ChatNotice {
        val users = m.objects("users").map(::user)
        return ChatNotice(
            id = m.str("id").orEmpty(),
            type = m.str("type").orEmpty(),
            users = users,
            count = m.int("count") ?: users.size,
            postId = m.str("postId"),
            commentId = m.str("commentId"),
            feed = m.str("feed"),
            text = m.str("text"),
            read = m.bool("read") ?: false,
            at = m.str("at").orEmpty(),
        )
    }
}
