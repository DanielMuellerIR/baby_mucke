package de.babymucke.stream

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

object IcyTitles {
    private val titleMarker = "StreamTitle='".toByteArray(Charsets.US_ASCII)
    private val endMarker = "';".toByteArray(Charsets.US_ASCII)
    private val windows1251 = lookupCharset("windows-1251")
    private val cp932 = lookupCharset("windows-31j")

    fun decode(raw: ByteArray, charset: String?): String? {
        val marker = raw.indexOf(titleMarker)
        if (marker < 0) return null
        val start = marker + titleMarker.size
        val end = raw.indexOf(endMarker, start)
        if (end < 0) return null

        val bytes = raw.copyOfRange(start, end)
        return decodeTitle(bytes, charset).trim().takeIf(String::isNotEmpty)
    }

    private fun decodeTitle(bytes: ByteArray, charset: String?): String {
        val declared = charset?.trim()?.trim('"', '\'')?.let(::lookupCharset)
        decodeStrictly(bytes, declared)?.let { return it }
        decodeStrictly(bytes, Charsets.UTF_8)?.takeIf { '\uFFFD' !in it }?.let { return it }
        if (looksCyrillic(bytes)) {
            decodeStrictly(bytes, windows1251)?.takeIf { title ->
                title.any { it in '\u0400'..'\u04FF' }
            }?.let { return it }
        }
        decodeStrictly(bytes, cp932)?.takeIf(::hasJapaneseRun)?.let { return it }
        // Latin-1 akzeptiert alle Bytes und ist daher die letzte Rückfalloption.
        return bytes.toString(Charsets.ISO_8859_1)
    }

    private fun lookupCharset(name: String): Charset? = try {
        Charset.forName(name)
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun decodeStrictly(bytes: ByteArray, charset: Charset?): String? = try {
        charset?.newDecoder()?.decode(ByteBuffer.wrap(bytes))?.toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private fun looksCyrillic(bytes: ByteArray): Boolean {
        var run = 0
        for (byte in bytes) {
            val value = byte.toInt() and 0xff
            run = if (value >= 0xc0 || value == 0xa8 || value == 0xb8) run + 1 else 0
            if (run >= 3) return true
        }
        return false
    }

    private fun hasJapaneseRun(title: String): Boolean {
        var run = 0
        for (character in title) {
            val japanese = character in '\u3040'..'\u30FF' || character in '\u4E00'..'\u9FFF'
            run = if (japanese) run + 1 else 0
            if (run >= 3) return true
        }
        return false
    }

    private fun ByteArray.indexOf(marker: ByteArray, start: Int = 0): Int {
        positions@ for (index in start..size - marker.size) {
            for (offset in marker.indices) {
                if (this[index + offset] != marker[offset]) continue@positions
            }
            return index
        }
        return -1
    }
}
