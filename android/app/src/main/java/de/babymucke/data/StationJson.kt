package de.babymucke.data

import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.StringWriter
import java.util.UUID
import kotlinx.coroutines.CancellationException

internal data class DecodedStations(val stations: List<Station>, val needsIdMigration: Boolean)

internal const val MAX_STATION_JSON_BYTES = 4 * 1024 * 1024
internal const val MAX_STATIONS = 5_000
internal const val MAX_NAME_LENGTH = 512
internal const val MAX_URL_LENGTH = 8_192

internal fun decodeStationImport(input: InputStream, checkActive: () -> Unit): List<Station> =
    decodeStations(StationImportStream(input, checkActive), enforceImportLimits = true).stations

internal fun decodeStations(input: InputStream): DecodedStations = decodeStations(input, enforceImportLimits = false)

private fun decodeStations(input: InputStream, enforceImportLimits: Boolean): DecodedStations = try {
    JsonReader(InputStreamReader(input, Charsets.UTF_8.newDecoder())).decodeStations(enforceImportLimits)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: IllegalStateException) {
    throw IOException("Ungültige Struktur der Senderliste.", error)
}

private fun JsonReader.decodeStations(enforceImportLimits: Boolean): DecodedStations {
    val stations = mutableListOf<Station>()
    var needsIdMigration = false
    beginArray()
    while (hasNext()) {
        require(!enforceImportLimits || stations.size < MAX_STATIONS) { "Zu viele Sender in der Importdatei." }
        var rawId: String? = null
        var name: String? = null
        var url: String? = null
        var enabled = true
        var favorite = false
        beginObject()
        while (hasNext()) {
            when (nextName()) {
                "id" -> rawId = readStringOrNull()
                "name" -> name = readStringOrNull().also {
                    require(!enforceImportLimits || it == null || it.length <= MAX_NAME_LENGTH) {
                        "Sendername zu lang."
                    }
                }
                "url" -> url = readStringOrNull().also {
                    require(!enforceImportLimits || it == null || it.length <= MAX_URL_LENGTH) {
                        "Senderadresse zu lang."
                    }
                }
                "enabled" -> enabled = readBooleanOrDefault(true)
                "favorite" -> favorite = readBooleanOrDefault(false)
                else -> skipValue()
            }
        }
        endObject()
        val id = canonicalStationId(rawId) ?: UUID.randomUUID().toString()
        if (id != rawId) needsIdMigration = true
        stations += Station(
            id = id,
            name = name ?: throw IOException("Sendername fehlt oder ist kein Text."),
            url = url ?: throw IOException("Senderadresse fehlt oder ist kein Text."),
            enabled = enabled,
            favorite = favorite,
        )
    }
    endArray()
    if (peek() != JsonToken.END_DOCUMENT) throw IOException("Daten nach der Senderliste.")
    return DecodedStations(stations, needsIdMigration)
}

internal fun checkStationFieldLengths(station: Station) {
    require(station.name.length <= MAX_NAME_LENGTH) { "Sendername zu lang." }
    require(station.url.length <= MAX_URL_LENGTH) { "Senderadresse zu lang." }
}

internal fun encodeStations(stations: List<Station>): ByteArray {
    val buffer = StringWriter()
    JsonWriter(buffer).use { writer ->
        writer.setIndent("  ")
        writer.beginArray()
        for (station in stations) {
            writer.beginObject()
            writer.name("enabled").value(station.enabled)
            writer.name("favorite").value(station.favorite)
            writer.name("id").value(station.id)
            writer.name("name").value(station.name)
            writer.name("url").value(station.url)
            writer.endObject()
        }
        writer.endArray()
    }
    return buffer.toString().toByteArray(Charsets.UTF_8)
}

internal fun canonicalStationId(rawId: String?): String? {
    if (rawId == null || rawId.length != 36) return null
    val id = try {
        UUID.fromString(rawId).toString()
    } catch (_: IllegalArgumentException) {
        return null
    }
    return id.takeIf { it.equals(rawId, ignoreCase = true) }
}

private fun JsonReader.readStringOrNull(): String? {
    if (peek() == JsonToken.STRING) return nextString()
    skipValue()
    return null
}

private fun JsonReader.readBooleanOrDefault(default: Boolean): Boolean {
    if (peek() == JsonToken.BOOLEAN) return nextBoolean()
    skipValue()
    return default
}

private class StationImportStream(input: InputStream, private val checkActive: () -> Unit) : FilterInputStream(input) {
    private var remaining = MAX_STATION_JSON_BYTES

    override fun read(): Int {
        checkActive()
        val result = super.read()
        if (result != -1) consume(1)
        return result
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        checkActive()
        // Ein zusätzliches Byte unterscheidet eine exakt passende Datei von einer zu großen.
        val count = super.read(buffer, offset, minOf(length, remaining + 1))
        if (count > 0) consume(count)
        return count
    }

    private fun consume(count: Int) {
        remaining -= count
        if (remaining < 0) throw IOException("Senderdatei größer als 4 MiB.")
    }
}
