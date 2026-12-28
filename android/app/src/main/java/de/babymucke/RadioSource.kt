package de.babymucke

import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.CompositeMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.Allocator
import de.babymucke.stream.PlaylistResolver
import de.babymucke.stream.ResolvedStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

// Bereits während der Playlist-Auflösung ist der Player im Zustand BUFFERING.
// So übernimmt Media3 den Vordergrunddienst, bevor die App in den Hintergrund geht.
@OptIn(UnstableApi::class)
internal class RadioSource(
    initial: MediaItem,
    private val resolver: PlaylistResolver,
    private val client: OkHttpClient,
    private val metadata: StreamMetadata,
    private val detected: ResolvedStream? = null,
) : CompositeMediaSource<Unit>() {
    @Volatile private var item = initial
    private var child: MediaSource? = null
    private var resolution: Job? = null
    private var failure: IOException? = null

    override fun prepareSourceInternal(mediaTransferListener: TransferListener?) {
        super.prepareSourceInternal(mediaTransferListener)
        val dispatcher = Handler(checkNotNull(Looper.myLooper())).asCoroutineDispatcher()
        resolution = CoroutineScope(dispatcher).launch {
            try {
                val stream = detected?.takeIf { it.hls }
                    ?: resolver.resolve(detected?.url ?: checkNotNull(item.localConfiguration).uri.toString())
                val resolved = item.buildUpon().setUri(stream.url).apply {
                    if (stream.hls) setMimeType(MimeTypes.APPLICATION_M3U8)
                }.build()
                // HLS-Segmente brauchen weder die ICY-Zeichensatzerkennung noch
                // eine weitere Prüfung, ob sie selbst eine Playlist sind.
                val http = if (stream.hls) client else client.newBuilder().addInterceptor(metadata).build()
                val factory = DefaultMediaSourceFactory(OkHttpDataSource.Factory(http))
                val source = factory.createMediaSource(resolved)
                child = source
                prepareChildSource(Unit, source)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failure = IOException("Unable to prepare radio stream", error)
            }
        }
    }

    override fun maybeThrowSourceInfoRefreshError() {
        super.maybeThrowSourceInfoRefreshError()
        failure?.let { throw it }
    }

    override fun getMediaItem() = item

    override fun canUpdateMediaItem(mediaItem: MediaItem) = mediaItem.mediaId == item.mediaId

    override fun updateMediaItem(mediaItem: MediaItem) {
        item = item.buildUpon().setMediaMetadata(mediaItem.mediaMetadata).build()
        child?.let { source ->
            val update = source.mediaItem.buildUpon().setMediaMetadata(item.mediaMetadata).build()
            if (source.canUpdateMediaItem(update)) source.updateMediaItem(update)
        }
    }

    override fun onChildSourceInfoRefreshed(id: Unit, mediaSource: MediaSource, newTimeline: Timeline) {
        refreshSourceInfo(newTimeline)
    }

    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long) =
        checkNotNull(child).createPeriod(id, allocator, startPositionUs)

    override fun releasePeriod(mediaPeriod: MediaPeriod) = checkNotNull(child).releasePeriod(mediaPeriod)

    override fun releaseSourceInternal() {
        resolution?.cancel()
        resolution = null
        super.releaseSourceInternal()
        child = null
        failure = null
    }
}
