package com.hchen.superlyricx.kernel.text

object LyricText {
    private const val MIN_WORD_DURATION_MS = 120L
    private const val MS_PER_CHAR = 150L
    const val MAX_LINE_CHARS = 8_192

    private val INVISIBLE_CODE_POINTS = intArrayOf(
        0x200B, 0x200C, 0x200D, 0xFEFF, 0x000D, 0x000A, 0x0000,
    )

    private fun isInvisible(ch: Char): Boolean {
        val code = ch.code
        for (candidate in INVISIBLE_CODE_POINTS) {
            if (candidate == code) return true
        }
        return false
    }

    @JvmStatic
    fun cleanInvisibleChars(text: String?): String {
        if (text.isNullOrEmpty()) return ""
        if (text.none(::isInvisible)) return text
        val builder = StringBuilder(text.length)
        for (ch in text) {
            if (!isInvisible(ch)) builder.append(ch)
        }
        return builder.toString()
    }

    @JvmStatic
    fun fallbackWordDuration(text: String): Long =
        maxOf(MIN_WORD_DURATION_MS, text.length.toLong() * MS_PER_CHAR)

    private val ENTITY_PATTERN = Regex("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);", RegexOption.IGNORE_CASE)
    private val NAMED_ENTITIES = mapOf(
        "amp" to "&",
        "lt" to "<",
        "gt" to ">",
        "quot" to "\"",
        "apos" to "'",
        "nbsp" to " ",
    )

    @JvmStatic
    fun decodeEntities(text: String?): String {
        if (text.isNullOrEmpty() || !text.contains('&')) return text ?: ""
        return ENTITY_PATTERN.replace(text) { match ->
            val body = match.groupValues[1]
            when {
                body.startsWith("#x") || body.startsWith("#X") ->
                    body.drop(2).toIntOrNull(16)?.let(::codePointToString) ?: match.value

                body.startsWith("#") ->
                    body.drop(1).toIntOrNull()?.let(::codePointToString) ?: match.value

                else -> NAMED_ENTITIES[body.lowercase()] ?: match.value
            }
        }
    }

    private fun codePointToString(codePoint: Int): String? =
        if (codePoint in 0..0x10FFFF && codePoint !in 0xD800..0xDFFF) {
            String(Character.toChars(codePoint))
        } else {
            null
        }
}
