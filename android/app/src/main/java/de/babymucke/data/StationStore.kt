package de.babymucke.data

import android.content.Context
import androidx.core.content.edit
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class StationStore(context: Context) {
    private val appContext = context.applicationContext
    private val target by lazy { appContext.filesDir.toPath().resolve("stations.json") }
    private val backup get() = target.resolveSibling("stations.backup.json")
    private val previous get() = target.resolveSibling("stations.backup.previous")
    private val preferences by lazy { appContext.getSharedPreferences("stations", Context.MODE_PRIVATE) }
    private val io = Mutex()
    private val selection = Any()
    private val mutableStations = MutableStateFlow<List<Station>>(emptyList())
    @Volatile
    internal var loaded = false
        private set

    @Volatile
    private var lastPlayedId: String? = null

    val stations: StateFlow<List<Station>> = mutableStations.asStateFlow()

    suspend fun load(): Unit = withContext(Dispatchers.IO) {
        io.withLock {
            loaded = false
            synchronized(selection) {
                lastPlayedId = canonicalStationId(preferences.getString(LAST_PLAYED, null))
            }
            recoverBackup()
            val saved = readSavedBytes()
            if (saved == null) {
                publishSeeds(seedStations())
                return@withLock
            }

            val decoded = try {
                decodeStations(saved.inputStream())
            } catch (_: IOException) {
                // Erst das beschädigte Original sichern. Schlägt das fehl, bleiben Schreibzugriffe gesperrt.
                atomicWrite(target.resolveSibling("stations.json.bak"), saved)
                publishSeeds(seedStations())
                return@withLock
            }
            val unique = uniqueIds(decoded.stations)
            // Eine lesbare Liste bleibt auch dann verfügbar, wenn nur ihre ID-Migration fehlschlägt.
            mutableStations.value = unique
            loaded = true
            if (decoded.needsIdMigration || unique != decoded.stations) writeStations(unique)
        }
    }

    suspend fun upsert(station: Station): Unit = withContext(Dispatchers.IO) {
        io.withLock {
            checkLoaded()
            val id = requireNotNull(canonicalStationId(station.id)) { "Ungültige Sender-ID." }
            val cleaned = station.copy(id = id, name = station.name.trim(), url = station.url.trim())
            checkStationFieldLengths(cleaned)
            require(cleaned.name.isNotEmpty() && isPlayable(cleaned.url)) { "Ungültiger Sender." }
            val previous = stations.value
            val updated = previous.toMutableList()
            val index = updated.indexOfFirst { it.id == id }
            if (index >= 0) updated[index] = cleaned else updated.add(cleaned)
            require(index >= 0 || updated.size <= MAX_STATIONS) { "Zu viele Sender." }
            val encoded = encodeStations(updated)
            // Bereits vorhandene, größere Listen behalten ihre Daten und lassen sich verkleinern.
            require(encoded.size <= MAX_STATION_JSON_BYTES ||
                (index >= 0 && encoded.size <= encodeStations(previous).size)
            ) { "Senderliste größer als 4 MiB." }
            atomicWrite(target, encoded)
            mutableStations.value = updated.toList()
        }
    }

    suspend fun delete(id: String): Unit = withContext(Dispatchers.IO) {
        io.withLock {
            checkLoaded()
            val canonicalId = canonicalStationId(id) ?: return@withLock
            val updated = stations.value.filterNot { it.id == canonicalId }
            if (updated.size == stations.value.size) return@withLock
            writeStations(updated)
            synchronized(selection) {
                if (lastPlayedId == canonicalId) {
                    lastPlayedId = null
                    preferences.edit { remove(LAST_PLAYED) }
                }
                mutableStations.value = updated
            }
        }
    }

    // Der Store übernimmt den Stream und schließt ihn vor dem ersten Schreibzugriff.
    suspend fun importFrom(input: InputStream): Unit = withContext(Dispatchers.IO) {
        val context = currentCoroutineContext()
        val checkActive = { context.ensureActive() }
        val cleaned = input.use { decodeStationImport(it, checkActive) }.mapNotNull { station ->
            val name = station.name.trim()
            val url = station.url.trim()
            if (name.isEmpty() || !isPlayable(url)) null else station.copy(name = name, url = url)
        }
        require(cleaned.isNotEmpty()) { "Keine gültigen Sender gefunden." }
        checkActive()
        io.withLock {
            checkLoaded()
            val unique = uniqueIds(cleaned)
            val encoded = encodeStations(unique)
            require(encoded.size <= MAX_STATION_JSON_BYTES) { "Senderliste größer als 4 MiB." }
            checkActive()
            replaceWithBackup(encoded, checkActive)
            mutableStations.value = unique
        }
    }

    suspend fun exportBytes(): ByteArray = withContext(Dispatchers.IO) {
        val snapshot = io.withLock {
            checkLoaded()
            stations.value
        }
        encodeStations(snapshot)
    }

    fun markPlayed(id: String) {
        val validId = canonicalStationId(id) ?: return
        synchronized(selection) {
            if (validId == lastPlayedId || stations.value.none { it.id == validId }) return
            lastPlayedId = validId
            preferences.edit { putString(LAST_PLAYED, validId) }
        }
    }

    fun defaultStation(): Station? {
        val snapshot = stations.value
        val lastPlayed = lastPlayedId
        return snapshot.firstOrNull { it.id == lastPlayed && it.enabled }
            ?: snapshot.firstOrNull { it.favorite && it.enabled }
            ?: snapshot.firstOrNull { it.enabled }
    }

    private fun checkLoaded() {
        check(loaded) { "Senderliste konnte noch nicht geladen werden." }
    }

    private fun publishSeeds(seeds: List<Station>) {
        writeStations(seeds)
        mutableStations.value = seeds
        loaded = true
    }

    private fun seedStations(): List<Station> {
        val seeds = appContext.assets.open("seed-stations.json").use { decodeStations(it).stations }
        if (seeds.isEmpty()) throw IOException("Die mitgelieferte Senderliste ist leer.")
        return uniqueIds(seeds)
    }

    private fun uniqueIds(list: List<Station>): List<Station> {
        val lastPlayed = lastPlayedId
        val preferred = list.indexOfFirst { it.id == lastPlayed && it.enabled }
        val seen = mutableSetOf<String>()
        if (preferred >= 0) seen += list[preferred].id
        val occupied = list.mapTo(mutableSetOf()) { it.id }
        return list.mapIndexed { index, station ->
            if (index == preferred || seen.add(station.id)) station else {
                var id: String
                do {
                    id = UUID.randomUUID().toString()
                } while (!occupied.add(id))
                station.copy(id = id)
            }
        }
    }

    // Wenn der Prozess zwischen den beiden Umbenennungen endet, ist die
    // Sicherung noch identisch mit der aktiven Liste. Dann gilt die vorige
    // Sicherung weiter. Ein Import derselben Liste braucht keine neue Kopie.
    private fun recoverBackup() {
        if (!Files.exists(previous)) return
        val saved = readSavedBytes(backup)
        if (saved == null || saved.contentEquals(readSavedBytes())) {
            Files.move(previous, backup, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } else {
            Files.delete(previous)
        }
    }

    private fun replaceWithBackup(encoded: ByteArray, checkActive: () -> Unit) {
        recoverBackup()
        val original = readSavedBytes()
        if (original.contentEquals(encoded)) return
        var backedUp = false
        try {
            atomicWrite(target, encoded) {
                checkActive()
                if (original != null) {
                    atomicWrite(backup, original) {
                        checkActive()
                        if (Files.isRegularFile(backup)) {
                            Files.move(backup, previous, StandardCopyOption.ATOMIC_MOVE)
                        }
                    }
                    backedUp = true
                }
            }
        } catch (error: IOException) {
            try {
                if (backedUp && !Files.exists(previous)) Files.deleteIfExists(backup)
                else recoverBackup()
            } catch (rollback: IOException) {
                error.addSuppressed(rollback)
            }
            throw error
        }
        // Die aktive Liste ist schon festgeschrieben. Eine liegen gebliebene
        // Sicherung räumt recoverBackup beim nächsten Start oder Import auf.
        previous.toFile().delete()
    }

    private fun readSavedBytes(path: Path = target): ByteArray? = try {
        Files.readAllBytes(path)
    } catch (_: NoSuchFileException) {
        null
    }

    private fun writeStations(stations: List<Station>) = atomicWrite(target, encodeStations(stations))

    private companion object {
        const val LAST_PLAYED = "lastPlayedStationID"
    }
}

private fun atomicWrite(target: Path, bytes: ByteArray, beforeReplace: () -> Unit = {}) {
    val staging = Files.createTempFile(target.parent, ".${target.fileName}-", ".tmp")
    try {
        FileOutputStream(staging.toFile()).use { output ->
            output.write(bytes)
            output.fd.sync()
        }
        // Temp-Datei und Ziel liegen im selben Verzeichnis, damit der Austausch atomar bleibt.
        beforeReplace()
        Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        staging.toFile().delete()
    }
}
