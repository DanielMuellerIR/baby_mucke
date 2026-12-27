package de.babymucke

import androidx.annotation.OptIn
import androidx.media3.common.Metadata
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import de.babymucke.stream.IcyTitles
import java.io.IOException
import okhttp3.Interceptor
import okhttp3.Response

@OptIn(UnstableApi::class)
internal class StreamMetadata(
    private val mediaId: String,
    private val onTitle: (String) -> Unit,
) : AnalyticsListener, Interceptor {
    @Volatile var hlsUrl: String? = null
        private set
    @Volatile private var charset: String? = null

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        charset = response.header("icy-charset")
        // Manche Sender verbergen HLS hinter einem Redirect ohne Dateiendung.
        // Der erste Versuch nutzt die ohnehin offene Antwort, ohne zweiten Probe-GET.
        if (response.isSuccessful) {
            val type = response.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
            try {
                if (type.contains("mpegurl") || response.peekBody(7).string() == "#EXTM3U") {
                    hlsUrl = response.request.url.toString()
                }
            } catch (error: IOException) {
                response.close()
                throw error
            }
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
        readVorbis(metadata)
    }

    override fun onTracksChanged(eventTime: AnalyticsListener.EventTime, tracks: Tracks) {
        if (!eventTime.matches()) return
        for (group in tracks.groups) {
            for (index in 0 until group.length) {
                if (group.isTrackSelected(index)) group.getTrackFormat(index).metadata?.let(::readVorbis)
            }
        }
    }

    // Der Anzeigename des Senders (icy-name) ist kein Musiktitel.
    private fun readVorbis(metadata: Metadata) {
        var artist: String? = null
        var title: String? = null
        for (index in 0 until metadata.length()) {
            val tag = metadata[index] as? VorbisComment ?: continue
            when (tag.key.uppercase()) {
                "ARTIST" -> artist = tag.value.trim().ifEmpty { null }
                "TITLE" -> title = tag.value.trim().ifEmpty { null }
            }
        }
        if (title != null) onTitle(listOfNotNull(artist, title).joinToString(" - "))
    }
}
