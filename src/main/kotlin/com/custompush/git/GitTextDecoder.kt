package com.custompush.git

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/** Strictly decoded Git text, or a readable reason why it cannot be shown. */
sealed class DecodedText {
    data class Text(val text: String, val charset: Charset) : DecodedText()
    data class Unavailable(val message: String) : DecodedText()
}

/**
 * Decodes Git output without silently replacing invalid bytes.
 *
 * UTF-8 is tried first. If that fails, GB18030 covers common Chinese files and
 * the platform charset covers Western files; the caller can inject another
 * fallback list. NUL bytes are rejected for file contents (binary), while
 * `allowNul = true` is used for `git diff-tree -z` records.
 */
object GitTextDecoder {
    private val GB18030: Charset? = runCatching { Charset.forName("GB18030") }.getOrNull()

    fun decode(
        bytes: ByteArray,
        context: String,
        allowNul: Boolean = false,
        fallbackCharsets: List<Charset> = defaultFallbacks(),
    ): DecodedText {
        if (!allowNul && bytes.any { it == 0.toByte() }) {
            return DecodedText.Unavailable(
                "$context looks binary (contains NUL bytes) and is not previewed.",
            )
        }

        strictDecode(bytes, StandardCharsets.UTF_8)?.let {
            if (allowNul || isTextual(it, allowNul = false)) {
                return DecodedText.Text(it, StandardCharsets.UTF_8)
            }
        }

        for (charset in fallbackCharsets) {
            val text = strictDecode(bytes, charset) ?: continue
            if (isTextual(text, allowNul)) {
                return DecodedText.Text(text, charset)
            }
        }

        val tried = (listOf(StandardCharsets.UTF_8.name()) + fallbackCharsets.map { it.name() })
            .joinToString(", ")
        return DecodedText.Unavailable(
            "$context is not valid UTF-8 or a supported text encoding (tried $tried); " +
                "open it in an external editor.",
        )
    }

    private fun defaultFallbacks(): List<Charset> {
        val charsets = mutableListOf(Charset.defaultCharset())
        if (GB18030 != null && charsets.none { it.name().equals(GB18030.name(), ignoreCase = true) }) {
            charsets += GB18030
        }
        return charsets
    }

    private fun strictDecode(bytes: ByteArray, charset: Charset): String? = try {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (e: CharacterCodingException) {
        null
    }

    private fun isTextual(text: String, allowNul: Boolean): Boolean {
        for (ch in text) {
            val code = ch.code
            if (code == 0 && allowNul) continue
            if (code == 0x7F || (code < 0x20 && ch != '\t' && ch != '\n' && ch != '\r')) {
                return false
            }
        }
        return true
    }
}
