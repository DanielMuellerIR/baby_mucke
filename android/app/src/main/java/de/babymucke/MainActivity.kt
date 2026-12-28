package de.babymucke

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.core.net.toUri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.babymucke.data.Song
import de.babymucke.data.Station
import de.babymucke.stream.MusicLinks
import de.babymucke.ui.RadioScreen

class MainActivity : ComponentActivity(), RadioActions {
    private val model by viewModels<RadioModel>()
    private val importer = registerForActivityResult(OpenDocument()) { model.pendingImport.value = it }
    private val exporter = registerForActivityResult(CreateDocument("application/json")) { uri ->
        if (uri != null) model.export(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            RadioScreen(state, this)
        }
    }

    override fun play(station: Station) = model.play(station)
    override fun toggle() = model.toggle()
    override fun setAppearance(mode: Appearance) = model.setAppearance(mode)
    override fun save(station: Station) = model.save(station)
    override fun delete(station: Station) = model.delete(station)
    override fun cancelImport() = model.cancelImport()
    override fun confirmImport(replace: Boolean) = model.confirmImport(replace)
    override fun deleteSong(id: Long) = model.deleteSong(id)
    override fun clearHistory(range: HistoryRange) = model.clearHistory(range)
    override fun retryLoading() = model.retryLoading()
    override fun dismissError() = model.dismissError()

    override fun pickImport() = launchExternal(UiError.IMPORT) {
        importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
    }

    override fun exportStations() = launchExternal(UiError.EXPORT) { exporter.launch("stations.json") }
    override fun openPrivacy() = open("https://github.com/DanielMuellerIR/baby_mucke/blob/main/PRIVACY.md")
    override fun openLegalNotice() = open("https://dm0.de/impressum.html")
    override fun openApple(song: Song) = open(MusicLinks.apple(song.raw))
    override fun openSpotify(song: Song) = open(MusicLinks.spotify(song.raw))

    private fun open(url: String) = launchExternal(UiError.OPEN_LINK) {
        startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    }

    private inline fun launchExternal(error: UiError, action: () -> Unit) {
        try {
            action()
        } catch (_: ActivityNotFoundException) {
            model.report(error)
        } catch (_: SecurityException) {
            model.report(error)
        }
    }
}
