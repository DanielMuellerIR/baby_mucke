package de.babymucke

import androidx.annotation.OptIn
import androidx.media3.common.Metadata
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import de.babymucke.stream.IcyTitles
import de.babymucke.stream.PlaylistResolver
import de.babymucke.stream.ResolvedStream
import java.io.IOException
import okhttp3.Interceptor
import okhttp3.Response

@OptIn(UnstableApi::class)
internal class StreamMetadata(
    private val mediaId: String,
    private val resolver: PlaylistResolver,
    private val onTitle: (String) -> Unit,
) : AnalyticsListener, Interceptor {
    @Volatile var playlist: ResolvedStream? = null
        private set
    @Volatile private var charset: String? = null

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        charset = response.header("icy-charset")
        try {
            playlist = resolver.detectPlaylist(response)
        } catch (error: IOException) {
            response.close()
            throw error
        }
        return response
    }

    private fun AnalyticsListener.EventTime.matches(): Boolean =
        windowIndex in 0 until timeline.windowCount &&
            timeline.getWindow(windowIndex, Timeline.Window()).mediaItem.mediaId == mediaId

    override fun onMetadata(eventTime: AnalyticsListener.EventTime, metadata: Metadata) {
        if (!eventTime.matches()) return
        for (index in 0 until metadata.length()) {
            val entry = metadata[index]
            if (entry is IcyInfo) {
                IcyTitles.decode(entry.rawMetadata, charset)?.let(onTitle)
                return
            }
        }
        readTrackTitle(metadata, timed = true)
    }

    override fun onTracksChanged(eventTime: AnalyticsListener.EventTime, tracks: Tracks) {
        if (!eventTime.matches()) return
        for (group in tracks.groups) {
            for (index in 0 until group.length) {
                if (group.isTrackSelected(index)) group.getTrackFormat(index).metadata?.let { readTrackTitle(it, timed = false) }
            }
        }
    }

    // Der Anzeigename des Senders (icy-name) ist kein Musiktitel.
    internal fun readTrackTitle(metadata: Metadata, timed: Boolean) {
        var artist: String? = null
        var title: String? = null
        for (index in 0 until metadata.length()) {
            when (val tag = metadata[index]) {
                is VorbisComment -> when (tag.key.uppercase()) {
                    "ARTIST" -> artist = tag.value.trim().ifEmpty { null }
                    "TITLE" -> title = tag.value.trim().ifEmpty { null }
                }
                // Ein statischer ID3-Dateititel ist kein laufender HLS-Titel.
                is TextInformationFrame -> if (timed) {
                    val text = tag.values.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                    when (tag.id) {
                        "TPE1", "TP1" -> artist = text
                        "TIT2", "TT2" -> title = text
                    }
                }
            }
        }
        if (title != null) onTitle(listOfNotNull(artist, title).joinToString(" - "))
    }
}
