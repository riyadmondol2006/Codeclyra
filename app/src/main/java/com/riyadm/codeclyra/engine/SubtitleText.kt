package com.riyadm.codeclyra.engine

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Subtitle files made on older computers do not use UTF-8, and nothing in them says what they use instead.
 * FFmpeg reads only Unicode, so such text has to be rewritten first.
 */
object SubtitleText {
    /** The encoding computers used for each language before Unicode. */
    private val LEGACY = listOf(
        listOf("windows-1256", "ar", "ara", "fa", "fas", "per", "ur", "urd"),
        listOf("windows-1251", "ru", "rus", "uk", "ukr", "be", "bel", "bg", "bul", "mk", "mkd", "sr", "srp"),
        listOf("windows-1250", "pl", "pol", "cs", "ces", "cze", "sk", "slk", "slo", "hu", "hun", "hr", "hrv", "sl", "slv", "ro", "ron", "rum", "bs", "bos"),
        listOf("windows-1253", "el", "ell", "gre"),
        listOf("windows-1254", "tr", "tur", "az", "aze"),
        listOf("windows-1255", "he", "heb", "iw"),
        listOf("windows-1257", "lt", "lit", "lv", "lav", "et", "est"),
        listOf("windows-1258", "vi", "vie"),
        listOf("windows-874", "th", "tha"),
        listOf("GB18030", "zh", "zho", "chi"),
        listOf("windows-31j", "ja", "jpn"),
        listOf("windows-949", "ko", "kor"),
    ).flatMap { l -> l.drop(1).map { it to l[0] } }.toMap()

    /** Languages written without Latin letters, so that most of their text is outside ASCII. */
    private val OWN_SCRIPT = setOf("windows-1256", "windows-1251", "windows-1253", "windows-1255", "windows-874", "GB18030", "windows-31j", "windows-949")

    /**
     * [bytes] as UTF-8, or null when FFmpeg can read them as they are. [languages] are codes of the languages the
     * text may be in, the likeliest first.
     */
    fun toUtf8(bytes: ByteArray, languages: List<String> = emptyList()): ByteArray? {
        // Unicode with a mark at the start is recognised by FFmpeg itself.
        if (bytes.size >= 2 && (bytes[0].toInt() and 0xFF to (bytes[1].toInt() and 0xFF)).let { it == 0xFF to 0xFE || it == 0xFE to 0xFF }) return null
        // Zeros mean pictures or another kind of Unicode, not text of this sort.
        if (bytes.any { it == 0.toByte() } || decode(bytes, Charsets.UTF_8) != null) return null
        val high = bytes.count { it < 0 }
        val latin = bytes.count { it.toInt().toChar() in 'a'..'z' || it.toInt().toChar() in 'A'..'Z' }
        val ownScript = high > latin
        val wanted = languages.mapNotNull { LEGACY[it.lowercase()] }.filter { (it in OWN_SCRIPT) == ownScript }
        val guess = if (!ownScript) "windows-1252" else {
            // Russian is mostly small letters, which sit in the last two rows. Arabic is spread over the rows before them too.
            val early = bytes.count { (it.toInt() and 0xFF) in 0xC0..0xDF }
            if (early * 4 > high) "windows-1256" else "windows-1251"
        }
        for (name in wanted + guess) {
            val charset = runCatching { Charset.forName(name) }.getOrNull() ?: continue
            decode(bytes, charset)?.let { return it.toByteArray() }
        }
        return String(bytes, Charsets.ISO_8859_1).toByteArray()
    }

    private fun decode(bytes: ByteArray, charset: Charset): String? = try {
        charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }
}
