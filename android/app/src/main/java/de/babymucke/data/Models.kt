package de.babymucke.data

import de.babymucke.stream.isStreamUrl
import java.util.UUID

data class Station(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val favorite: Boolean = false,
)

data class Song(
    val id: Long,
    val station: String,
    val raw: String,
    val start: Long,
    val end: Long?,
)

fun isPlayable(url: String): Boolean = isStreamUrl(url)
