package de.babymucke

import android.content.ContentResolver
import android.net.Uri
import android.os.CancellationSignal
import de.babymucke.data.StationStore
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Ein Dokumentanbieter kann sowohl beim Öffnen als auch mitten im Stream blockieren. */
internal class StationImport {
    private val signal = CancellationSignal()
    private val stream = AtomicReference<InputStream?>()

    suspend fun run(resolver: ContentResolver, uri: Uri, store: StationStore) = withContext(Dispatchers.IO) {
        val file = checkNotNull(resolver.openAssetFileDescriptor(uri, "r", signal))
        // createInputStream übergibt den Deskriptor an einen AutoCloseInputStream.
        val input = try {
            file.createInputStream()
        } catch (error: Exception) {
            file.close()
            throw error
        }
        stream.set(input)
        try {
            store.importFrom(input)
        } finally {
            stream.set(null)
            // Auch vor Eintritt in den IO-Kontext kann der Job bereits beendet sein.
            if (!currentCoroutineContext().isActive) runCatching { input.close() }
        }
    }

    // Erst den Job abbrechen. Auch ein Anbieter, der das Signal ignoriert,
    // darf nach dem Abbruch keine Sender mehr übernehmen.
    fun close() {
        runCatching { signal.cancel() }
        runCatching { stream.getAndSet(null)?.close() }
    }
}
