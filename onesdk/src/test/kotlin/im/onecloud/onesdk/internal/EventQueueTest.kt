package im.onecloud.onesdk.internal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EventQueueTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun item(id: String, extra: String = "") = linkedMapOf<String, Any?>("id" to id, "type" to "track", "name" to "e$extra")

    @Test
    fun persistsAcrossInstances() {
        val file = File(tmp.root, "q/queue.jsonl")
        val q1 = EventQueue(file, 100, testLogger())
        q1.add(item("a"))
        q1.add(item("b"))
        q1.add(item("c"))
        q1.remove(listOf("b"))

        val q2 = EventQueue(file, 100, testLogger())
        assertEquals(listOf("a", "c"), q2.snapshot().map { it.id })
        assertEquals("{\"id\":\"a\",\"type\":\"track\",\"name\":\"e\"}", q2.snapshot()[0].json)
    }

    @Test
    fun trimsOldestWhenFull() {
        val file = File(tmp.root, "queue.jsonl")
        val q = EventQueue(file, 3, testLogger())
        listOf("1", "2", "3", "4", "5").forEach { q.add(item(it)) }
        assertEquals(listOf("3", "4", "5"), q.snapshot().map { it.id })
        // 파일도 잘려 있어야 한다
        assertEquals(listOf("3", "4", "5"), EventQueue(file, 10, testLogger()).snapshot().map { it.id })
    }

    @Test
    fun trimsOnLoadWhenMaxShrinks() {
        val file = File(tmp.root, "queue.jsonl")
        val q = EventQueue(file, 10, testLogger())
        (1..6).forEach { q.add(item("$it")) }
        val small = EventQueue(file, 2, testLogger())
        assertEquals(listOf("5", "6"), small.snapshot().map { it.id })
    }

    @Test
    fun skipsCorruptLinesAndRewrites() {
        val file = File(tmp.root, "queue.jsonl")
        file.writeText("{\"id\":\"ok1\",\"type\":\"track\"}\n{\"id\":\"brok", Charsets.UTF_8)
        val q = EventQueue(file, 10, testLogger())
        assertEquals(listOf("ok1"), q.snapshot().map { it.id })
        q.add(item("ok2"))
        assertEquals(listOf("ok1", "ok2"), EventQueue(file, 10, testLogger()).snapshot().map { it.id })
    }

    @Test
    fun peekRespectsCountAndBytes() {
        val q = EventQueue(null, 100, testLogger())
        (1..10).forEach { q.add(item("$it", "x".repeat(100))) }
        assertEquals(4, q.peek(4).size)
        val oneBytes = q.snapshot()[0].bytes + 1
        assertEquals(3, q.peek(100, oneBytes * 3).size)
        // 첫 항목은 한도보다 커도 꺼낸다
        assertEquals(1, q.peek(100, 1).size)
        assertEquals(10, q.size())
    }

    @Test
    fun rejectsItemsWithoutIdOrTooLarge() {
        val q = EventQueue(null, 100, testLogger())
        assertFalse(q.add(mapOf("type" to "track")))
        assertFalse(q.add(mapOf("id" to "big", "v" to "x".repeat(EventQueue.MAX_ITEM_BYTES + 1))))
        assertTrue(q.add(item("fine")))
        assertEquals(1, q.size())
    }

    @Test
    fun clearEmptiesFile() {
        val file = File(tmp.root, "queue.jsonl")
        val q = EventQueue(file, 10, testLogger())
        q.add(item("a"))
        q.clear()
        assertEquals(0, EventQueue(file, 10, testLogger()).size())
    }

    @Test
    fun utf8LengthCountsMultibyte() {
        assertEquals(3, utf8Length("abc"))
        assertEquals(6, utf8Length("한글"))
        assertEquals(4, utf8Length("😀"))
    }
}
