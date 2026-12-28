package de.babymucke

import android.app.Application
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import de.babymucke.data.SongHistory
import de.babymucke.data.StationStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

class RadioApp : Application() {
    val stations by lazy { StationStore(this) }
    val history by lazy { SongHistory(this) }
    val client by lazy {
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder()
                    .header("User-Agent", "BabyMucke/${BuildConfig.VERSION_NAME}").build())
            }.build()
    }
    val exporting = MutableStateFlow(false)
    val historyLoaded = MutableStateFlow(false)
    val error = MutableStateFlow<UiError?>(null)
    private val scope = MainScope()
    private val historyLock = Mutex()
    private lateinit var initialStations: Job
    private var initialHistory: Job? = null

    suspend fun awaitStations() = initialStations.join()

    override fun onCreate() {
        super.onCreate()
        retryLoading()
    }

    // Niemals einen bereits benutzbaren Store neu einlesen. Beim Nachholen
    // der ID-Migration kann z. B. nur das Schreiben fehlgeschlagen sein.
    fun retryLoading() {
        if (!stations.loaded && (!::initialStations.isInitialized || initialStations.isCompleted)) {
            initialStations = scope.launch {
                if (!attempt(UiError.LOAD) { stations.load() } && stations.loaded) {
                    error.value = UiError.STATIONS
                }
            }
        }
        if (!historyLoaded.value && initialHistory?.isActive != true) {
            initialHistory = scope.launch {
                historyLock.withLock {
                    historyLoaded.value = attempt(UiError.LOAD) { history.load() }
                }
            }
        }
    }

    // Ein Stop darf eine noch laufende Speicherung des Titels nicht überholen.
    // Diese Arbeiten überleben auch das Schließen von Activity und Dienst.
    fun changeHistory(change: suspend SongHistory.() -> Unit) {
        scope.launch {
            historyLock.withLock {
                if (historyLoaded.value) attempt(UiError.HISTORY) { history.change() }
                else error.value = UiError.LOAD
            }
        }
    }

    // Ein geöffnetes Zieldokument kann nicht bei jedem Anbieter zurückgerollt
    // werden. Erst die Liste vollständig kodieren, dann unabhängig von der UI
    // fertig schreiben. Die Sender bleiben währenddessen bearbeitbar.
    fun export(uri: Uri) {
        if (!exporting.compareAndSet(false, true)) return
        scope.launch {
            try {
                attempt(UiError.EXPORT) {
                    val bytes = stations.exportBytes()
                    withContext(Dispatchers.IO) {
                        checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                    }
                }
            } finally {
                exporting.value = false
            }
        }
    }

    internal fun closeDocument(transfer: StationImport) {
        scope.launch(Dispatchers.IO) { transfer.close() }
    }

    suspend fun attempt(failure: UiError, action: suspend () -> Unit): Boolean {
        return try {
            action()
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            error.value = failure
            false
        }
    }
}
