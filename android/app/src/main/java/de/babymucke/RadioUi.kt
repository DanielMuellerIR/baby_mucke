package de.babymucke

import de.babymucke.data.Song
import de.babymucke.data.Station

enum class Appearance { SYSTEM, LIGHT, DARK }
enum class Playback { READY, LOADING, PLAYING, STOPPED, ERROR }
enum class UiError { LOAD, STATIONS, HISTORY, IMPORT, EXPORT, OPEN_LINK, PLAYER }
enum class HistoryRange { DAY, THREE_DAYS, WEEK, MONTH, ALL }

data class RadioUi(
    val stations: List<Station> = emptyList(),
    val history: List<Song> = emptyList(),
    val current: Station? = null,
    val playback: Playback = Playback.READY,
    val title: String = "",
    val startedAt: Long? = null,
    val appearance: Appearance = Appearance.SYSTEM,
    val error: UiError? = null,
    val importPending: Boolean = false,
    val exporting: Boolean = false,
    val importing: Boolean = false,
    val playerReady: Boolean = false,
    val saving: Boolean = false,
    val historyLoaded: Boolean = false,
    val stationWriteVersion: Long = 0,
)

interface RadioActions {
    fun play(station: Station)
    fun toggle()
    fun setAppearance(mode: Appearance)
    fun save(station: Station)
    fun delete(station: Station)
    fun pickImport()
    fun confirmImport(replace: Boolean)
    fun cancelImport()
    fun exportStations()
    fun deleteSong(id: Long)
    fun clearHistory(range: HistoryRange)
    fun openPrivacy()
    fun openLegalNotice()
    fun openApple(song: Song)
    fun openSpotify(song: Song)
    fun retryLoading()
    fun dismissError()
}
