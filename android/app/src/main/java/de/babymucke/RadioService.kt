package de.babymucke

import android.app.ForegroundServiceStartNotAllowedException
import android.app.PendingIntent
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import de.babymucke.data.Station
import de.babymucke.stream.PlaylistResolver
import de.babymucke.stream.ResolvedStream
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class NowPlaying(
    val station: Station? = null,
    val playback: Playback = Playback.READY,
    val title: String = "",
    val startedAt: Long? = null,
) {
    val active get() = playback == Playback.LOADING || playback == Playback.PLAYING
}

@OptIn(UnstableApi::class)
class RadioService : MediaSessionService(), Player.Listener {
    private val app get() = application as RadioApp
    private val scope = MainScope()
    private val callbacks by lazy { Handler(player.applicationLooper) }
    private val now = MutableStateFlow(NowPlaying())
    val nowPlaying = now.asStateFlow()
    private val resolver by lazy { PlaylistResolver(app.client) }
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaSession
    private var metadata: StreamMetadata? = null
    private var generation = 0L
    private var awaitingForeground = false
    private var retriedPlaylist = false

    inner class LocalBinder : Binder() {
        val service get() = this@RadioService
    }

    override fun onBind(intent: Intent?): IBinder? {
        val mediaBinder = super.onBind(intent)
        return if (intent?.action == LOCAL_BIND) LocalBinder() else mediaBinder
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build().also { it.addListener(this) }

        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        session = MediaSession.Builder(this, RemotePlayer())
            .setSessionActivity(openApp)
            .setCallback(RadioCommands())
            .build()
        addSession(session)
        scope.launch { app.stations.stations.collect(::synchronize) }
    }

    fun play(station: Station) {
        val saved = app.stations.stations.value.firstOrNull { it.id == station.id && it.enabled } ?: return
        val current = now.value
        if (current.active && current.station == saved) return
        reset()
        app.stations.markPlayed(saved.id)
        now.value = NowPlaying(saved, Playback.LOADING)
        retriedPlaylist = false
        start(saved)
    }

    private fun start(station: Station, detected: ResolvedStream? = null) {
        val request = generation
        val item = MediaItem.Builder()
            .setMediaId(request.toString())
            .setUri(station.url)
            .setMediaMetadata(description(station, ""))
            .build()
        // Der Zeichensatz gehört zur konkreten HTTP-Antwort. Ein später Header
        // des alten Senders darf den Decoder des nächsten nicht verändern.
        val listener = StreamMetadata(item.mediaId, resolver) { title ->
            if (request == generation) showTitle(title)
        }
        metadata = listener
        // Der Renderer sendet ICY-Pakete ohne Sender-ID. Die Nachricht läuft
        // nach dem alten Stop auf dem Playback-Thread. Erst danach darf ein
        // neuer Listener auf dem Main-Thread Pakete entgegennehmen.
        // Synchroner Handler wie im Renderer. Ein asynchroner Handler könnte
        // alte Pakete während der Layoutphase im Main-Looper überholen.
        player.createMessage { _, _ ->
            callbacks.post {
                if (request == generation) player.addAnalyticsListener(listener)
            }
        }.send()
        player.setMediaSource(RadioSource(item, resolver, app.client, listener, detected))
        // Ab Android 15 darf eine Hintergrund-App erst nach der
        // Vordergrundmeldung Audiofokus anfordern. Das gilt auch beim
        // Fortsetzen per Kopfhörer nach Ablauf der Media3-Nachlaufzeit.
        awaitingForeground = Build.VERSION.SDK_INT >= 35
        player.prepare()
        if (Build.VERSION.SDK_INT < 35) player.play()
    }

    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        val request = generation
        try {
            super.onUpdateNotification(session, startInForegroundRequired || awaitingForeground)
        } catch (error: IllegalStateException) {
            if (Build.VERSION.SDK_INT < 31 || error !is ForegroundServiceStartNotAllowedException) throw error
            callbacks.post {
                if (request == generation && now.value.active) stopRadio(Playback.ERROR)
            }
            return
        }
        if (awaitingForeground && isPlaybackOngoing && player.playbackState != Player.STATE_IDLE) {
            awaitingForeground = false
            player.play()
        }
    }

    private fun description(station: Station, title: String) = MediaMetadata.Builder()
        .setTitle(title.ifBlank { station.name })
        .setArtist(if (title.isNotBlank()) station.name else "")
        .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
        .build()

    private fun showTitle(title: String) {
        val current = now.value
        val station = current.station ?: return
        if (!current.active || title.isBlank() || current.title == title) return
        now.value = current.copy(title = title)
        updateDescription()
        val at = System.currentTimeMillis()
        app.changeHistory { note(station.name, title, at) }
    }

    private fun updateDescription() {
        val item = player.currentMediaItem ?: return
        val station = now.value.station ?: return
        val updated = item.buildUpon().setMediaMetadata(description(station, now.value.title)).build()
        player.replaceMediaItem(0, updated)
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (!now.value.active || player.currentMediaItem?.mediaId != generation.toString()) return
        when {
            player.playerError != null -> {
                val playlist = metadata?.playlist
                val station = now.value.station
                if (playlist != null && station != null && !retriedPlaylist) {
                    retriedPlaylist = true
                    reset()
                    now.value = NowPlaying(station, Playback.LOADING)
                    start(station, playlist)
                } else stopRadio(Playback.ERROR)
            }
            player.playbackState == Player.STATE_ENDED -> stopRadio()
            awaitingForeground -> return
            !player.playWhenReady -> stopRadio()
            player.isPlaying && now.value.playback != Playback.PLAYING ->
                now.value = now.value.copy(
                    playback = Playback.PLAYING,
                    startedAt = now.value.startedAt ?: System.currentTimeMillis()
                )
            !player.isPlaying -> now.value = now.value.copy(playback = Playback.LOADING)
        }
    }

    private fun synchronize(stations: List<Station>) {
        val current = now.value.station ?: return
        val saved = stations.firstOrNull { it.enabled && it.id == current.id }
        when {
            saved == null -> {
                reset()
                now.value = NowPlaying()
                stopSelf()
            }
            saved.url != current.url && now.value.active -> play(saved)
            saved != current -> {
                now.value = now.value.copy(station = saved)
                updateDescription()
            }
        }
    }

    fun stopRadio(status: Playback = Playback.STOPPED) {
        val station = now.value.station
        reset(clear = status == Playback.ERROR)
        now.value = NowPlaying(station, status)
        if (status == Playback.ERROR) stopSelf()
        updateDescription()
    }

    private fun reset(clear: Boolean = true) {
        generation++
        awaitingForeground = false
        metadata?.let(player::removeAnalyticsListener)
        metadata = null
        if (now.value.active) {
            val at = System.currentTimeMillis()
            app.changeHistory { closeCurrent(at) }
        }
        player.pause()
        player.stop()
        if (clear) player.clearMediaItems()
    }

    // Pausieren beendet bei Live-Radio die Verbindung. Beim Fortsetzen
    // wird die Playlist erneut aufgelöst, statt einen alten Puffer zu spielen.
    private inner class RemotePlayer : ForwardingPlayer(player) {
        override fun prepare() = Unit
        override fun play() {
            val request = generation
            // Ein Medienknopf kann dem ersten Laden der Sender zuvorkommen.
            // Ein inzwischen gewählter Sender oder Stopp hat Vorrang.
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                // Der vom System gestartete Dienst muss zeitnah spielen oder
                // sich selbst beenden, auch wenn keine Sender mehr aktiv sind.
                val station = withTimeoutOrNull(3_000) {
                    app.awaitStations()
                    now.value.station ?: app.stations.defaultStation()
                }
                if (request != generation) return@launch
                if (station == null) stopSelf() else this@RadioService.play(station)
            }
        }
        override fun pause() = stopRadio()
        override fun stop() = stopRadio()
        override fun setPlayWhenReady(playWhenReady: Boolean) = if (playWhenReady) play() else pause()
    }

    private inner class RadioCommands : MediaSession.Callback {
        // Live-Radio hat keine Position zum Fortsetzen. Die Auswahl ist beim
        // Kaltstart ggf. noch leer. RemotePlayer.play wartet auf die Sender
        // und öffnet ausschließlich dort die neue RadioSource.
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val station = now.value.station ?: app.stations.defaultStation()
            val item = station?.let {
                MediaItem.Builder().setMediaId(it.id).setUri(it.url)
                    .setMediaMetadata(description(it, "")).build()
            }
            return Futures.immediateFuture(
                MediaSession.MediaItemsWithStartPosition(listOfNotNull(item), C.INDEX_UNSET, C.TIME_UNSET)
            )
        }

        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val allowed = Player.Commands.Builder().addAll(
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE,
                Player.COMMAND_GET_METADATA, Player.COMMAND_PLAY_PAUSE, Player.COMMAND_STOP,
                Player.COMMAND_PREPARE, Player.COMMAND_GET_AUDIO_ATTRIBUTES
            ).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailablePlayerCommands(allowed).build()
        }
    }

    override fun onDestroy() {
        reset()
        scope.cancel()
        callbacks.removeCallbacksAndMessages(null)
        session.release()
        player.release()
        super.onDestroy()
    }

    companion object {
        const val LOCAL_BIND = "de.babymucke.LOCAL_BIND"
    }
}
