package de.babymucke.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class SongHistory internal constructor(context: Context, databaseName: String) {
    constructor(context: Context) : this(context, "song-history.db")

    private val database = HistoryDatabase(context.applicationContext, databaseName)
    private val io = Mutex()
    private val mutableEntries = MutableStateFlow<List<Song>>(emptyList())
    private var loaded = false
    private var precedingEntryId: Long? = null

    val entries: StateFlow<List<Song>> = mutableEntries.asStateFlow()

    suspend fun load() = loadAt(System.currentTimeMillis())

    internal suspend fun loadAt(at: Long): Unit = withContext(Dispatchers.IO) {
        io.withLock {
            loaded = false
            val snapshot = database.writableDatabase.transaction {
                // Die tatsächliche Endzeit eines beim Beenden offenen Titels ist unbekannt.
                execSQL("UPDATE songs SET ended_at = ? WHERE ended_at IS NULL", arrayOf(at))
                execSQL("DELETE FROM songs WHERE ended_at - started_at < ?", arrayOf(SHORT_AT_LAUNCH_MS))
                execSQL(
                    "DELETE FROM songs WHERE id <= (SELECT id FROM songs ORDER BY id DESC LIMIT 1 OFFSET $MAX_ENTRIES)",
                )
                rawQuery("SELECT $COLUMNS FROM songs ORDER BY id", null).use { rows ->
                    buildList { while (rows.moveToNext()) add(rows.song()) }
                }
            }
            precedingEntryId = null
            mutableEntries.value = snapshot
            loaded = true
        }
    }

    suspend fun note(
        station: String,
        raw: String,
        at: Long = System.currentTimeMillis(),
    ): Unit = withContext(Dispatchers.IO) {
        io.withLock {
            checkLoaded()
            val text = raw.trim()
            if (text.isEmpty()) return@withLock
            val previous = entries.value.lastOrNull()?.takeIf { it.end == null }
            if (previous != null && previous.station == station && previous.raw == text) return@withLock

            val snapshot = entries.value.toMutableList()
            val nextPrecedingId = database.writableDatabase.transaction {
                if (previous != null) finishCurrent(snapshot, previous, at)
                val latest = snapshot.lastOrNull()
                // Bei A–B–A kann ein kurzer Einschub desselben Senders den Titel A fortsetzen.
                if (previous != null && previous.station == station &&
                    at >= previous.start && (at - previous.start) in 0L until SHORT_IMMEDIATE_MS &&
                    latest != null && latest.id == precedingEntryId &&
                    latest.station == station && latest.raw == text && latest.end == previous.start
                ) {
                    execSQL("UPDATE songs SET ended_at = NULL WHERE id = ?", arrayOf(latest.id))
                    snapshot[snapshot.lastIndex] = latest.copy(end = null)
                    null
                } else {
                    val values = ContentValues().apply {
                        put("station", station)
                        put("raw", text)
                        put("started_at", at)
                    }
                    val id = insertOrThrow("songs", null, values)
                    snapshot.add(Song(id, station, text, at, null))
                    if (snapshot.size > MAX_ENTRIES) {
                        val oldest = snapshot.removeAt(0)
                        execSQL("DELETE FROM songs WHERE id = ?", arrayOf(oldest.id))
                    }
                    previous?.id?.takeIf { it == latest?.id }
                }
            }
            precedingEntryId = nextPrecedingId
            mutableEntries.value = Collections.unmodifiableList(snapshot)
        }
    }

    suspend fun closeCurrent(at: Long = System.currentTimeMillis()): Unit = withContext(Dispatchers.IO) {
        io.withLock {
            checkLoaded()
            val previous = entries.value.lastOrNull()?.takeIf { it.end == null }
            if (previous != null) {
                val snapshot = entries.value.toMutableList()
                database.writableDatabase.transaction {
                    finishCurrent(snapshot, previous, at)
                }
                mutableEntries.value = Collections.unmodifiableList(snapshot)
            }
            precedingEntryId = null
        }
    }

    suspend fun delete(id: Long): Unit = withContext(Dispatchers.IO) {
        io.withLock {
            checkLoaded()
            val remaining = entries.value.filterNot { it.id == id }
            database.writableDatabase.transaction {
                execSQL("DELETE FROM songs WHERE id = ?", arrayOf(id))
            }
            mutableEntries.value = Collections.unmodifiableList(remaining)
        }
    }

    suspend fun removeOlderThan(cutoff: Long): Unit = withContext(Dispatchers.IO) {
        io.withLock {
            checkLoaded()
            // NULL bleibt durch den Vergleich unangetastet. Der Titel läuft noch.
            val remaining = entries.value.filterNot { it.end != null && it.end < cutoff }
            database.writableDatabase.transaction {
                execSQL("DELETE FROM songs WHERE ended_at < ?", arrayOf(cutoff))
            }
            mutableEntries.value = Collections.unmodifiableList(remaining)
        }
    }

    suspend fun clear(): Unit = withContext(Dispatchers.IO) {
        io.withLock {
            checkLoaded()
            database.writableDatabase.transaction { execSQL("DELETE FROM songs") }
            precedingEntryId = null
            mutableEntries.value = emptyList()
        }
    }

    internal suspend fun closeDatabase(): Unit = withContext(Dispatchers.IO) {
        io.withLock {
            database.close()
            loaded = false
        }
    }

    private fun checkLoaded() {
        check(loaded) { "Verlauf konnte noch nicht geladen werden." }
    }

    private fun SQLiteDatabase.finishCurrent(snapshot: MutableList<Song>, song: Song, at: Long) {
        if (at < song.start || (at - song.start) in 0L until SHORT_IMMEDIATE_MS) {
            execSQL("DELETE FROM songs WHERE id = ?", arrayOf(song.id))
            snapshot.removeAt(snapshot.lastIndex)
        } else {
            execSQL("UPDATE songs SET ended_at = ? WHERE id = ?", arrayOf(at, song.id))
            snapshot[snapshot.lastIndex] = song.copy(end = at)
        }
    }

    private fun Cursor.song(): Song = Song(
        id = getLong(0),
        station = getString(1),
        raw = getString(2),
        start = getLong(3),
        end = if (isNull(4)) null else getLong(4),
    )

    private class HistoryDatabase(context: Context, name: String) : SQLiteOpenHelper(
        context,
        name,
        null,
        1,
        // Androids Standardbehandlung würde eine beschädigte Datenbank löschen.
        DatabaseErrorHandler { },
    ) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE songs (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    station TEXT NOT NULL,
                    raw TEXT NOT NULL,
                    started_at INTEGER NOT NULL,
                    ended_at INTEGER
                )
                """.trimIndent(),
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            error("Keine Migration des Verlaufs von $oldVersion auf $newVersion vorhanden.")
        }
    }

    private companion object {
        const val COLUMNS = "id, station, raw, started_at, ended_at"
        const val MAX_ENTRIES = 2000
        const val SHORT_IMMEDIATE_MS = 5_000L
        const val SHORT_AT_LAUNCH_MS = 20_000L
    }
}
