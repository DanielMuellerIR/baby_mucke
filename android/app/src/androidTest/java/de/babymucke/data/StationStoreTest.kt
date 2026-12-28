package de.babymucke.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StationStoreTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = Files.createTempDirectory(app.cacheDir.toPath(), "stations-test-").toFile()
    private val preferenceName = "stations-test-${UUID.randomUUID()}"
    private val original = File(directory, "stations.json")
    private val testContext = object : ContextWrapper(app) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = directory
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            app.getSharedPreferences(preferenceName, mode)
    }

    @After
    fun cleanUp() {
        app.getSharedPreferences(preferenceName, Context.MODE_PRIVATE).edit().clear().commit()
        app.deleteSharedPreferences(preferenceName)
        directory.deleteRecursively()
    }

    @Test
    fun loadsStableSeedsAndDoesNotReseedAnEmptyList() = runBlocking {
        val store = StationStore(testContext)
        store.load()
        val first = store.stations.value
        assertTrue(first.size > 4)
        assertEquals(first, StationStore(testContext).also { it.load() }.stations.value)

        store.importJson("""[{"name":"Einzeln","url":"https://one.example"}]""")
        store.delete(store.stations.value.single().id)
        assertTrue(store.stations.value.isEmpty())
        assertEquals("[]", original.readText().trim())
        assertTrue(StationStore(testContext).also { it.load() }.stations.value.isEmpty())
    }

    @Test
    fun keepsAnImportedIosDemoListAcrossRestarts() = runBlocking {
        val legacy = """
            [
              {"name":"Smooth Chill","url":"https://media-ssl.musicradio.com/ChillMP3","favorite":true},
              {"name":"Austrian Rock Radio","url":"http://live.antenne.at/arr"},
              {"name":"Radio BOB","url":"http://live6.infonetmedia.si/Europa05"},
              {"name":"Deep House Radio","url":"http://62.210.105.16:7000/stream"}
            ]
        """.trimIndent()
        val store = StationStore(testContext)
        store.load()
        store.importJson(legacy)
        val imported = store.stations.value
        assertEquals(
            listOf("Smooth Chill", "Austrian Rock Radio", "Radio BOB", "Deep House Radio"),
            imported.map { it.name },
        )
        assertEquals(imported, StationStore(testContext).also { it.load() }.stations.value)
    }

    @Test
    fun importNormalizesIdsAndPreservesTheLastPlayedEnabledDuplicate() = runBlocking {
        val store = StationStore(testContext)
        store.load()
        val selected = store.defaultStation()!!
        val upper = selected.id.uppercase()
        store.markPlayed(upper)
        val backup = original.readBytes()

        store.importJson(
            """[
                {"id":"$upper","name":" Still ","url":" https://s.example ","enabled":false},
                {"id":"${selected.id}","name":" Weiter ","url":" https://w.example ","favorite":"false"},
                {"id":"invalid","name":"Dritter","url":"https://d.example","enabled":0},
                {"name":"Kaputt","url":"https:missing-host"}
            ]""",
        )

        val imported = store.stations.value
        assertEquals(listOf("Still", "Weiter", "Dritter"), imported.map { it.name })
        assertEquals(3, imported.map { it.id }.toSet().size)
        assertNotEquals(selected.id, imported[0].id)
        assertEquals(selected.id, imported[1].id)
        assertEquals("https://w.example", imported[1].url)
        assertFalse(imported[1].favorite)
        assertTrue(imported[2].enabled)
        assertEquals(imported[1], store.defaultStation())
        assertArrayEquals(backup, File(directory, "stations.backup.json").readBytes())

        val exported = store.exportBytes()
        store.importFrom(exported.inputStream())
        assertEquals(imported, store.stations.value)
        val reopened = StationStore(testContext).also { it.load() }
        assertEquals(imported, reopened.stations.value)
        assertEquals(imported[1], reopened.defaultStation())
    }

    @Test
    fun firstEnabledFavoriteWinsUnlessAnotherEnabledStationWasPlayed() = runBlocking {
        val store = StationStore(testContext).also { it.load() }
        store.importJson(
            """[
                {"name":"Aus","url":"https://off.example","favorite":true,"enabled":false},
                {"name":"An","url":"https://on.example"},
                {"name":"Favorit","url":"https://favorite.example","favorite":true}
            ]"""
        )
        assertEquals("Favorit", store.defaultStation()?.name)
        store.markPlayed(store.stations.value[1].id)
        assertEquals("An", store.defaultStation()?.name)
    }

    @Test
    fun upsertKeepsOrderAndConcurrentEditsAndDeleteClearsSelection() = runBlocking {
        original.writeText("[]")
        val store = StationStore(testContext).also { it.load() }
        val first = Station(name = "Erster", url = "https://first.example")
        val second = Station(name = "Zweiter", url = "http://second.example", favorite = true)
        store.upsert(first)
        store.upsert(second)
        assertEquals(second, store.defaultStation())
        store.markPlayed(first.id)
        val changed = first.copy(name = "Neuer Name")
        store.upsert(first.copy(id = first.id.uppercase(), name = "  Neuer Name  "))

        val remaining = (1..8).map { Station(name = "Sender $it", url = "https://s$it.example") }
        coroutineScope { remaining.map { station -> async { store.upsert(station) } }.awaitAll() }
        assertEquals(listOf(changed, second), store.stations.value.take(2))
        assertEquals(remaining.toSet(), store.stations.value.drop(2).toSet())
        assertEquals(changed, store.defaultStation())

        store.delete(first.id.uppercase())
        store.upsert(first)
        val reopened = StationStore(testContext).also { it.load() }
        assertEquals(second, reopened.defaultStation())
        assertEquals(first, reopened.stations.value.last())
    }

    @Test
    fun restoresTheRightBackupAcrossInterruptedImportCommits() = runBlocking {
        val store = StationStore(testContext).also { it.load() }
        val before = original.readBytes()
        val backup = File(directory, "stations.backup.json")
        val previous = File(directory, "stations.backup.previous")
        for (backupWritten in listOf(false, true)) {
            previous.writeText("[]")
            if (backupWritten) backup.writeBytes(before)
            store.load()
            assertEquals("[]", backup.readText())
            assertFalse(previous.exists())
            assertArrayEquals(before, original.readBytes())
        }

        previous.writeText("[]")
        backup.writeBytes(before)
        original.writeText("[]")
        store.load()
        assertFalse(previous.exists())
        assertArrayEquals(before, backup.readBytes())
        assertTrue(store.stations.value.isEmpty())
    }

    @Test
    fun preservesTheOriginalWhenRecoveryBackupFails() = runBlocking {
        original.writeText("{}")
        val backup = File(directory, "stations.json.bak").apply { mkdir() }
        val sentinel = File(backup, "sentinel").apply { writeText("keep") }
        val store = StationStore(testContext)
        assertTrue(runCatching { store.load() }.exceptionOrNull() is IOException)
        assertEquals("keep", sentinel.readText())
        assertEquals("{}", original.readText())
        assertTrue(backup.deleteRecursively())
        assertTrue(runCatching {
            store.upsert(Station(name = "Neu", url = "https://new.example"))
        }.exceptionOrNull() is IllegalStateException)
        assertEquals("{}", original.readText())

        store.load()
        assertEquals("{}", backup.readText())
        val recovered = store.stations.value
        assertTrue(recovered.isNotEmpty())
        assertEquals(recovered, StationStore(testContext).also { it.load() }.stations.value)
    }

    @Test
    fun unreadableOriginalBlocksSubsequentWritesUntilReload() = runBlocking {
        assertTrue(original.mkdir())
        val store = StationStore(testContext)
        assertTrue(runCatching { store.load() }.exceptionOrNull() is IOException)
        assertTrue(original.delete())
        val recovered = """[{"name":"Stamm","url":"https://stamm.example"}]"""
        original.writeText(recovered)
        assertTrue(runCatching { store.importJson("""[{"name":"Neu","url":"https://new.example"}]""") }
            .exceptionOrNull() is IllegalStateException)
        assertEquals(recovered, original.readText())
        store.load()
        assertEquals("Stamm", store.stations.value.single().name)
    }

    @Test
    fun rejectedImportsAndEditsKeepPublishedStateAndSelection() = runBlocking {
        val store = StationStore(testContext).also { it.load() }
        val before = store.stations.value
        val saved = original.readBytes()
        val selected = before.last { it.enabled }
        store.markPlayed(selected.id)
        val candidate = """[{"name":"Neu","url":"https://new.example"}]"""

        assertTrue(runCatching { store.importJson("[]") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { store.importJson("""[{"name":1,"url":"https://x.example"}]""") }
            .exceptionOrNull() is IOException)
        assertTrue(runCatching { store.importJson("$candidate garbage") }.exceptionOrNull() is IOException)
        assertTrue(File(directory, "stations.backup.json").mkdir())
        assertTrue(runCatching { store.importJson(candidate) }.exceptionOrNull() is IOException)
        assertArrayEquals(saved, original.readBytes())

        assertTrue(original.delete())
        assertTrue(original.mkdir())
        File(original, "sentinel").writeText("keep")
        assertTrue(runCatching { store.delete(selected.id) }.exceptionOrNull() is IOException)
        assertTrue(runCatching { store.upsert(selected.copy(name = "Ungespeichert")) }
            .exceptionOrNull() is IOException)
        assertEquals(before, store.stations.value)
        assertEquals(selected, store.defaultStation())
        assertEquals("keep", File(original, "sentinel").readText())
        assertNull(directory.listFiles()?.firstOrNull { it.extension == "tmp" })
    }

    @Test
    fun rejectsImportByteRowAndFieldLimitsBeforeChangingTheOriginal() = runBlocking {
        val store = StationStore(testContext).also { it.load() }
        val saved = original.readBytes()
        val before = store.stations.value
        val row = """{"name":"Eins","url":"https://one.example"}"""
        val oversizedName = "N".repeat(513)
        val oversizedUrl = "https://one.example/" + "u".repeat(8_192)

        val tooManyRows = List(MAX_STATIONS + 1) { row }.joinToString(",", "[", "]")
        assertTrue(runCatching { store.importJson(tooManyRows) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching {
            store.importJson("""[{"name":"$oversizedName","url":"https://one.example"}]""")
        }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching {
            store.upsert(Station(name = "Neu", url = oversizedUrl))
        }.exceptionOrNull() is IllegalArgumentException)

        val tooManyBytes = ByteArray(MAX_STATION_JSON_BYTES + 1) { ' '.code.toByte() }
        "[$row]".toByteArray().copyInto(tooManyBytes)
        assertTrue(runCatching { store.importFrom(tooManyBytes.inputStream()) }.exceptionOrNull() is IOException)

        assertEquals(before, store.stations.value)
        assertArrayEquals(saved, original.readBytes())
        assertFalse(File(directory, "stations.backup.json").exists())
    }

    @Test
    fun loadsAndExportsExistingListsWithOversizedFields() = runBlocking {
        val oversizedName = "N".repeat(513)
        original.writeText("""[{"name":"$oversizedName","url":"https://one.example"}]""")
        val store = StationStore(testContext).also { it.load() }
        assertEquals(oversizedName, store.stations.value.single().name)
        val exported = store.exportBytes()
        assertEquals(oversizedName, decodeStations(exported.inputStream()).stations.single().name)
    }

    @Test
    fun failedDocumentCloseDoesNotCommitOrReplaceTheBackup() = runBlocking {
        val store = StationStore(testContext).also { it.load() }
        val before = original.readBytes()
        val backup = File(directory, "stations.backup.json").apply { writeText("[]") }
        val input = object : FilterInputStream("""[{"name":"Neu","url":"https://one.example"}]""".byteInputStream()) {
            override fun close() = throw IOException("Provider could not close the document")
        }
        assertTrue(runCatching { store.importFrom(input) }.exceptionOrNull() is IOException)
        assertArrayEquals(before, original.readBytes())
        assertEquals("[]", backup.readText())
        assertEquals(decodeStations(before.inputStream()).stations, store.stations.value)
    }

    @Test
    fun aSlowCancelledImportDoesNotHoldTheWriteLockOrReplaceTheBackup() = runBlocking {
        val store = StationStore(testContext).also { it.load() }
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val input = object : FilterInputStream("""[{"name":"Import","url":"https://one.example"}]""".byteInputStream()) {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                started.complete(Unit)
                check(release.await(15, TimeUnit.SECONDS))
                return super.read(buffer, offset, length)
            }
        }
        val read = async { store.importFrom(input) }
        val added = Station(name = "Während des Imports", url = "https://added.example")
        try {
            withTimeout(5_000) {
                started.await()
                store.upsert(added)
            }
        } finally {
            read.cancel()
            release.countDown()
            read.join()
        }

        assertEquals(added, store.stations.value.last())
        assertFalse(File(directory, "stations.backup.json").exists())
        assertEquals(store.stations.value, decodeStations(original.readBytes().inputStream()).stations)
    }

    private suspend fun StationStore.importJson(json: String) = importFrom(json.byteInputStream())
}
