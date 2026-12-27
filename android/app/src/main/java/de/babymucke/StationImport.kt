package de.babymucke

import android.content.ContentResolver
import android.net.Uri
import android.os.CancellationSignal
import de.babymucke.data.StationStore
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Ein Dokumentanbieter kann sowohl beim Öffnen als auch mitten im Stream blockieren. */
internal class StationImport {
    private val signal = CancellationSignal()
    private val stream = AtomicReference<InputStream?>()

    suspend fun run(resolver: ContentResolver, uri: Uri, store: StationStore) = withContext(Dispatchers.IO) {
        try {
            checkNotNull(resolver.openAssetFileDescriptor(uri, "r", signal)).use { file ->
                file.createInputStream().use {
                    stream.set(it)
                    currentCoroutineContext().ensureActive()
                    store.importFrom(it)
                }
            }
        } finally {
            stream.set(null)
        }
    }

    // Erst den Job abbrechen. Auch ein Anbieter, der das Signal ignoriert,
    // darf nach dem Abbruch keine Sender mehr übernehmen.
    fun close() {
        runCatching { signal.cancel() }
        runCatching { stream.getAndSet(null)?.close() }
    }
}
