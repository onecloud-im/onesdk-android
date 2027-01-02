package im.onecloud.onesdk.chat

import im.onecloud.onesdk.internal.chat.ChatParsing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 올리기 전에 보는 규칙. 서버의 확인과 같아야 한다 */
class ChatFileLimitsTest {
    private val block = ChatFileLimits(blockedExtensions = listOf("exe"))
    private val docs = ChatFileLimits(extensions = listOf("pdf", "exe"), blockedExtensions = listOf("exe"))

    private fun check(name: String, limits: ChatFileLimits, type: String? = null, size: Long = 1) = fileProblem(name, type, size, limits)

    @Test
    fun findsTheLastExtension() {
        for ((name, extension) in listOf(
            "A.PDF" to "pdf", "a.pdf.exe" to "exe", "a.exe. " to "exe", "a.exe . ." to "exe", "a" to "", "" to "", "..." to "", ".env" to "env",
            "a.e\u200Bxe" to "exe", "a.exe\u200B" to "exe", "a.\u202Eexe" to "exe", "a.exe\u3164" to "exe", "a.ex\u0000e" to "exe",
            // 전각 글자와 빈칸
            "a\uFF0E\uFF25\uFF38\uFF25" to "exe", "a.exe\u00A0\u3000" to "exe", "사진.JPG" to "jpg",
        )) assertEquals(name, extension, fileExtension(name))
    }

    @Test
    fun blocksHiddenExtensions() {
        for (bad in listOf("a.exe", "a.pdf.exe", "a.exe. ", "a.e\u200Bxe", "A.EXE")) assertEquals(bad, ChatFileProblem.EXTENSION, check(bad, block))
        for (fine in listOf("A.PDF", "a", "a.exe.pdf")) assertNull(fine, check(fine, block))
    }

    @Test
    fun allowListNeedsAnExtensionAndBlockedWins() {
        assertNull(check("A.PDF", docs))
        assertEquals(ChatFileProblem.EXTENSION, check("a", docs))
        assertEquals(ChatFileProblem.EXTENSION, check("a.txt", docs))
        assertEquals(ChatFileProblem.EXTENSION, check("a.exe", docs))
    }

    @Test
    fun sizeIsCheckedFirstAndTheLimitItselfFits() {
        val one = docs.copy(maxMb = 1)
        assertNull(check("a.pdf", one, size = 1_048_576))
        assertEquals(ChatFileProblem.TOO_LARGE, check("a.exe", one, size = 1_048_577))
        // 2GB 를 넘어도 셈이 넘치지 않는다
        assertNull(check("a.pdf", docs.copy(maxMb = 5_000), size = 5_000L * 1_048_576))
        assertNull(check("a", ChatFileLimits(), size = Long.MAX_VALUE))
    }

    @Test
    fun matchesTypes() {
        val photos = ChatFileLimits(types = listOf("image/*", "application/pdf"), blockedExtensions = listOf("svg"))
        assertNull(check("a.png", photos, "image/png"))
        assertNull(check("a.png", photos, "IMAGE/PNG"))
        assertNull(check("a.pdf", photos, "application/pdf"))
        for (bad in listOf(null, "", "imagex/png", "video/mp4", "application/pdfx")) assertEquals(ChatFileProblem.TYPE, check("a.png", photos, bad))
        // 확장자가 형식보다 먼저다
        assertEquals(ChatFileProblem.EXTENSION, check("a.svg", photos, "video/mp4"))
    }

    @Test
    fun readsLimitsFromNewAndOldServers() {
        val files = mapOf("enabled" to true, "maxMb" to 10, "types" to listOf("image/*"))
        val old = ChatParsing.me(mapOf("id" to "kim", "files" to files))
        assertEquals(ChatFileLimits(10, listOf("image/*")), old.fileLimits)
        val new = ChatParsing.me(mapOf("id" to "kim", "files" to files + mapOf("extensions" to listOf("png"), "blockedExtensions" to listOf("exe", "apk"))))
        assertEquals(listOf("png"), new.fileExtensions)
        assertEquals(listOf("exe", "apk"), new.fileBlockedExtensions)
        assertEquals(ChatFileLimits(10, listOf("image/*"), listOf("png"), listOf("exe", "apk")), new.fileLimits)
        assertEquals(ChatFileLimits(), ChatParsing.me(emptyMap()).fileLimits)
    }
}
