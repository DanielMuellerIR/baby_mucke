package de.babymucke.stream

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.BufferedSource
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.ext.DefaultHandler2
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.util.concurrent.TimeUnit
import javax.xml.parsers.ParserConfigurationException
import javax.xml.parsers.SAXParserFactory
import kotlin.coroutines.resume

data class ResolvedStream(val url: String, val hls: Boolean)

class PlaylistResolver(client: OkHttpClient) {
    private val playlistClient = client.newBuilder()
        .followRedirects(false)
        .callTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()

    suspend fun resolve(url: String): ResolvedStream {
        val initialUrl = requireNotNull(mediaUrl(url)) { "Invalid HTTP(S) stream URL" }
        var current = MediaReference(initialUrl)
        val visited = mutableSetOf<HttpUrl>()
        repeat(MAX_PLAYLISTS) {
            currentCoroutineContext().ensureActive()
            val currentUrl = current.url
            if (isHls(currentUrl) || (!current.playlist && !needsResolution(currentUrl))) {
                return currentUrl.toStream()
            }
            visited += currentUrl.requestUrl()
            val result = probe(currentUrl) ?: return currentUrl.toStream()
            visited += result.url.requestUrl()
            val next = result.reference
            if (next == null || next.url.requestUrl() in visited) {
                return result.url.toStream(hls = result.hls)
            }
            current = next
        }
        return current.url.toStream()
    }

    private suspend fun probe(originalUrl: HttpUrl): ProbeResult.Media? =
        withTimeoutOrNull(PROBE_TIMEOUT_MS) {
            var url = originalUrl
            val visited = mutableSetOf<HttpUrl>()
            repeat(MAX_REDIRECTS + 1) {
                if (!visited.add(url.requestUrl())) return@withTimeoutOrNull null
                when (val result = fetch(url, originalUrl)) {
                    is ProbeResult.Media -> return@withTimeoutOrNull result
                    is ProbeResult.Redirect -> url = result.url
                    null -> return@withTimeoutOrNull null
                }
            }
            null
        }

    private suspend fun fetch(url: HttpUrl, originalUrl: HttpUrl): ProbeResult? =
        suspendCancellableCoroutine { continuation ->
            val request = Request.Builder()
                .url(url)
                .header("Range", "bytes=0-${MAX_BYTES - 1}")
                .build()
            val call = playlistClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resume(null)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use { readResponse(it, originalUrl) }
                    } catch (_: IOException) {
                        null
                    }
                    continuation.resume(result)
                }
            })
        }

    private fun readResponse(response: Response, originalUrl: HttpUrl): ProbeResult? {
        val url = response.request.url
        if (response.code in REDIRECT_CODES) {
            val target = response.header("Location")?.let { mediaUrl(it, url) }
            return target?.let { ProbeResult.Redirect(it) }
        }
        if (!response.isSuccessful) return null

        val mime = response.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
        val kind = responseKind(mime)
        if (isHls(url) || kind == ResponseKind.HLS) return ProbeResult.Media(url, hls = true)
        if (kind == ResponseKind.MEDIA) return ProbeResult.Media(url)

        val source = response.body?.source() ?: return ProbeResult.Media(url)
        return parsePlaylist(source, url, originalUrl, kind)
    }

    // Auch ein endungsloser Einstieg kann eine gewöhnliche Senderliste sein.
    // Eine Vorschau lässt die Audiobytes für den Player unangetastet.
    internal fun detectPlaylist(response: Response): ResolvedStream? {
        if (!response.isSuccessful) return null
        val url = response.request.url
        val type = response.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
        val kind = responseKind(type)
        if (kind == ResponseKind.HLS || isHls(url)) return url.toStream(hls = true)
        if (kind != ResponseKind.M3U && !response.peekBody(10).string().startsWith("#EXTM3U")) return null
        val source = response.body?.source()?.peek() ?: return null
        val result = parsePlaylist(source, url, url, ResponseKind.M3U)
        if (result.hls) return url.toStream(hls = true)
        return result.reference?.url?.takeUnless { it.requestUrl() == url.requestUrl() }?.toStream()
    }

    private fun parsePlaylist(
        source: BufferedSource, url: HttpUrl, originalUrl: HttpUrl, kind: ResponseKind,
    ): ProbeResult.Media {
        val body = readText(source) ?: return ProbeResult.Media(url)
        val lines = body.lineSequence().map { it.trim(::isPlaylistWhitespace) }.toList()
        if (lines.any { it.startsWith("#EXT-X-") }) return ProbeResult.Media(url, hls = true)
        val pathSuggestsM3u = kind == ResponseKind.TEXT &&
            (url.m3uPath() || originalUrl.m3uPath())
        val reference = firstReference(body, lines, url, kind == ResponseKind.M3U, pathSuggestsM3u)
        return ProbeResult.Media(url, reference = reference)
    }

    private fun readText(source: BufferedSource): String? {
        // Auch Server, die Range ignorieren, liefern höchstens den Kopf der Antwort.
        // Eine UTF-16-BOM vor XML erklärt die Nullbytes im ersten Tag.
        // Für alle anderen Antworten gilt weiterhin der frühe Binärabbruch.
        if (source.request(2)) {
            val bom = source.peek().readShort().toInt() and 0xffff
            if (bom == 0xfeff || bom == 0xfffe) {
                val charset = if (bom == 0xfeff) Charsets.UTF_16BE else Charsets.UTF_16LE
                source.skip(2)
                val available = (MAX_BYTES - 2).toLong()
                source.request(available)
                val bytes = source.readByteArray(minOf(available, source.buffer.size))
                val xml = String(bytes, charset).trimStart(::isPlaylistWhitespace)
                return xml.takeIf { it.startsWith('<') && it.none(::isBinaryControl) }
            }
        }
        val data = ByteArrayOutputStream(MAX_BYTES)
        while (data.size() < MAX_BYTES && !source.exhausted()) {
            val byte = source.readByte().toInt() and 0xff
            if (isBinaryControl(byte.toChar())) return null
            data.write(byte)
        }
        val bytes = data.toByteArray()
        val atLimit = bytes.size == MAX_BYTES
        val text = try {
            val decoded = CharBuffer.allocate(bytes.size)
            // Bei einem begrenzten Kopf kann das letzte UTF-8-Zeichen unvollständig sein.
            val result = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes), decoded, !atLimit)
            if (result.isError) result.throwException()
            String(decoded.array(), 0, decoded.position())
        } catch (_: CharacterCodingException) {
            bytes.toString(Charsets.ISO_8859_1)
        }
        // XML-Einträge werden durch Tags begrenzt. Bei Text-Playlists die abgeschnittene Zeile verwerfen.
        if (!atLimit || text.trimStart(::isPlaylistWhitespace).startsWith('<')) return text
        val lastLineEnd = maxOf(text.lastIndexOf('\n'), text.lastIndexOf('\r'))
        return text.substring(0, lastLineEnd + 1)
    }

    private fun firstReference(
        body: String,
        lines: List<String>,
        baseUrl: HttpUrl,
        m3u: Boolean,
        pathSuggestsM3u: Boolean,
    ): MediaReference? {
        val document = body.trim(::isPlaylistWhitespace)
        if (document.startsWith('<')) return xmlReference(document, baseUrl)
        if (lines.any { it.equals("[playlist]", ignoreCase = true) }) {
            return lines.firstNotNullOfOrNull { line ->
                val key = line.substringBefore('=', "").trim()
                if (!PLS_FILE_KEY.matches(key)) return@firstNotNullOfOrNull null
                mediaUrl(line.substringAfter('='), baseUrl)?.let(::MediaReference)
            }
        }

        val markedM3u = m3u || lines.any { it.equals("#EXTM3U", ignoreCase = true) }
        return lines.firstNotNullOfOrNull { line ->
            if (line.isEmpty() || line[0] == '#' || line[0] == '[' || line.any(Char::isWhitespace)) {
                null
            } else {
                val allowRelative = markedM3u || (pathSuggestsM3u && hasPathSyntax(line))
                mediaUrl(line, baseUrl.takeIf { allowRelative })?.let(::MediaReference)
            }
        }
    }

    private fun xmlReference(document: String, baseUrl: HttpUrl): MediaReference? {
        val handler = MediaXmlHandler(baseUrl)
        return try {
            val reader = SAXParserFactory.newInstance().apply {
                isNamespaceAware = true
            }.newSAXParser().xmlReader
            reader.setFeature("http://xml.org/sax/features/external-general-entities", false)
            reader.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler)
            reader.contentHandler = handler
            reader.entityResolver = handler
            reader.errorHandler = handler
            // Der Text ist bereits dekodiert. Eine alte XML-Encoding-Angabe darf ihn nicht umdeuten.
            val declarationEnd = if (document.startsWith("<?xml") && document.getOrNull(5)?.isWhitespace() == true) {
                document.indexOf("?>")
            } else {
                -1
            }
            val xml = if (declarationEnd >= 0) document.substring(declarationEnd + 2) else document
            reader.parse(InputSource(StringReader(xml)))
            null
        } catch (found: XmlReferenceFound) {
            found.reference
        } catch (_: ParserConfigurationException) {
            null
        } catch (_: SAXException) {
            null
        } catch (_: IOException) {
            null
        }
    }

    private class MediaXmlHandler(private val baseUrl: HttpUrl) : DefaultHandler2() {
        private var location: StringBuilder? = null

        override fun startDTD(name: String?, publicId: String?, systemId: String?) {
            // Auch interne Entitätsdefinitionen sind in Radio-Playlists unnötig.
            throw SAXException("Playlist DTD rejected")
        }

        override fun resolveEntity(
            name: String?,
            publicId: String?,
            baseURI: String?,
            systemId: String?,
        ): InputSource = throw SAXException("External playlist entity rejected")

        override fun resolveEntity(publicId: String?, systemId: String?): InputSource =
            throw SAXException("External playlist entity rejected")

        override fun startElement(uri: String, localName: String, qName: String, attrs: Attributes) {
            val name = localName.lowercase()
            when (name) {
                "location" -> location = StringBuilder()
                "ref", "entryref" -> {
                    val index = (0 until attrs.length).firstOrNull {
                        attrs.getLocalName(it).equals("href", ignoreCase = true)
                    }
                    val url = index?.let { mediaUrl(attrs.getValue(it), baseUrl) }
                    if (url != null) throw XmlReferenceFound(MediaReference(url, playlist = name == "entryref"))
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            location?.append(ch, start, length)
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            if (!localName.equals("location", ignoreCase = true)) return
            val url = location?.let { mediaUrl(it.toString(), baseUrl) }
            location = null
            if (url != null) throw XmlReferenceFound(MediaReference(url))
        }
    }

    // Nach dem ersten vollständigen Verweis braucht der XML-Kopf keine weiteren schließenden Tags.
    private class XmlReferenceFound(val reference: MediaReference) : SAXException()

    private sealed interface ProbeResult {
        data class Redirect(val url: HttpUrl) : ProbeResult
        data class Media(
            val url: HttpUrl,
            val hls: Boolean = false,
            val reference: MediaReference? = null,
        ) : ProbeResult
    }

    private data class MediaReference(val url: HttpUrl, val playlist: Boolean = false)

    private enum class ResponseKind { HLS, MEDIA, M3U, TEXT, OTHER }

    private companion object {
        const val MAX_BYTES = 65_536
        const val PROBE_TIMEOUT_MS = 8_000L
        const val MAX_PLAYLISTS = 4
        const val MAX_REDIRECTS = 5
        val REDIRECT_CODES = setOf(300, 301, 302, 303, 307, 308)
        val PLS_FILE_KEY = Regex("file[0-9]+", RegexOption.IGNORE_CASE)

        fun isBinaryControl(char: Char) = (char < ' ' && char !in "\t\n\r") || char.code == 127

        fun isPlaylistWhitespace(char: Char): Boolean = char.isWhitespace() || char == '\uFEFF'

        fun hasPathSyntax(value: String): Boolean =
            '/' in value || '?' in value || value.substringBefore('#').substringAfterLast('.', "").isNotEmpty()

        fun needsResolution(url: HttpUrl): Boolean {
            val path = "/" + url.pathSegments.joinToString("/").lowercase()
            return ".pls" in path || ".m3u" in path || ".asx" in path || ".xspf" in path ||
                "tune.ashx" in path || "/pls" in path || path.endsWith("-pls") || "-pls/" in path
        }

        fun isHls(url: HttpUrl): Boolean = url.pathSegments.any { it.endsWith(".m3u8", ignoreCase = true) }

        fun HttpUrl.m3uPath(): Boolean = pathSegments.last().endsWith(".m3u", ignoreCase = true)

        fun HttpUrl.requestUrl(): HttpUrl = newBuilder().fragment(null).build()

        fun HttpUrl.toStream(hls: Boolean = false): ResolvedStream = ResolvedStream(toString(), hls || isHls(this))

        fun responseKind(mime: String): ResponseKind = when (mime) {
            "application/vnd.apple.mpegurl" -> ResponseKind.HLS
            "application/ogg" -> ResponseKind.MEDIA
            "audio/x-mpegurl", "audio/mpegurl", "application/x-mpegurl", "application/mpegurl" -> ResponseKind.M3U
            "", "application/xml", "application/octet-stream", "binary/octet-stream" -> ResponseKind.TEXT
            "audio/x-scpls", "audio/scpls", "audio/x-ms-asf", "audio/x-ms-wax",
            "video/x-ms-asf", "video/x-ms-wvx" -> ResponseKind.OTHER
            else -> when {
                mime.startsWith("text/") -> ResponseKind.TEXT
                mime.startsWith("audio/") || mime.startsWith("video/") || mime.startsWith("image/") ->
                    ResponseKind.MEDIA
                else -> ResponseKind.OTHER
            }
        }
    }
}

private val URL_SCHEME = Regex("^[a-z][a-z0-9+.-]*:", RegexOption.IGNORE_CASE)
private val ABSOLUTE_HTTP = Regex("^https?://[^/?#]", RegexOption.IGNORE_CASE)

internal fun isStreamUrl(raw: String): Boolean = mediaUrl(raw) != null

private fun mediaUrl(raw: String, baseUrl: HttpUrl? = null): HttpUrl? {
    val value = raw.trim()
    if (value.isEmpty() || value.startsWith("///") || value.any { it.isISOControl() || it == '\\' }) {
        return null
    }
    val absolute = ABSOLUTE_HTTP.containsMatchIn(value)
    val authority = when {
        absolute -> value.substringAfter("://")
        value.startsWith("//") -> value.substring(2)
        else -> ""
    }.takeWhile { it !in "/?#" }
    if ('@' in authority) return null

    val url = when {
        absolute -> value.toHttpUrlOrNull()
        URL_SCHEME.containsMatchIn(value) -> null
        else -> baseUrl?.resolve(value)
    }
    return url?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
}
