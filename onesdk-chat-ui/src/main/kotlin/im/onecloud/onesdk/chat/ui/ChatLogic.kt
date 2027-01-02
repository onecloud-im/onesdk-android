package im.onecloud.onesdk.chat.ui

import im.onecloud.onesdk.chat.ChatFile
import im.onecloud.onesdk.chat.ChatMember
import im.onecloud.onesdk.chat.ChatMessage
import im.onecloud.onesdk.chat.ChatPermission
import im.onecloud.onesdk.chat.ChatRole
import im.onecloud.onesdk.chat.ChatSendState
import java.util.TimeZone
import java.util.UUID

internal const val MAX_FILES = 10
private const val GROUP_MS = 5 * 60_000L

/** 대화 화면의 한 줄 */
internal sealed interface ChatRow {
    val key: String

    data class Day(override val key: String, val at: Long) : ChatRow

    /** 여기부터 안 읽은 글 */
    data object New : ChatRow {
        override val key: String get() = "new"
    }

    data class System(override val key: String, val message: ChatMessage) : ChatRow

    data class Message(
        override val key: String,
        val message: ChatMessage,
        /** 이름과 사진을 보인다. 이어 쓴 글이면 아니다 */
        val first: Boolean,
        /** 읽은 사람 수. 내 마지막 글에만 있다 */
        val read: Int,
    ) : ChatRow
}

internal fun keyOf(m: ChatMessage): String = m.local?.id ?: m.seq.toString()

/**
 * 글 목록을 화면의 줄로 바꾼다 — 날짜 · 새 메시지 · 이어 쓴 글 묶기.
 * @param readTo 여기까지 읽고 나갔다. null 이면 "새 메시지" 를 넣지 않는다
 * @param reads 사람 → 읽은 번호. null 이면 읽은 수를 세지 않는다
 */
internal fun chatRows(messages: List<ChatMessage>, me: String, readTo: Long? = null, reads: Map<String, Long>? = null, zone: TimeZone = TimeZone.getDefault()): List<ChatRow> {
    val out = ArrayList<ChatRow>(messages.size + 8)
    val last = messages.lastOrNull { it.local == null && it.user?.id == me }
    var prev: ChatMessage? = null
    var marked = readTo == null
    for (m in messages) {
        val key = keyOf(m)
        val at = millisOf(m.at) ?: 0L
        val before = prev?.let { millisOf(it.at) ?: 0L }
        val day = before == null || dayOf(before, zone) != dayOf(at, zone)
        if (day) out.add(ChatRow.Day("day:$key", at))
        val fresh = !marked && m.seq > (readTo ?: 0L) && m.user?.id != me
        if (fresh) {
            marked = true
            out.add(ChatRow.New)
        }
        if (m.kind == "system") {
            out.add(ChatRow.System(key, m))
        } else {
            val first = fresh || day || prev?.user?.id != m.user?.id || prev?.kind != m.kind || m.replyTo != null || at - (before ?: 0L) > GROUP_MS
            val read = if (m === last && reads != null) reads.count { (id, seq) -> id != me && seq >= m.seq } else 0
            out.add(ChatRow.Message(key, m, first, read))
        }
        prev = m
    }
    return out
}

/** 답글 창의 글. 받아 온 답글에 실시간으로 바뀐 것을 합친다 */
internal fun threadMessages(root: Long, loaded: List<ChatMessage>, live: List<ChatMessage>, gone: Set<Long> = emptySet()): List<ChatMessage> {
    val now = live.filter { it.replyTo == root }
    val saved = (loaded + now).filter { it.local == null && it.seq !in gone }.associateBy { it.seq }
    return saved.values.sortedBy { it.seq } + now.filter { it.local != null }
}

internal enum class MessageAction { REPLY, THREAD, TRANSLATE, FORWARD, COPY, END_POLL, EDIT, PIN, REPORT, REMOVE, RETRY, DISCARD }

/** 이 글에 할 수 있는 일. 권한이 없는 것은 넣지 않는다 */
internal fun messageActions(m: ChatMessage, me: String, can: (ChatPermission) -> Boolean, translate: Boolean, thread: Boolean = false): List<MessageAction> {
    m.local?.let { return if (it.state == ChatSendState.FAILED) listOf(MessageAction.RETRY, MessageAction.DISCARD) else emptyList() }
    if (m.kind == "system") return emptyList()
    val mine = m.user?.id == me
    return listOf(
        MessageAction.REPLY to (!thread && can(ChatPermission.MESSAGE_SEND)),
        MessageAction.TRANSLATE to (translate && !mine && m.text.isNotEmpty() && can(ChatPermission.MESSAGE_TRANSLATE)),
        MessageAction.FORWARD to (m.kind == "text"),
        MessageAction.COPY to m.text.isNotEmpty(),
        MessageAction.END_POLL to (m.poll != null && !pollEnded(m.poll!!) && (mine || can(ChatPermission.MESSAGE_MODERATE))),
        MessageAction.EDIT to (mine && m.poll == null && can(ChatPermission.MESSAGE_EDIT)),
        MessageAction.PIN to can(ChatPermission.MESSAGE_PIN),
        MessageAction.REPORT to !mine,
        MessageAction.REMOVE to ((mine && can(ChatPermission.MESSAGE_DELETE)) || can(ChatPermission.MESSAGE_MODERATE)),
    ).filter { it.second }.map { it.first }
}

internal enum class MemberAction { DIRECT, REPORT, BLOCK, UNBLOCK, KICK }

/**
 * 이 멤버에게 할 수 있는 일. 나에게는 없다
 * @param direct 1:1 대화를 열 수 있는 화면인가
 */
internal fun memberActions(id: String, me: String, blocked: Boolean, direct: Boolean, kick: Boolean): List<MemberAction> {
    if (id == me) return emptyList()
    return listOf(
        MemberAction.DIRECT to (direct && !blocked),
        MemberAction.REPORT to true,
        MemberAction.BLOCK to !blocked,
        MemberAction.UNBLOCK to blocked,
        MemberAction.KICK to kick,
    ).filter { it.second }.map { it.first }
}

/** 나 · 운영자 · 접속 중인 사람 · 이름 순서 */
internal fun sortedMembers(members: List<ChatMember>, me: String): List<ChatMember> =
    members.sortedWith(compareBy({ it.id != me }, { it.role != ChatRole.OPERATOR }, { !it.online }, { it.name.lowercase() }))

/** 글을 쓸 수 없는 까닭. 쓸 수 있으면 null */
internal fun blockedNote(banned: Boolean, frozen: Boolean, can: (ChatPermission) -> Boolean): Int? = when {
    banned -> R.string.onesdk_chat_banned
    frozen && !can(ChatPermission.LIMITS_BYPASS) -> R.string.onesdk_chat_frozen
    !can(ChatPermission.MESSAGE_SEND) -> R.string.onesdk_chat_blocked
    else -> null
}

// ───────── 입력창 ─────────

/** file 은 다 올라가면 생긴다 */
internal data class DraftFile(
    val id: String,
    val name: String,
    val file: ChatFile? = null,
    val type: String? = null,
    val size: Long = 0,
    /** 미리 보기를 그릴 기기 안의 주소 */
    val source: String? = null,
    /** 올린 만큼 (0 에서 100) */
    val percent: Int = 0,
)

/** 쓰고 있는 글. 메시지 · 글 · 댓글이 함께 쓴다 */
internal data class Draft(
    val text: String = "",
    val files: List<DraftFile> = emptyList(),
    val replyTo: ChatMessage? = null,
    val editing: ChatMessage? = null,
    /** 고치기를 시작하기 전에 쓰던 글 */
    val kept: String = "",
    /** 실패해서 다시 보내도 두 번 저장되지 않게 하는 값 */
    val id: String = UUID.randomUUID().toString(),
) {
    fun reply(m: ChatMessage): Draft = restored().copy(replyTo = m)

    fun edit(m: ChatMessage): Draft = copy(editing = m, replyTo = null, text = m.text, kept = if (editing != null) kept else text)

    fun cancel(): Draft = restored().copy(replyTo = null)

    /** 고치기를 마치면 쓰던 글과 파일이 돌아온다 */
    fun sent(): Draft = if (editing != null) restored() else Draft()

    private fun restored(): Draft = if (editing != null) copy(editing = null, text = kept, kept = "") else this

    fun addFile(id: String, name: String, type: String? = null, size: Long = 0, source: String? = null): Draft =
        copy(files = files + DraftFile(id, name, type = type, size = size, source = source))

    fun hasFile(id: String): Boolean = files.any { it.id == id }

    /** 보이는 숫자가 그대로면 화면을 다시 그리지 않게 자신을 돌려준다 */
    fun progress(id: String, ratio: Double): Draft {
        val percent = (ratio * 100).toInt().coerceIn(0, 100)
        return if (files.none { it.id == id && it.percent != percent }) this else copy(files = files.map { if (it.id == id) it.copy(percent = percent) else it })
    }

    fun uploaded(id: String, file: ChatFile): Draft = copy(files = files.map { if (it.id == id) it.copy(file = file) else it })

    fun removeFile(id: String): Draft = copy(files = files.filter { it.id != id })

    val ready: List<ChatFile> get() = files.mapNotNull { it.file }

    /** 보낼 것이 있고, 올리는 중인 파일이 없는가 */
    fun canSubmit(max: Int = 0): Boolean {
        val body = text.trim()
        if (max > 0 && body.length > max) return false
        if (editing != null) return body.isNotEmpty() && body != editing.text
        return (body.isNotEmpty() || files.isNotEmpty()) && files.all { it.file != null }
    }
}
