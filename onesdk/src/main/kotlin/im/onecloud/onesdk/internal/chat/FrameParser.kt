package im.onecloud.onesdk.internal.chat

internal class Frame(val id: String?, val event: String, val data: String)

/** 서버가 보내는 조각을 이벤트로 나눈다. 여러 조각에 걸친 이벤트도 이어 붙인다 */
internal class FrameParser {
    private val rest = StringBuilder()

    fun push(chunk: String): List<Frame> {
        // 지난번에 이미 본 곳은 다시 찾지 않는다
        var from = maxOf(0, rest.length - 1)
        rest.append(chunk)
        val out = ArrayList<Frame>()
        var start = 0
        while (true) {
            val end = rest.indexOf("\n\n", from)
            if (end < 0) break
            parse(rest.substring(start, end))?.let(out::add)
            start = end + 2
            from = start
        }
        rest.delete(0, start)
        return out
    }

    private fun parse(block: String): Frame? {
        var id: String? = null
        var event = ""
        val data = ArrayList<String>()
        for (line in block.split('\n')) {
            val at = line.indexOf(':')
            // 콜론으로 시작하는 줄은 연결을 살려 두는 신호다
            if (at <= 0) continue
            val value = line.substring(at + 1).removePrefix(" ")
            when (line.substring(0, at)) {
                "event" -> event = value
                "id" -> id = value
                "data" -> data.add(value)
            }
        }
        return if (event.isEmpty()) null else Frame(id, event, data.joinToString("\n"))
    }
}
