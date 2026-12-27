package de.babymucke.data

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SongHistoryTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val dbName = "history-test-${UUID.randomUUID()}.db"
    private val history = SongHistory(app, dbName)
    private val t0 = 1_700_000_000_000L

    @After
    fun cleanUp() = runBlocking {
        history.closeDatabase()
        app.deleteDatabase(dbName)
        Unit
    }

    @Test
    fun resumesSameStationAfterAShortFragmentAndDeduplicatesOpenSong() = runBlocking {
        history.loadAt(t0)
        history.note("DLF", "  ", t0)
        assertTrue(history.entries.value.isEmpty())
        history.note("DLF", " Nachrichten ", t0)
        val first = history.entries.value.single()

        history.note("DLF", "Nachrichten", t0 + 1_000)
        assertEquals(first, history.entries.value.single())
        history.note("DLF", "Jingle", t0 + 5_000)
        assertEquals(listOf("Nachrichten", "Jingle"), history.entries.value.map { it.raw })
        history.note("DLF", "Nachrichten", t0 + 9_999)
        assertEquals(first, history.entries.value.single())

        history.closeCurrent(t0 + 20_000)
        assertEquals(first.copy(end = t0 + 20_000), history.entries.value.single())
    }

    @Test
    fun doesNotMergeAcrossStationChangesOrExplicitStops() = runBlocking {
        history.loadAt(t0)
        history.note("DLF", "Nachrichten", t0)
        history.note("WDR", "Jingle", t0 + 30_000)
        history.note("DLF", "Nachrichten", t0 + 31_000)
        val second = history.entries.value.last()
        assertEquals(listOf(t0, t0 + 31_000), history.entries.value.map { it.start })

        history.closeCurrent(t0 + 61_000)
        history.note("DLF", "Nachrichten", t0 + 62_000)
        assertEquals(3, history.entries.value.size)
        assertNotEquals(second.id, history.entries.value.last().id)
        assertEquals(t0 + 61_000, history.entries.value[1].end)
    }

    @Test
    fun closesInterruptedListenOnLaunchAndPrunesBelowTwentySeconds() = runBlocking {
        history.loadAt(t0)
        history.note("S", "Genau zwanzig", t0)
        history.note("S", "Fast zwanzig", t0 + 20_000)
        history.note("S", "Offen", t0 + 39_999)
        val initial = history.entries.value
        history.closeDatabase()

        history.loadAt(t0 + 59_999)
        val expected = listOf(initial[0], initial[2].copy(end = t0 + 59_999))
        assertEquals(expected, history.entries.value)
        history.closeDatabase()
        history.loadAt(t0 + 90_000)
        assertEquals(expected, history.entries.value)
    }

    @Test
    fun dateDeletionKeepsOpenAndExactCutoffEntriesAndClearPersists() = runBlocking {
        history.loadAt(t0)
        history.note("S", "Alt", t0)
        history.note("S", "Grenze", t0 + 30_000)
        history.note("S", "Offen", t0 + 60_000)
        history.removeOlderThan(t0 + 60_000)
        assertEquals(listOf("Grenze", "Offen"), history.entries.value.map { it.raw })
        history.delete(history.entries.value.first().id)
        history.removeOlderThan(t0 + 600_000)
        val open = history.entries.value.single()
        assertEquals("Offen", open.raw)
        assertNull(open.end)
        history.clear()
        assertTrue(history.entries.value.isEmpty())

        history.closeDatabase()
        history.loadAt(t0 + 600_000)
        assertTrue(history.entries.value.isEmpty())
    }

    @Test
    fun retainsOnlyTheNewestTwoThousandInInsertionOrder() = runBlocking {
        history.loadAt(t0)
        for (index in 0..2_000) history.note("S", "Titel $index", t0 + index * 30_000L)
        assertEquals(2_000, history.entries.value.size)
        assertEquals("Titel 1", history.entries.value.first().raw)
        assertEquals("Titel 2000", history.entries.value.last().raw)
        history.closeDatabase()
        history.loadAt(t0 + 2_001 * 30_000L)
        assertEquals((1..2_000).map { "Titel $it" }, history.entries.value.map { it.raw })
    }

    @Test
    fun failedSongChangeRollsBackTheClosedTitleAndPreservesPublishedState() = runBlocking {
        history.loadAt(t0)
        history.note("S", "Bleibt offen", t0)
        val before = history.entries.value
        val dbFile = app.getDatabasePath(dbName)
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("CREATE TRIGGER reject_song BEFORE INSERT ON songs BEGIN SELECT RAISE(ABORT, 'reject'); END")
        }

        assertTrue(runCatching { history.note("S", "Scheitert", t0 + 30_000) }.exceptionOrNull() is SQLiteException)
        assertEquals(before, history.entries.value)
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.rawQuery("SELECT ended_at FROM songs", null).use { rows ->
                assertEquals(1, rows.count)
                assertTrue(rows.moveToFirst())
                assertTrue(rows.isNull(0))
            }
            db.execSQL("DROP TRIGGER reject_song")
        }
        history.note("S", "Klappt", t0 + 30_000)
        assertEquals(listOf("Bleibt offen", "Klappt"), history.entries.value.map { it.raw })
    }

    @Test
    fun retainsCorruptDatabaseBytesAndBlocksWrites() = runBlocking {
        val dbFile = app.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        val damaged = ByteArray(4_096) { 0x41 }
        dbFile.writeBytes(damaged)

        assertTrue(runCatching { history.loadAt(t0) }.exceptionOrNull() is SQLiteException)
        assertTrue(runCatching { history.clear() }.exceptionOrNull() is IllegalStateException)
        assertArrayEquals(damaged, dbFile.readBytes())
    }
}
