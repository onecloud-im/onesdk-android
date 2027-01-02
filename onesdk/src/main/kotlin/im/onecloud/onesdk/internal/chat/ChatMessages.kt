package im.onecloud.onesdk.internal.chat

import im.onecloud.onesdk.chat.ChatChannelInfo
import im.onecloud.onesdk.chat.ChatMessage

/**
 * 번호 순서로 합친다. 같은 번호는 새것으로 바꾸고, 보내는 중인 글은 맨 뒤에 둔다.
 * 실시간으로 온 글에는 내가 누른 반응(mine)과 투표(voted)가 없으므로 [keepMine] 이면 가지고 있던 것을 남긴다.
 */
internal fun mergeMessages(old: List<ChatMessage>, next: List<ChatMessage>, keepMine: Boolean = true): List<ChatMessage> {
    val by = java.util.TreeMap<Long, ChatMessage>()
    for (m in old) if (m.seq > 0) by[m.seq] = m
    for (m in next) {
        val was = by[m.seq]
        by[m.seq] = if (keepMine && was != null) m.keepMine(was) else m
    }
    return by.values + old.filter { it.seq == 0L }
}

/** [was] 에서 내가 누른 반응과 투표를 옮긴다 */
internal fun ChatMessage.keepMine(was: ChatMessage): ChatMessage =
    if (was.mine.isEmpty() && was.voted.isEmpty()) this else copy(mine = mine.ifEmpty { was.mine }, voted = voted.ifEmpty { was.voted })

/** 여기까지 읽은 것으로 고친다. 뒤로 가지는 않는다 */
internal fun ChatChannelInfo.readTo(seq: Long): ChatChannelInfo {
    val m = my ?: return this
    if (seq <= m.readSeq) return this
    return copy(my = m.copy(readSeq = seq, unread = maxOf(0L, this.seq - seq), mentioned = m.mentioned && this.seq > seq))
}
