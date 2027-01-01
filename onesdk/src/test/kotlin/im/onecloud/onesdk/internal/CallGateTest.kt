package im.onecloud.onesdk.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallGateTest {
    @Test
    fun queuesUntilOpenThenRunsInOrder() {
        val clock = FakeClock()
        val runner = ManualRunner(clock)
        val gate = CallGate(log = testLogger())
        val calls = mutableListOf<String>()
        gate.submit { calls.add("setUserId") }
        gate.submit { calls.add("track") }
        assertFalse(gate.isOpen)
        assertEquals(2, gate.pendingCount)
        runner.runDue()
        assertEquals(emptyList<String>(), calls)

        gate.open(runner)
        gate.submit { calls.add("after") }
        runner.runDue()
        assertEquals(listOf("setUserId", "track", "after"), calls)
        assertTrue(gate.isOpen)
        assertEquals(0, gate.pendingCount)
    }

    @Test
    fun dropsOldestBeyondLimitWithoutThrowing() {
        val clock = FakeClock()
        val runner = ManualRunner(clock)
        val gate = CallGate(maxPending = 3, log = testLogger())
        val calls = mutableListOf<Int>()
        (1..5).forEach { n -> gate.submit { calls.add(n) } }
        gate.open(runner)
        runner.runDue()
        assertEquals(listOf(3, 4, 5), calls)
    }
}
