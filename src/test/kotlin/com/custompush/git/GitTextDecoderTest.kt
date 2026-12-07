package com.custompush.git

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

class GitTextDecoderTest {

    private val gb18030 = Charset.forName("GB18030")
    private val windows1252 = Charset.forName("windows-1252")

    @Test
    fun decodesUtf8WithoutChangingContent() {
        val text = "hello 中文\nsecond line"
        val decoded = GitTextDecoder.decode(text.toByteArray(StandardCharsets.UTF_8), "file")
        assertTrue(decoded is DecodedText.Text)
        assertEquals(text, (decoded as DecodedText.Text).text)
        assertEquals(StandardCharsets.UTF_8, decoded.charset)
    }

    @Test
    fun decodesGb18030AsAFallback() {
        val text = "中文内容：第一行\n第二行"
        val decoded = GitTextDecoder.decode(
            bytes = text.toByteArray(gb18030),
            context = "file",
            fallbackCharsets = listOf(gb18030),
        )
        assertTrue(decoded is DecodedText.Text)
        assertEquals(text, (decoded as DecodedText.Text).text)
        assertEquals(gb18030, decoded.charset)
    }

    @Test
    fun decodesWesternTextWithAnInjectedPlatformFallback() {
        val text = "café résumé"
        val decoded = GitTextDecoder.decode(
            bytes = text.toByteArray(windows1252),
            context = "file",
            fallbackCharsets = listOf(windows1252),
        )
        assertTrue(decoded is DecodedText.Text)
        assertEquals(text, (decoded as DecodedText.Text).text)
        assertEquals(windows1252, decoded.charset)
    }

    @Test
    fun rejectsControlCharactersInUtf8Content() {
        val decoded = GitTextDecoder.decode(byteArrayOf(0x41, 0x01, 0x42), "file")
        assertTrue(decoded is DecodedText.Unavailable)
        assertTrue((decoded as DecodedText.Unavailable).message.contains("not valid UTF-8"))
    }

    @Test
    fun rejectsBinaryContentInsteadOfReplacingBytes() {
        val decoded = GitTextDecoder.decode(
            byteArrayOf(0x41, 0x00, 0x42, 0x00),
            "file",
        )
        assertTrue(decoded is DecodedText.Unavailable)
        assertTrue((decoded as DecodedText.Unavailable).message.contains("binary"))
    }

    @Test
    fun rejectsUndecodableBytesWithAReadableMessage() {
        val decoded = GitTextDecoder.decode(
            bytes = byteArrayOf(0x81.toByte(), 0x20, 0xFE.toByte()),
            context = "file",
            fallbackCharsets = listOf(gb18030),
        )
        assertTrue(decoded is DecodedText.Unavailable)
        val message = (decoded as DecodedText.Unavailable).message
        assertTrue(message.contains("not valid UTF-8"))
        assertTrue(message.contains("GB18030"))
    }

    @Test
    fun decodesNulSeparatedFileListWithNonUtf8Paths() {
        val path = "docs/中文 文件.txt"
        val bytes = ("M" + 0.toChar() + path + 0.toChar()).toByteArray(gb18030)
        val decoded = GitTextDecoder.decode(
            bytes = bytes,
            context = "Changed-file list",
            allowNul = true,
            fallbackCharsets = listOf(gb18030),
        )
        assertTrue(decoded is DecodedText.Text)
        val files = GitOutputParser.parseNameStatus((decoded as DecodedText.Text).text)
        assertEquals(1, files.size)
        assertEquals(path, files.single().path)
        assertEquals('M', files.single().status)
    }
}
