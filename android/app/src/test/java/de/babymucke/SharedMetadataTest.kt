package de.babymucke

import de.babymucke.stream.IcyTitles
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedMetadataTest {
    @Test
    fun decodesSameTitleBytesAsIOS() {
        val cases = JSONArray(checkNotNull(javaClass.getResource("/icy.json")).readText())
        assertTrue(cases.length() > 0)
        repeat(cases.length()) { index ->
            val example = cases.getJSONObject(index)
            val bytes = example.getJSONArray("bytes")
            val title = ByteArray(bytes.length()) { bytes.getInt(it).toByte() }
            val block = "StreamTitle='".toByteArray() + title + "';".toByteArray()
            val charset = if (example.has("charset")) example.getString("charset") else null
            assertEquals(example.getString("title"), IcyTitles.decode(block, charset))
        }
    }
}
