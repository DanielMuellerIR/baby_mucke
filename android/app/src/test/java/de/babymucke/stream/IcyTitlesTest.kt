package de.babymucke.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.charset.Charset

class IcyTitlesTest {
    @Test
    fun extractsUtf8WithinTheWholeMetadataBlock() {
        val title = "日本語 – Das geht's an"
        assertEquals(title, IcyTitles.decode(block("  $title ".toByteArray()), null))
    }

    @Test
    fun usesTheDeclaredCharsetAndFallsBackIfItIsUnknownOrInvalid() {
        val shortJapanese = byteArrayOf(0x93.toByte(), 0x8c.toByte(), 0x8b.toByte(), 0x9e.toByte())
        assertEquals("東京", IcyTitles.decode(block(shortJapanese), "Shift_JIS"))
        val latin = block("Die Ärzte".toByteArray(Charsets.ISO_8859_1))
        assertEquals("Die Ärzte", IcyTitles.decode(latin, "unknown-charset"))
        assertEquals("Die Ärzte", IcyTitles.decode(latin, "UTF-8"))
    }

    @Test
    fun recognizesWindows1251AndCp932WithoutHeaders() {
        val cyrillic = "Кино - Группа крови"
        val japanese = "坂本龍一 - 戦場のメリークリスマス"
        assertEquals(cyrillic, IcyTitles.decode(block(cyrillic.toByteArray(Charset.forName("windows-1251"))), null))
        assertEquals(japanese, IcyTitles.decode(block(japanese.toByteArray(Charset.forName("windows-31j"))), null))
    }

    @Test
    fun latin1UmlautsAreNotMistakenForJapanese() {
        for (title in listOf("Die Ärzte - Männer sind Schweine", "Größe für Mädchen")) {
            assertEquals(title, IcyTitles.decode(block(title.toByteArray(Charsets.ISO_8859_1)), null))
        }
    }

    @Test
    fun missingIncompleteAndBlankTitlesProduceNoTitle() {
        assertNull(IcyTitles.decode(ByteArray(0), null))
        assertNull(IcyTitles.decode("StreamUrl='https://example.test/';".toByteArray(), null))
        assertNull(IcyTitles.decode("StreamTitle='unterminated".toByteArray(), null))
        assertNull(IcyTitles.decode(block("   ".toByteArray()), null))
    }

    private fun block(title: ByteArray): ByteArray =
        "StreamUrl='';StreamTitle='".toByteArray() + title + "';".toByteArray() + ByteArray(9)
}
