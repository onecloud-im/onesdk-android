package im.onecloud.onesdk.internal.chat

import im.onecloud.onesdk.chat.ChatChannelInfo
import im.onecloud.onesdk.chat.ChatMessage

/**
 * 번호 순서로 합친다. 같은 번호는 새것으로 바꾸고, 보내는 중인 글은 맨 뒤에 둔다.
 * 실시간으로 온 글에는 내가 누른 반응(mine)이 없으므로 [keepMine] 이면 가지고 있던 것을 남긴다.
 */
internal fun mergeMessages(old: List<ChatMessage>, next: List<ChatMessage>, keepMine: Boolean = true): List<ChatMessage> {
    val by = java.util.TreeMap<Long, ChatMessage>()
    for (m in old) if (m.seq > 0) by[m.seq] = m
    for (m in next) {
        val was = by[m.seq]
        by[m.seq] = if (keepMine && was != null && was.mine.isNotEmpty()) m.copy(mine = was.mine) else m
    }
    return by.values + old.filter { it.seq == 0L }
}

/** 여기까지 읽은 것으로 고친다. 뒤로 가지는 않는다 */
internal fun ChatChannelInfo.readTo(seq: Long): ChatChannelInfo {
    val m = my ?: return this
    if (seq <= m.readSeq) return this
    return copy(my = m.copy(readSeq = seq, unread = maxOf(0L, this.seq - seq), mentioned = m.mentioned && this.seq > seq))
}
