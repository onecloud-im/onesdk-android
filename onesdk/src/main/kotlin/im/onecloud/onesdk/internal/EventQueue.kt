package im.onecloud.onesdk.internal

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter

/** 큐에 든 항목 하나 — JSON 문자열 그대로 들고 있다가 배치 본문에 이어 붙인다 */
internal class QueuedItem(val id: String, val json: String) {
    val bytes: Int = utf8Length(json)
}

/**
 * 파일 기반 항목 큐(JSON Lines). 앱이 다시 시작돼도 남는다.
 * - 추가는 파일 끝에 한 줄 덧붙이고, 지우기 · 자르기는 임시 파일에 다시 써서 바꾼다.
 * - `maxSize` 를 넘으면 가장 오래된 것부터 버린다.
 * - 깨진 줄(쓰다가 앱이 죽은 경우)은 읽을 때 건너뛰고 파일을 깨끗하게 다시 쓴다.
 * file 이 null 이면 메모리에만 둔다.
 */
internal class EventQueue(
    private val file: File?,
    maxSize: Int,
    private val log: Logger = SdkLog.logger,
) {
    private val items = ArrayList<QueuedItem>()
    private var maxSize: Int = maxSize.coerceAtLeast(1)

    init {
        load()
    }

    @Synchronized
    fun size(): Int = items.size

    @Synchronized
    fun setMaxSize(value: Int) {
        maxSize = value.coerceAtLeast(1)
        if (trim()) rewrite()
    }

    /** 항목(`id` 필수)을 넣는다. 너무 크거나 id 가 없으면 false */
    @Synchronized
    fun add(item: Map<String, Any?>): Boolean {
        val id = item["id"] as? String
        if (id.isNullOrEmpty()) {
            log.w("id 없는 항목은 큐에 넣지 않습니다")
            return false
        }
        val entry = QueuedItem(id, Json.stringify(item))
        if (entry.bytes > MAX_ITEM_BYTES) {
            log.w("항목이 너무 커서 버립니다(${entry.bytes}B, type=${item["type"]})")
            return false
        }
        items.add(entry)
        if (trim()) {
            log.w("큐가 가득 차 가장 오래된 항목을 버렸습니다(최대 $maxSize)")
            rewrite()
        } else {
            append(entry)
        }
        return true
    }

    /** 앞에서부터 최대 maxCount 개, 합계 maxBytes 이하로 꺼내 본다(지우지 않음). 첫 항목은 크기와 관계없이 포함 */
    @Synchronized
    fun peek(maxCount: Int, maxBytes: Int = Int.MAX_VALUE): List<QueuedItem> {
        val out = ArrayList<QueuedItem>()
        var total = 0
        for (item in items) {
            if (out.size >= maxCount) break
            if (out.isNotEmpty() && total + item.bytes + 1 > maxBytes) break
            out.add(item)
            total += item.bytes + 1
        }
        return out
    }

    @Synchronized
    fun remove(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val set = ids.toHashSet()
        if (items.removeAll { it.id in set }) rewrite()
    }

    @Synchronized
    fun clear() {
        items.clear()
        rewrite()
    }

    @Synchronized
    fun snapshot(): List<QueuedItem> = ArrayList(items)

    private fun trim(): Boolean {
        if (items.size <= maxSize) return false
        val drop = items.size - maxSize
        items.subList(0, drop).clear()
        return true
    }

    private fun load() {
        val f = file ?: return
        if (!f.exists()) return
        var corrupt = false
        try {
            f.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    if (line.isBlank()) continue
                    val id = Json.parseObject(line)?.get("id") as? String
                    if (id.isNullOrEmpty()) {
                        corrupt = true
                        continue
                    }
                    items.add(QueuedItem(id, line))
                }
            }
        } catch (e: Exception) {
            log.w("큐 파일을 읽지 못해 비웁니다", e)
            items.clear()
            corrupt = true
        }
        if (trim() || corrupt) rewrite()
        if (items.isNotEmpty()) log.d("저장된 항목 ${items.size}개를 불러왔습니다")
    }

    private fun append(entry: QueuedItem) {
        val f = file ?: return
        try {
            f.parentFile?.mkdirs()
            OutputStreamWriter(FileOutputStream(f, true), Charsets.UTF_8).use { w ->
                w.write(entry.json)
                w.write("\n")
            }
        } catch (e: Exception) {
            log.w("큐 파일 쓰기 실패", e)
        }
    }

    private fun rewrite() {
        val f = file ?: return
        try {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            OutputStreamWriter(FileOutputStream(tmp, false), Charsets.UTF_8).use { w ->
                for (item in items) {
                    w.write(item.json)
                    w.write("\n")
                }
            }
            if (!tmp.renameTo(f)) {
                // Windows JVM(시험) 등은 대상이 있으면 이름 바꾸기가 실패한다
                f.delete()
                if (!tmp.renameTo(f)) {
                    tmp.copyTo(f, overwrite = true)
                    tmp.delete()
                }
            }
        } catch (e: Exception) {
            log.w("큐 파일 다시 쓰기 실패", e)
        }
    }

    companion object {
        /** 항목 하나의 최대 크기 — 배치 본문 한도(256KB)보다 충분히 작게 */
        const val MAX_ITEM_BYTES: Int = 200 * 1024
    }
}

internal fun utf8Length(s: String): Int {
    var n = 0
    var i = 0
    while (i < s.length) {
        val c = s[i]
        when {
            c.code < 0x80 -> n += 1
            c.code < 0x800 -> n += 2
            Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1]) -> {
                n += 4
                i++
            }
            else -> n += 3
        }
        i++
    }
    return n
}
