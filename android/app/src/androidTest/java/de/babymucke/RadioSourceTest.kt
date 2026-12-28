package de.babymucke

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import de.babymucke.stream.PlaylistResolver
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class RadioSourceTest {
    @Test
    fun onlyTimedId3TitlesBecomeSongChanges() {
        val titles = mutableListOf<String>()
        val listener = StreamMetadata("one", PlaylistResolver(OkHttpClient())) { titles.add(it) }
        val artist = TextInformationFrame("TPE1", null, listOf("Artist"))
        val first = Metadata(artist, TextInformationFrame("TIT2", null, listOf("One")))
        listener.readTrackTitle(first, timed = false)
        listener.readTrackTitle(first, timed = true)
        listener.readTrackTitle(Metadata(artist), timed = true)
        listener.readTrackTitle(Metadata(TextInformationFrame("TIT2", null, listOf("Two"))), timed = true)
        assertEquals(listOf("Artist - One", "Two"), titles)
    }

    @Test
    fun readsIcyFromThePlayingConnectionAfterResolvingAsx() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("<asx><entry><ref href='live'/></entry></asx>"))
            server.enqueue(
                MockResponse().setHeader("Content-Type", "audio/mpeg")
                    .setHeader("icy-metaint", INTERVAL)
                    .setHeader("icy-charset", "Shift_JIS")
                    .setBody(silentMp3())
            )
            val client = OkHttpClient()
            val item = MediaItem.Builder().setMediaId("one")
                .setUri(server.url("/radio.asx").toString()).build()
            val title = CompletableDeferred<String>()
            val playing = CompletableDeferred<Unit>()
            val metadata = StreamMetadata(item.mediaId, PlaylistResolver(client)) { title.complete(it) }
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            withContext(Dispatchers.Main) {
                val player = ExoPlayer.Builder(context).build()
                try {
                    player.volume = 0f
                    player.addAnalyticsListener(metadata)
                    player.addListener(object : Player.Listener {
                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            if (isPlaying) playing.complete(Unit)
                        }
                        override fun onPlayerError(error: PlaybackException) {
                            playing.completeExceptionally(error)
                            title.completeExceptionally(error)
                        }
                    })
                    player.setMediaSource(RadioSource(item, PlaylistResolver(client), client, metadata))
                    player.prepare()
                    player.play()
                    withTimeout(12_000) {
                        playing.await()
                        assertEquals("東京", title.await())
                    }
                } finally {
                    player.release()
                }
            }
            assertEquals("/radio.asx", server.takeRequest(1, TimeUnit.SECONDS)?.path)
            val audio = server.takeRequest(1, TimeUnit.SECONDS)
            assertEquals("/live", audio?.path)
            assertEquals("1", audio?.getHeader("Icy-MetaData"))
            assertEquals(2, server.requestCount)
        }
    }

    private fun silentMp3(): Buffer {
        // Leere MPEG-1-Layer-III-Frames, 128 kbit/s bei 44,1 kHz.
        val frame = ByteArray(417)
        byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x90.toByte(), 0x00).copyInto(frame)
        val block = "StreamTitle='東京';".toByteArray(charset("Shift_JIS")).copyOf(32)
        return Buffer().apply {
            repeat(30) {
                repeat(16) { write(frame) }
                writeByte(2)
                write(block)
            }
        }
    }

    private companion object {
        const val INTERVAL = 417 * 16
    }
}
