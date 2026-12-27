package de.babymucke.stream

import java.net.URLEncoder

object MusicLinks {
    private val bracketedVersion = Regex(
        """\s*[\(\[][^\(\)\[\]]*\b(extended|original|radio|club|edit|remix|mix|version|bootleg|vip|instrumental|acoustic|live|remaster[a-z]*)\b[^\(\)\[\]]*[\)\]]""",
        RegexOption.IGNORE_CASE,
    )
    private val dashedVersion = Regex("""\s[-–—]\s.*\b(mix|remix|edit|version)\b.*$""", RegexOption.IGNORE_CASE)

    fun apple(raw: String): String = "https://music.apple.com/search?term=${encodedQuery(raw)}"

    fun spotify(raw: String): String = "https://open.spotify.com/search/${encodedQuery(raw)}"

    private fun encodedQuery(raw: String): String =
        URLEncoder.encode(query(raw), Charsets.UTF_8.name()).replace("+", "%20")

    private fun query(raw: String): String {
        val text = raw.trim()
        val parts = text.split(" - ", limit = 2)
        val artist = parts[0].trim()
        val title = parts.getOrNull(1)?.trim()
        return if (artist.isNotEmpty() && !title.isNullOrEmpty()) {
            "$artist ${cleanedTitle(title)}"
        } else {
            cleanedTitle(text)
        }
    }

    private fun cleanedTitle(title: String): String =
        title.replace(bracketedVersion, "").replace(dashedVersion, "").trim()
}
