package im.onecloud.onesdk.chat

/**
 * 활동 피드에서 일어나는 일. 필요한 것만 구현한다. 모두 메인 스레드에서 온다.
 * 같은 일이 두 번 올 수 있으므로 글과 댓글은 ID 로 맞춘다.
 */
public abstract class ChatFeedsListener {
    /** 팔로우한 피드에 새 글이 있다. 목록은 저절로 바뀌지 않고 [ChatPostList.fresh] 만 오른다 */
    public open fun onTimeline(feedId: String, postId: String, userId: String) {}

    /** 내 소식이 왔다 */
    public open fun onNotice(notice: ChatNoticeEvent) {}

    public open fun onUnreadNoticesChanged(unread: Int) {}

    /** 내가 한 일이나 실시간으로 글이 바뀌었다. 반응 · 저장이 실패해 되돌릴 때도 온다 */
    public open fun onPostChanged(post: ChatPost) {}

    /** 글이 지워졌거나 보고 있던 피드에서 빠졌다 */
    public open fun onPostDeleted(postId: String) {}

    /** 내가 쓴 댓글과, 보고 있는 피드의 글에 달린 댓글 */
    public open fun onCommentCreated(comment: ChatComment) {}

    public open fun onCommentUpdated(change: ChatCommentChange) {}

    public open fun onCommentDeleted(postId: String, commentId: String) {}

    /** 보고 있는 피드의 정보가 바뀌었다. [ChatFeeds.feed] 로 다시 받는다 */
    public open fun onFeedChanged(feedId: String) {}
}

/** 글 목록에서 일어나는 일. 모두 메인 스레드에서 온다 */
public abstract class ChatPostListListener {
    /** 글 · 고정한 글 · 새 글 수 가운데 하나가 바뀌었다 */
    public open fun onChanged(list: ChatPostList) {}

    /** 실시간 연결의 상태. 피드 하나의 목록에만 온다 */
    public open fun onStatusChanged(list: ChatPostList, status: ChatConnectionStatus) {}

    /** 새 글을 더 받을 수 없다 (피드가 지워짐 · 내보내짐) */
    public open fun onClosed(list: ChatPostList, error: ChatException) {}
}
