package im.onecloud.onesdk.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTrackerTest {
    private val clock = FakeClock()
    private val store = MemoryStore()
    private val timeout = 30 * 60 * 1000L

    @Test
    fun firstForegroundStartsSession() {
        val s = SessionTracker(store, clock, timeout)
        val t = s.onForeground()
        assertTrue(t.started)
        assertNull(t.endedDurationMs)
        assertEquals(clock.now(), s.currentStart)
    }

    @Test
    fun shortBackgroundContinuesSession() {
        val s = SessionTracker(store, clock, timeout)
        s.onForeground()
        clock.advance(60_000)
        s.onBackground()
        clock.advance(timeout - 1)
        val t = s.onForeground()
        assertFalse(t.started)
        assertNull(t.endedDurationMs)
    }

    @Test
    fun longBackgroundEndsAndStartsNewSession() {
        val s = SessionTracker(store, clock, timeout)
        val start = clock.now()
        s.onForeground()
        clock.advance(5 * 60_000)
        s.touch()
        clock.advance(60_000)
        s.onBackground() // 마지막 활동 = start + 6분
        clock.advance(timeout + 1)
        val t = s.onForeground()
        assertTrue(t.started)
        assertEquals(6 * 60_000L, t.endedDurationMs)
        assertEquals(clock.now(), s.currentStart)
        assertTrue(s.currentStart!! > start)
    }

    @Test
    fun survivesRestart() {
        SessionTracker(store, clock, timeout).apply {
            onForeground()
            clock.advance(1_000)
            onBackground()
        }
        // 앱이 다시 시작 — 같은 저장소
        clock.advance(10_000)
        val again = SessionTracker(store, clock, timeout).onForeground()
        assertFalse(again.started)

        clock.advance(timeout + 10_000)
        val later = SessionTracker(store, clock, timeout).onForeground()
        assertTrue(later.started)
        assertEquals(11_000L, later.endedDurationMs)
    }

    @Test
    fun timeoutCanChange() {
        val s = SessionTracker(store, clock, timeout)
        s.onForeground()
        s.onBackground()
        s.timeoutMs = 10_000
        clock.advance(10_001)
        assertTrue(s.onForeground().started)
    }
}
