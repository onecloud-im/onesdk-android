package im.onecloud.onesdk.chat

/** 사용자의 채팅에서 일어나는 일. 필요한 것만 구현한다. 모두 메인 스레드에서 온다 */
public abstract class ChatClientListener {
    /** 내 채널 목록이 바뀌었다 (위에 고정한 것 먼저, 그다음 최근 글 순서) */
    public open fun onChannelsChanged(channels: List<ChatChannel>) {}

    public open fun onUnreadChanged(unread: ChatUnread) {}

    public open fun onStatusChanged(status: ChatConnectionStatus) {}

    /** 전화가 왔다. 음성 · 영상은 이 SDK 에 들어 있지 않다 */
    public open fun onCall(call: ChatIncomingCall) {}

    public open fun onCallEnded(channelId: String, callId: String) {}

    public open fun onCallDeclined(channelId: String, callId: String, userId: String) {}

    /** 새 글이 왔다. 열어 두지 않은 채널의 글도 온다 */
    public open fun onNotification(channel: ChatChannel, mentioned: Boolean) {}

    /** 더 쓸 수 없다 (토큰 취소 · 이용 정지) */
    public open fun onClosed(error: ChatException) {}
}

/** 채널에서 일어나는 일. 필요한 것만 구현한다. 모두 메인 스레드에서 온다 */
public abstract class ChatChannelListener {
    /** 글 목록이 바뀌었다 */
    public open fun onMessagesChanged(channel: ChatChannel, messages: List<ChatMessage>) {}

    /** 새로 온 글. 처음 불러온 글에는 부르지 않는다 */
    public open fun onMessage(channel: ChatChannel, message: ChatMessage) {}

    public open fun onInfoChanged(channel: ChatChannel, info: ChatChannelInfo) {}

    public open fun onMembersChanged(channel: ChatChannel, members: List<ChatMember>) {}

    /** 지금 글을 쓰고 있는 사람들 */
    public open fun onTypingChanged(channel: ChatChannel, users: List<ChatUser>) {}

    /** 다른 사람이 어디까지 읽었는지 */
    public open fun onRead(channel: ChatChannel, userId: String, seq: Long) {}

    public open fun onOnlineChanged(channel: ChatChannel, online: Int) {}

    public open fun onStatusChanged(channel: ChatChannel, status: ChatConnectionStatus) {}

    /** 말할 수 없게 되었거나 풀렸다. until 이 null 이면 끝이 정해지지 않은 것이다 */
    public open fun onAccessChanged(channel: ChatChannel, banned: Boolean, until: String?) {}

    /** 통화가 시작되었거나 끝났거나 사람 수가 바뀌었다 */
    public open fun onCall(channel: ChatChannel, call: ChatCallEvent) {}

    /** 더 볼 수 없다 (내보내짐 · 지워짐) */
    public open fun onClosed(channel: ChatChannel, error: ChatException) {}
}
