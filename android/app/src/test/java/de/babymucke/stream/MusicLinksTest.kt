package de.babymucke.stream

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicLinksTest {
    @Test
    fun combinesArtistAndTitleWhileRemovingVersionSuffixes() {
        assertEquals(
            "https://music.apple.com/search?term=Daft%20Punk%20Get%20Lucky",
            MusicLinks.apple("Daft Punk - Get Lucky (Radio Edit)"),
        )
        assertEquals(
            "https://open.spotify.com/search/Adagio%20for%20Strings",
            MusicLinks.spotify("Adagio for Strings — Extended Mix"),
        )
        assertEquals(
            "https://open.spotify.com/search/Live%20Levels",
            MusicLinks.spotify("Live - Levels [Club Mix]"),
        )
    }

    @Test
    fun preservesMeaningfulBracketsAndProtectsQueryDelimiters() {
        assertEquals(
            "https://music.apple.com/search?term=%2B44%20A%20%26%20B%3Dx",
            MusicLinks.apple("+44 - A & B=x"),
        )
        assertEquals(
            "https://open.spotify.com/search/%C3%96%20%28Part%20I%29%20%2F%20%3F%23",
            MusicLinks.spotify("Ö (Part I) / ?#"),
        )
    }
}
