package im.onecloud.onesdk.chat.ui

import im.onecloud.onesdk.chat.ChatAuthor
import im.onecloud.onesdk.chat.ChatFile
import im.onecloud.onesdk.chat.ChatMessage
import im.onecloud.onesdk.chat.ChatPermission
import im.onecloud.onesdk.chat.ChatPoll
import im.onecloud.onesdk.chat.ChatPollOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 투표 · 음성 메시지 · 링크 */
class CardLogicTest {
    private val poll = ChatPoll("어디로 갈까요?", listOf(ChatPollOption("바다", 2), ChatPollOption("산", 1)), voters = 3)
    private fun poll(by: String, p: ChatPoll = poll) = ChatMessage(1, "text", "어디로 갈까요?", "2027-01-01T01:00:00.000Z", ChatAuthor(by, by, "viewer"), poll = p)

    @Test
    fun picksReplacesAndCancels() {
        assertEquals(listOf(1), picked(listOf(0), 1, multiple = false))
        assertEquals(emptyList<Int>(), picked(listOf(0), 0, multiple = false))
        assertEquals(listOf(0, 1), picked(listOf(0), 1, multiple = true))
        assertEquals(listOf(1), picked(listOf(0, 1), 0, multiple = true))
    }

    @Test
    fun pollEndsByHandOrByTime() {
        val at = millisOf("2027-01-01T00:00:00.000Z")!!
        assertFalse(pollEnded(poll, at))
        assertTrue(pollEnded(poll.copy(closed = true), at))
        assertFalse(pollEnded(poll.copy(closesAt = "2027-01-01T00:00:00.001Z"), at))
        assertTrue(pollEnded(poll.copy(closesAt = "2027-01-01T00:00:00.000Z"), at))
    }

    @Test
    fun sharesAndOptions() {
        assertEquals(0f, share(0, 0))
        assertEquals(0.5f, share(2, 4))
        assertEquals(1f, share(5, 4))
        assertEquals(listOf("바다", "산"), pollOptions(listOf(" 바다 ", "", "산", "바다")))
    }

    @Test
    fun onlyOwnerOrModeratorEndsAndNobodyEdits() {
        fun actions(m: ChatMessage, vararg can: ChatPermission) = messageActions(m, "kim", { it in can }, false)
        assertTrue(MessageAction.END_POLL in actions(poll("kim")))
        assertFalse(MessageAction.END_POLL in actions(poll("lee")))
        assertTrue(MessageAction.END_POLL in actions(poll("lee"), ChatPermission.MESSAGE_MODERATE))
        assertFalse(MessageAction.END_POLL in actions(poll("kim", poll.copy(closed = true))))
        assertFalse(MessageAction.EDIT in actions(poll("kim"), ChatPermission.MESSAGE_EDIT))
    }

    @Test
    fun waveformFitsAndScalesToLoudest() {
        assertEquals(emptyList<Int>(), waveformOf(emptyList()))
        assertEquals(listOf(50, 100), waveformOf(listOf(0.1f, 0.2f)))
        // 아무 소리도 없으면 키우지 않는다
        assertEquals(listOf(0, 25), waveformOf(listOf(0f, 0.005f)))
        val long = waveformOf(List(3_000) { if (it == 1_500) 0.8f else 0.4f })
        assertEquals(VOICE_BARS, long.size)
        assertEquals(100, long.max())
        assertEquals(50, long.first())
    }

    @Test
    fun voiceNeedsLengthAndAudioType() {
        assertTrue(isVoice(ChatFile("k", null, "음성 메시지.m4a", "audio/mp4", durationMs = 1_000)))
        assertFalse(isVoice(ChatFile("k", null, "노래.m4a", "audio/mp4")))
        assertFalse(isVoice(ChatFile("k", null, "영상.mp4", "video/mp4", durationMs = 1_000)))
        assertFalse(voiceAllowed(null, bypass = true))
    }

    @Test
    fun cardsOpenHttpsOnly() {
        assertTrue(isSecureUrl("https://example.com/a"))
        assertFalse(isSecureUrl("http://example.com/a"))
        assertFalse(isSecureUrl("javascript:alert(1)"))
        assertFalse(isSecureUrl(null))
    }
}
