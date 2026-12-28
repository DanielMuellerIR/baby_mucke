package de.babymucke

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.babymucke.data.Station
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class RadioModel(application: Application) : AndroidViewModel(application) {
    private val app = application as RadioApp
    private val prefs = app.getSharedPreferences("display", Context.MODE_PRIVATE)
    private val appearance = MutableStateFlow(
        Appearance.entries.find { it.name == prefs.getString("mode", null) } ?: Appearance.SYSTEM
    )
    private val stationWriteVersion = MutableStateFlow(0L)
    private enum class Write { IDLE, EDIT, IMPORT }
    private val writing = MutableStateFlow(Write.IDLE)
    private var transfer: StationImport? = null
    private var importJob: Job? = null
    val pendingImport = MutableStateFlow<Uri?>(null)
    private val player = MutableStateFlow(NowPlaying())
    private val playerReady = MutableStateFlow(false)
    private var connectionBinder: RadioService.LocalBinder? = null
    private var observation: Job? = null
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            connectionBinder = binder as RadioService.LocalBinder
            playerReady.value = true
            observation?.cancel()
            observation = viewModelScope.launch { binder.service.nowPlaying.collect { player.value = it } }
        }
        override fun onServiceDisconnected(name: ComponentName) {
            observation?.cancel()
            connectionBinder = null
            playerReady.value = false
            player.value = NowPlaying()
            report(UiError.PLAYER)
        }
    }
    private val bound = app.bindService(
        Intent(app, RadioService::class.java).setAction(RadioService.LOCAL_BIND),
        connection, Context.BIND_AUTO_CREATE
    )

    init {
        if (!bound) report(UiError.PLAYER)
        app.retryLoading()
    }

    private val content = combine(app.stations.stations, app.history.entries, player, appearance, app.historyLoaded) {
        stations, history, now, mode, loaded ->
        RadioUi(
            stations, history, now.station ?: app.stations.defaultStation(),
            now.playback, now.title, now.startedAt, mode, historyLoaded = loaded
        )
    }
    private val display = combine(content, app.exporting, playerReady) { ui, exporting, ready ->
        ui.copy(exporting = exporting, playerReady = ready)
    }
    val state = combine(display, writing, pendingImport, app.error, stationWriteVersion) { ui, busy, pending, error, version ->
        ui.copy(
            saving = busy != Write.IDLE, importing = busy == Write.IMPORT,
            importPending = pending != null, error = error, stationWriteVersion = version
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), RadioUi(appearance = appearance.value))

    fun play(station: Station) {
        connectionBinder?.service?.play(station) ?: report(UiError.PLAYER)
    }

    fun toggle() {
        val radio = connectionBinder?.service ?: return report(UiError.PLAYER)
        if (radio.nowPlaying.value.active) radio.stopRadio()
        else (radio.nowPlaying.value.station ?: app.stations.defaultStation())?.let(::play)
    }

    fun setAppearance(mode: Appearance) {
        appearance.value = mode
        prefs.edit { putString("mode", mode.name) }
    }

    fun save(station: Station) =
        write(UiError.STATIONS) { app.stations.upsert(station) }

    fun delete(station: Station) =
        write(UiError.STATIONS) { app.stations.delete(station.id) }

    fun confirmImport(replace: Boolean) {
        val uri = pendingImport.value ?: return
        pendingImport.value = null
        if (!replace) return
        if (writing.value != Write.IDLE) return report(UiError.IMPORT)
        val request = StationImport()
        transfer = request
        writing.value = Write.IMPORT
        importJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                app.attempt(UiError.IMPORT) {
                    request.run(app.contentResolver, uri, app.stations)
                }
            } finally {
                if (transfer === request) clearImport()
            }
        }
        importJob?.start()
    }

    fun export(uri: Uri) = app.export(uri)

    fun cancelImport() {
        val request = transfer ?: return
        importJob?.cancel()
        clearImport()
        app.closeDocument(request)
    }

    private fun clearImport() {
        transfer = null
        importJob = null
        writing.value = Write.IDLE
    }

    private fun write(error: UiError, operation: suspend () -> Unit) {
        if (writing.value != Write.IDLE) return report(error)
        writing.value = Write.EDIT
        viewModelScope.launch {
            try {
                if (app.attempt(error, operation) && error == UiError.STATIONS) stationWriteVersion.value++
            } finally {
                writing.value = Write.IDLE
            }
        }
    }

    fun deleteSong(id: Long) = app.changeHistory { delete(id) }

    fun clearHistory(range: HistoryRange) {
        val now = ZonedDateTime.now()
        val cutoff = when (range) {
            HistoryRange.DAY -> now.minusDays(1)
            HistoryRange.THREE_DAYS -> now.minusDays(3)
            HistoryRange.WEEK -> now.minusWeeks(1)
            HistoryRange.MONTH -> now.minusMonths(1)
            HistoryRange.ALL -> null
        }
        app.changeHistory {
            if (cutoff == null) clear() else removeOlderThan(cutoff.toInstant().toEpochMilli())
        }
    }

    fun report(error: UiError) { app.error.value = error }
    fun retryLoading() {
        dismissError()
        app.retryLoading()
    }

    fun dismissError() { app.error.value = null }

    override fun onCleared() {
        cancelImport()
        if (bound) app.unbindService(connection)
        connectionBinder = null
    }
}
