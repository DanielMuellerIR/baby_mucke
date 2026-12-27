package de.babymucke.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StationValidationTest {
    @Test
    fun requiresAnExplicitHttpHostAndAValidPort() {
        val playable = listOf(
            "http://a.example/stream",
            "  HTTPS://b.example:65535/live  ",
            "https://[::1]:8000/",
            "http://localhost/live",
        )
        val invalid = listOf(
            "", "  ", "https://", "https:foo", "http:/broken", "https:///host",
            "https://?host", "https://\\host", "ftp://host/stream", "https://@/live",
            "https://user:password@host/live", "https://user@host/live", "https://@host/live",
            "https://host/stream\\live", "https://host/\tstream",
            "https://b.example:0/live", "https://b.example:65536/live", "https://b.example:abc/live",
        )
        for (url in playable) assertTrue(url, isPlayable(url))
        for (url in invalid) assertFalse(url, isPlayable(url))
    }

    @Test
    fun comparesUuidIdsIndependentlyOfLetterCase() {
        assertEquals(
            "01ab23cd-45ef-6789-0123-456789abcdef",
            canonicalStationId("01AB23CD-45EF-6789-0123-456789ABCDEF"),
        )
        assertNull(canonicalStationId("1-1-1-1-1"))
        assertNull(canonicalStationId("invalid"))
    }
}
