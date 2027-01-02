package im.onecloud.onesdk.chat.ui

import androidx.compose.ui.graphics.Color
import im.onecloud.onesdk.chat.ChatAuthor
import im.onecloud.onesdk.chat.ChatException
import im.onecloud.onesdk.chat.ChatFile
import im.onecloud.onesdk.chat.ChatFileLimits
import im.onecloud.onesdk.chat.ChatLocal
import im.onecloud.onesdk.chat.ChatMember
import im.onecloud.onesdk.chat.ChatMessage
import im.onecloud.onesdk.chat.ChatPermission
import im.onecloud.onesdk.chat.ChatRole
import im.onecloud.onesdk.chat.ChatSendState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class ChatLogicTest {
    private val seoul = TimeZone.getTimeZone("Asia/Seoul")

    private fun m(seq: Long, by: String, at: String, text: String = "글 $seq", kind: String = "text", replyTo: Long? = null, local: ChatLocal? = null) =
        ChatMessage(seq, kind, text, "2027-01-0${at}:00.000Z", ChatAuthor(by, by, "viewer"), replyTo, local = local)

    private fun List<ChatRow>.brief() = map {
        when (it) {
            is ChatRow.Day -> "day"
            ChatRow.New -> "new"
            is ChatRow.System -> "system"
            is ChatRow.Message -> "${it.message.seq}${if (it.first) "*" else ""}${if (it.read > 0) " 읽음${it.read}" else ""}"
        }
    }

    // ───────── 대화의 줄 ─────────

    @Test
    fun groupsMessagesOfOnePersonWithinFiveMinutes() {
        val all = listOf(m(1, "lee", "1T01:00"), m(2, "lee", "1T01:05"), m(3, "lee", "1T01:11"), m(4, "kim", "1T01:11"), m(5, "kim", "1T01:12", replyTo = 1), m(6, "kim", "1T01:12"))
        assertEquals(listOf("day", "1*", "2", "3*", "4*", "5*", "6"), chatRows(all, "kim", zone = seoul).brief())
    }

    @Test
    fun separatesDaysInViewersTimeZone() {
        // 서울에서는 15:00Z 에 날이 바뀐다
        val all = listOf(m(1, "lee", "1T14:59"), m(2, "lee", "1T15:00"))
        assertEquals(listOf("day", "1*", "day", "2*"), chatRows(all, "kim", zone = seoul).brief())
        assertEquals(listOf("day", "1*", "2"), chatRows(all, "kim", zone = TimeZone.getTimeZone("UTC")).brief())
    }

    @Test
    fun marksFirstUnreadMessageOfOthers() {
        val all = listOf(m(1, "lee", "1T01:00"), m(2, "kim", "1T01:00"), m(3, "lee", "1T01:00"), m(4, "lee", "1T01:00"))
        assertEquals(listOf("day", "1*", "2*", "new", "3*", "4"), chatRows(all, "kim", readTo = 1, zone = seoul).brief())
        assertFalse(ChatRow.New in chatRows(all, "kim", readTo = 4, zone = seoul))
        assertFalse(ChatRow.New in chatRows(all, "kim", zone = seoul))
    }

    @Test
    fun countsReadersOnMyLastSavedMessageOnly() {
        val sending = m(0, "kim", "1T01:01", local = ChatLocal("c1", ChatSendState.SENDING))
        val all = listOf(m(1, "kim", "1T01:00"), m(2, "kim", "1T01:00"), m(3, "system", "1T01:00", kind = "system"), sending)
        val rows = chatRows(all, "kim", reads = mapOf("kim" to 9, "lee" to 2, "park" to 1), zone = seoul)
        assertEquals(listOf("day", "1*", "2 읽음1", "system", "0*"), rows.brief())
        assertEquals("c1", rows.last().key)
        assertEquals(rows.size, rows.map { it.key }.toSet().size)
    }

    @Test
    fun threadMergesLoadedAndLiveReplies() {
        val loaded = listOf(m(2, "lee", "1T01:00", replyTo = 1), m(3, "lee", "1T01:00", replyTo = 1))
        val live = listOf(m(3, "lee", "1T01:00", "고침", replyTo = 1), m(4, "lee", "1T01:00"), m(5, "kim", "1T01:00", replyTo = 1), m(0, "kim", "1T01:00", replyTo = 1, local = ChatLocal("c", ChatSendState.SENDING)))
        val got = threadMessages(1, loaded, live, gone = setOf(2))
        assertEquals(listOf(3L, 5L, 0L), got.map { it.seq })
        assertEquals("고침", got[0].text)
    }

    // ───────── 권한 ─────────

    private fun actions(m: ChatMessage, vararg can: ChatPermission, translate: Boolean = true, thread: Boolean = false) = messageActions(m, "kim", { it in can }, translate, thread)

    @Test
    fun hidesActionsWithoutPermission() {
        val mine = m(1, "kim", "1T01:00")
        val other = m(2, "lee", "1T01:00")
        assertEquals(listOf(MessageAction.FORWARD, MessageAction.COPY), actions(mine))
        assertEquals(listOf(MessageAction.FORWARD, MessageAction.COPY, MessageAction.REPORT), actions(other))
        assertEquals(listOf(MessageAction.REPLY, MessageAction.FORWARD, MessageAction.COPY, MessageAction.EDIT, MessageAction.REMOVE), actions(mine, ChatPermission.MESSAGE_SEND, ChatPermission.MESSAGE_EDIT, ChatPermission.MESSAGE_DELETE))
        assertEquals(listOf(MessageAction.TRANSLATE, MessageAction.FORWARD, MessageAction.COPY, MessageAction.REPORT), actions(other, ChatPermission.MESSAGE_TRANSLATE, ChatPermission.MESSAGE_EDIT, ChatPermission.MESSAGE_DELETE))
        assertFalse(MessageAction.TRANSLATE in actions(other, ChatPermission.MESSAGE_TRANSLATE, translate = false))
        assertTrue(MessageAction.REMOVE in actions(other, ChatPermission.MESSAGE_MODERATE))
        assertFalse(MessageAction.REPLY in actions(other, ChatPermission.MESSAGE_SEND, thread = true))
        assertEquals(emptyList<MessageAction>(), actions(m(3, "", "1T01:00", kind = "system"), ChatPermission.MESSAGE_MODERATE))
        assertEquals(listOf(MessageAction.RETRY, MessageAction.DISCARD), actions(mine.copy(local = ChatLocal("c", ChatSendState.FAILED))))
        assertEquals(emptyList<MessageAction>(), actions(mine.copy(local = ChatLocal("c", ChatSendState.SENDING))))
    }

    @Test
    fun explainsWhyWritingIsBlocked() {
        val all = setOf(ChatPermission.MESSAGE_SEND, ChatPermission.LIMITS_BYPASS)
        assertEquals(R.string.onesdk_chat_banned, blockedNote(true, false) { it in all })
        assertNull(blockedNote(false, true) { it in all })
        assertEquals(R.string.onesdk_chat_frozen, blockedNote(false, true) { it == ChatPermission.MESSAGE_SEND })
        assertEquals(R.string.onesdk_chat_blocked, blockedNote(false, false) { false })
    }

    // ───────── 입력창 ─────────

    @Test
    fun editingKeepsWhatWasBeingWritten() {
        val file = ChatFile(key = "k", name = "a.jpg")
        val writing = Draft("쓰던 글").addFile("f", "a.jpg")
        assertFalse(writing.canSubmit())
        val ready = writing.uploaded("f", file)
        assertTrue(ready.canSubmit())
        assertEquals(listOf(file), ready.ready)

        val editing = ready.reply(m(1, "lee", "1T01:00")).edit(m(2, "kim", "1T01:00", "원래"))
        assertNull(editing.replyTo)
        assertEquals("원래", editing.text)
        assertFalse(editing.canSubmit())
        assertTrue(editing.copy(text = "고침").canSubmit())
        // 다른 글로 옮겨 고쳐도 쓰던 글은 남는다
        assertEquals("쓰던 글", editing.edit(m(3, "kim", "1T01:00")).cancel().text)
        assertEquals("쓰던 글", editing.copy(text = "고침").sent().text)
        assertEquals(1, editing.sent().files.size)
        assertEquals("쓰던 글", editing.reply(m(1, "lee", "1T01:00")).text)
        assertEquals("", ready.sent().text)
        assertNotEquals(ready.id, ready.sent().id)
    }

    @Test
    fun submitNeedsTextOrFileWithinLimit() {
        assertFalse(Draft("  ").canSubmit())
        assertTrue(Draft("가나다").canSubmit(3))
        assertFalse(Draft("가나다라").canSubmit(3))
        assertTrue(Draft().addFile("f", "a").uploaded("f", ChatFile("k")).canSubmit())
        assertFalse(Draft().addFile("f", "a").removeFile("f").canSubmit())
    }

    @Test
    fun uploadProgressChangesOnlyWithThePercent() {
        val d = Draft().addFile("f", "a.mp4", "video/mp4", 10, "content://a").addFile("g", "b")
        val half = d.progress("f", 0.501)
        assertEquals(listOf(50, 0), half.files.map { it.percent })
        assertSame(half, half.progress("f", 0.509))
        assertSame(half, half.progress("없음", 0.9))
        assertFalse(half.removeFile("f").hasFile("f"))
        assertTrue(half.hasFile("f"))
    }

    // ───────── 파일 ─────────

    @Test
    fun showsOnlyKnownPhotosAndVideosInline() {
        for (t in listOf("image/png", "image/jpeg", "image/jpg", "IMAGE/GIF", "image/webp")) assertEquals(t, FileKind.PHOTO, fileKind(t))
        for (t in listOf("video/mp4", "video/webm", "video/quicktime")) assertEquals(t, FileKind.VIDEO, fileKind(t))
        for (t in listOf(null, "", "image/svg+xml", "video/x-msvideo", "application/pdf", "text/html")) assertEquals(FileKind.OTHER, fileKind(t))
    }

    @Test
    fun pickerShowsWhatCanBeSent() {
        val typeOf = mapOf("png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg")::get
        assertEquals(emptyList<String>(), pickTypes(ChatFileLimits(blockedExtensions = listOf("exe")), typeOf))
        assertEquals(listOf("image/*"), pickTypes(ChatFileLimits(types = listOf("image/*")), typeOf))
        assertEquals(listOf("image/png", "image/jpeg"), pickTypes(ChatFileLimits(extensions = listOf("png", "jpg", "jpeg")), typeOf))
        // 형식을 모르는 확장자는 가려지면 안 된다
        assertEquals(emptyList<String>(), pickTypes(ChatFileLimits(extensions = listOf("png", "hwp")), typeOf))
    }

    @Test
    fun shrinksBigPhotosAndNamesPlayTimes() {
        assertEquals(1, sampleOf(960, 400, 960))
        assertEquals(8, sampleOf(4000, 6000, 960))
        assertEquals(1, sampleOf(-1, -1, 960))
        assertEquals("0:00", clockText(-1))
        assertEquals("1:05", clockText(65_999))
        assertEquals("1:02:03", clockText(3_723_000))
    }

    // ───────── 글자 · 날짜 ─────────

    @Test
    fun onlyWebAddressesAreLinks() {
        val text = "봐 https://a.test/x?y=1. (http://b.test) javascript:alert(1) intent://c <b>file:///d</b>"
        assertEquals(listOf("https://a.test/x?y=1", "http://b.test"), links(text).map { text.substring(it) })
        assertTrue(isWebUrl("HTTPS://a.test"))
        for (bad in listOf(null, "", "javascript:alert(1)", "file:///a", "https://a b")) assertFalse(isWebUrl(bad))
    }

    @Test
    fun emojiSizesAndInitials() {
        for (yes in listOf("👍", "❤️ 😂", "👩‍👩‍👧", "🇰🇷🇯🇵", "👍🏽👍👍")) assertTrue(yes, onlyEmoji(yes))
        for (no in listOf("", "가", "👍 좋아", "👍👍👍👍", "12")) assertFalse(no, onlyEmoji(no))
        assertEquals("1KB", sizeText(10))
        assertEquals("1.5MB", sizeText(1_572_864))
        assertEquals("20MB", sizeText(20_971_520))
        assertEquals("", sizeText(null))
        assertEquals("99+", badge(100))
        assertEquals("K", initial(" kim"))
        assertEquals("?", initial(" "))
        assertEquals("😀", initial("😀a"))
        // 웹 키트와 같은 색: (7 × 31 + 97) mod 8 = 2
        assertEquals(160, avatarHue("a"))
    }

    @Test
    fun picksTranslationLanguage() {
        val all = listOf("ko", "en", "zh-Hans", "zh-Hant")
        assertEquals("ko", translateTo(all, "ko-KR"))
        assertEquals("zh-Hant", translateTo(all, "zh-TW"))
        assertEquals("zh-Hans", translateTo(all, "zh-CN"))
        assertEquals("zh-Hant", translateTo(all, "zh-Hant-HK"))
        assertNull(translateTo(all, "fr-FR"))
        assertNull(translateTo(emptyList(), "ko"))
    }

    @Test
    fun namesDays() {
        val now = millisOf("2027-01-01T03:00:00.000Z")!!
        fun kind(iso: String) = dayKind(millisOf(iso)!!, now, seoul)
        assertEquals(1_798_772_400_000, now)
        assertEquals(DayKind.TODAY, kind("2026-12-31T15:00:00Z"))
        assertEquals(DayKind.YESTERDAY, kind("2026-12-31T14:59:59.9Z"))
        assertEquals(DayKind.OLDER, kind("2026-12-30T10:00:00.123456Z"))
        assertEquals(DayKind.THIS_YEAR, dayKind(millisOf("2027-03-01T00:00:00Z")!!, now, seoul))
        assertNull(millisOf("어제"))
    }

    @Test
    fun showsServerWordsOnlyForRefusals() {
        assertEquals("너무 깁니다", errorMessage(ChatException(400, "BAD", "너무 깁니다")))
        assertNull(errorMessage(ChatException(500, "X", "stack")))
        assertNull(errorMessage(ChatException(0, "NETWORK", "timeout")))
        assertNull(errorMessage(null))
    }

    // ───────── 채널 정보 ─────────

    private fun member(id: String, name: String, role: ChatRole = ChatRole.MEMBER, online: Boolean = false) = ChatMember(id, name, null, role, 0, online, "2027-01-01T00:00:00.000Z")

    @Test
    fun memberActionsFollowPermissionAndBlock() {
        assertEquals(emptyList<MemberAction>(), memberActions("kim", "kim", blocked = false, direct = true, kick = true))
        assertEquals(listOf(MemberAction.DIRECT, MemberAction.REPORT, MemberAction.BLOCK), memberActions("lee", "kim", blocked = false, direct = true, kick = false))
        // 차단한 사람에게는 1:1 대화를 걸 수 없다
        assertEquals(listOf(MemberAction.REPORT, MemberAction.UNBLOCK, MemberAction.KICK), memberActions("lee", "kim", blocked = true, direct = true, kick = true))
        assertEquals(listOf(MemberAction.REPORT, MemberAction.BLOCK), memberActions("lee", "kim", blocked = false, direct = false, kick = false))
    }

    @Test
    fun membersStartWithMeThenOperatorsThenOnline() {
        val all = listOf(member("a", "나래"), member("b", "가온"), member("c", "하늘", online = true), member("d", "다온", ChatRole.OPERATOR), member("kim", "힘찬"))
        assertEquals(listOf("kim", "d", "c", "b", "a"), sortedMembers(all, "kim").map { it.id })
    }

    // ───────── 강조색 ─────────

    @Test
    fun accentKeepsTextReadable() {
        for (base in listOf(ChatColors.Light, ChatColors.Dark)) {
            for (accent in listOf(0xFF0B7A5B, 0xFFFFD400, 0xFF1B74F2, 0xFFE11D48, 0xFF111111, 0xFFFFFFFF).map { Color(it) }) {
                val c = base.withAccent(accent)
                assertEquals(accent, c.accent)
                assertEquals(base.canvas, c.canvas)
                assertTrue(contrast(c.onAccent, c.accent) >= READABLE)
                for (back in listOf(c.accentSoft, c.canvas, c.surface2)) assertTrue("$accent", contrast(c.accentText, back) >= READABLE)
            }
        }
        // 그대로 잘 보이는 색은 바꾸지 않는다
        assertEquals(Color(0xFF0B7A5B), ChatColors.Light.withAccent(Color(0xFF0B7A5B)).accentText)
    }
}
