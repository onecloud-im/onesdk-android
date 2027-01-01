package im.onecloud.onesdk.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** 다섯 언어의 말이 빠짐없고, 채우는 자리가 같은지 */
class StringsTest {
    private fun read(dir: String): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/$dir/strings.xml"))
        val all = doc.getElementsByTagName("string")
        return (0 until all.length).associate { all.item(it).attributes.getNamedItem("name").nodeValue to all.item(it).textContent }
    }

    private fun slots(s: String) = Regex("%\\d\\$[sd]").findAll(s).map { it.value }.toSortedSet()

    @Test
    fun everyLanguageHasTheSameStrings() {
        val base = read("values")
        assertTrue(base.keys.all { it.startsWith("onesdk_") })
        for (dir in listOf("values-ko", "values-ja", "values-b+zh+Hans", "values-b+zh+Hant")) {
            val other = read(dir)
            assertEquals(dir, base.keys, other.keys)
            for ((k, v) in base) assertEquals("$dir $k", slots(v), slots(other.getValue(k)))
        }
    }
}
