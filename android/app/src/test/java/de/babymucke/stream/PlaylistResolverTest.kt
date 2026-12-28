package de.babymucke.stream

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PlaylistResolverTest {
    @get:Rule val server = MockWebServer()
    private val resolver = PlaylistResolver(OkHttpClient())

    @Test
    fun directUrlsAndHlsPathsDoNotRequireAPlaylistRequest() = runBlocking {
        val direct = server.url("/media/live.aac?ref=playlist.pls#file.m3u").toString()
        val hls = server.url("/media/live.M3U8?token=1").toString()
        assertEquals(ResolvedStream(direct, hls = false), resolver.resolve(direct))
        assertEquals(ResolvedStream(hls, hls = true), resolver.resolve(hls))
        for (invalid in listOf("file:///private/radio", "/radio", "https:/radio", "https://@host/radio")) {
            assertTrue(runCatching { resolver.resolve(invalid) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun streamUrlValidationRejectsUserInfoAndAllowsAtInPathQueryAndFragment() {
        assertTrue(isStreamUrl(" https://example.test/@radio?ref=a@b#@live "))
        for (authority in listOf("@host", ":@host", "user@host", "user:secret@host")) {
            assertFalse(isStreamUrl("https://$authority/live"))
        }
    }

    @Test
    fun plsAndM3uUseTheFirstUsableMediaReference() = runBlocking {
        server.enqueue(playlist("audio/scpls; charset=UTF-8", """
            [playlist]
            File1=file:///private/radio
            File2=../live.aac
            File3=../other.aac
        """.trimIndent()))
        assertEquals(stream("/live.aac"), resolver.resolve(url("/radio/tunein-aac-hd-pls?id=1")))
        assertEquals("bytes=0-65535", server.takeRequest().getHeader("Range"))

        server.enqueue(playlist("application/octet-stream", "#EXTM3U\n#EXTINF:-1,Radio\n../live.mp3"))
        assertEquals(stream("/live.mp3"), resolver.resolve(url("/radio/list.m3u")))

        server.enqueue(playlist("application/x-mpegurl", "listen"))
        assertEquals(stream("/radio/listen"), resolver.resolve(url("/radio/list.m3u")))
    }

    @Test
    fun extensionlessPlaylistPreviewPreservesBytesAndDistinguishesHls() {
        val client = OkHttpClient()
        val request = Request.Builder().url(server.url("/radio/listen")).build()
        for ((body, expected) in listOf(
            "#EXTM3U\n#EXTINF:-1,Radio\n../live.mp3" to stream("/live.mp3"),
            "#EXTM3U\n#EXT-X-TARGETDURATION:5\npart.ts" to ResolvedStream(url("/radio/listen"), true),
            "#EXTM3U\nlisten" to null,
        )) {
            server.enqueue(playlist("audio/x-mpegurl", body))
            client.newCall(request).execute().use { response ->
                assertEquals(expected, resolver.detectPlaylist(response))
                assertEquals(body, response.body!!.string())
            }
        }
    }

    @Test
    fun plainRelativeM3uWithGenericMimeUsesTheDocumentPath() = runBlocking {
        server.enqueue(playlist("application/octet-stream", "../live.mp3"))
        assertEquals(stream("/live.mp3"), resolver.resolve(url("/radio/list.m3u")))
        server.enqueue(playlist("binary/octet-stream", "OK"))
        assertEquals(stream("/status.m3u"), resolver.resolve(url("/status.m3u")))
    }

    @Test
    fun bomMarkedUtf16XmlResolvesInEitherByteOrder() = runBlocking {
        for (encoding in listOf(Charsets.UTF_16LE, Charsets.UTF_16BE)) {
            val xml = "\uFEFF<ASX><ENTRY><REF HREF='live.mp3'/></ENTRY></ASX>"
            server.enqueue(MockResponse().setHeader("Content-Type", "audio/x-ms-asf")
                .setBody(Buffer().writeString(xml, encoding)))
            assertEquals(stream("/radio/live.mp3"), resolver.resolve(url("/radio/outer.asx")))
        }
    }

    @Test
    fun plsAcceptsOnlyNumberedFileKeys() = runBlocking {
        server.enqueue(playlist("audio/scpls", """
            [playlist]
            Filename=/wrong-name
            File=/wrong-unnumbered
            File2Backup=/wrong-backup
            fIlE3 = /live.aac?token=a=b
        """.trimIndent()))
        assertEquals(stream("/live.aac?token=a=b"), resolver.resolve(url("/list.pls")))
    }

    @Test
    fun relativeReferencesUseTheFinalUrlAndDoNotInterpretStatusWords() = runBlocking {
        server.enqueue(redirect("/radio/lists/current.m3u"))
        server.enqueue(playlist("text/plain", "OK\n../listen?sid=1"))
        assertEquals(stream("/radio/listen?sid=1"), resolver.resolve(url("/start.m3u")))
        assertEquals("/start.m3u", server.takeRequest().path)
        assertEquals("/radio/lists/current.m3u", server.takeRequest().path)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun asxEntryrefForcesResolutionOfAnExtensionlessPlaylist() = runBlocking {
        server.enqueue(playlist("video/x-ms-wvx", "<ASX><ENTRYREF HREF='inner'/></ASX>"))
        server.enqueue(playlist("audio/x-ms-asf", """
            <ASX><ENTRY><REF HREF='live.mp3?sid=1&amp;token=2'/></ENTRY></ASX>
        """.trimIndent()))
        assertEquals(stream("/radio/live.mp3?sid=1&token=2"), resolver.resolve(url("/radio/outer.asx")))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun xspfAcceptsNamespacesCdataAndLegacyXmlEncoding() = runBlocking {
        val xml = """
            <?xml version='1.0' encoding='ISO-8859-1'?>
            <p:playlist xmlns:p='http://xspf.org/ns/0/'><p:trackList><p:track>
            <p:location><![CDATA[../été?sid=1]]>&#38;token=2</p:location>
            </p:track></p:trackList></p:playlist>
        """.trimIndent()
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/xml")
                .setBody(Buffer().writeString(xml, Charsets.ISO_8859_1)),
        )
        assertEquals(stream("/%C3%A9t%C3%A9?sid=1&token=2"), resolver.resolve(url("/radio/list.xspf")))
    }

    @Test
    fun resolvesTheFirstXmlReferenceWithinAnOversizedPlaylist() = runBlocking {
        val filler = "日".repeat(30_000)
        val xspf = "<playlist><trackList><track><location>été.aac</location></track>" +
            "<track><title>$filler</title></track></trackList></playlist>"
        val asx = "<ASX><ENTRY><REF HREF='live.mp3'/><TITLE>$filler</TITLE></ENTRY></ASX>"

        server.enqueue(playlist("application/xml", xspf))
        server.enqueue(playlist("audio/x-ms-asf", asx))
        assertEquals(stream("/radio/%C3%A9t%C3%A9.aac"), resolver.resolve(url("/radio/list.xspf")))
        assertEquals(stream("/radio/live.mp3"), resolver.resolve(url("/radio/list.asx")))
    }

    @Test
    fun xmlRejectsDtdWithoutRequestingAnExternalEntity() = runBlocking {
        server.enqueue(playlist("application/xml", """
            <!DOCTYPE asx SYSTEM '${url("/external.dtd")}'>
            <asx><ref href='/live'/></asx>
        """.trimIndent()))
        assertEquals(stream("/radio.asx"), resolver.resolve(url("/radio.asx")))
        assertEquals(1, server.requestCount)

        server.enqueue(playlist("application/xml", """
            <!DOCTYPE playlist [<!ENTITY stream '/live'>]>
            <playlist><location>&stream;</location></playlist>
        """.trimIndent()))
        assertEquals(stream("/radio.xspf"), resolver.resolve(url("/radio.xspf")))
    }

    @Test
    fun hlsMimeAndTagsPreserveTheManifestUrl() = runBlocking {
        server.enqueue(redirect("/live"))
        server.enqueue(playlist("application/vnd.apple.mpegurl", "#EXTM3U\nsegment.ts"))
        assertEquals(ResolvedStream(url("/live"), hls = true), resolver.resolve(url("/start.m3u")))

        server.enqueue(playlist("application/x-mpegurl", "#EXTM3U\n#EXT-X-TARGETDURATION:10\nsegment.ts"))
        assertEquals(ResolvedStream(url("/hls.m3u"), hls = true), resolver.resolve(url("/hls.m3u")))
    }

    @Test
    fun binaryMediaAndErrorResponsesFallBackToTheStreamUrl() = runBlocking {
        server.enqueue(redirect("/actual-ogg"))
        server.enqueue(playlist("application/ogg", "not-a-playlist"))
        assertEquals(stream("/actual-ogg"), resolver.resolve(url("/alias.m3u")))

        server.enqueue(redirect("/binary"))
        server.enqueue(playlist("text/plain", "OggS\u0000\u0002"))
        assertEquals(stream("/binary"), resolver.resolve(url("/alias.m3u")))

        server.enqueue(playlist("text/plain", url("/unexpected")).setResponseCode(503))
        assertEquals(stream("/unavailable.m3u"), resolver.resolve(url("/unavailable.m3u")))

        server.enqueue(playlist("text/plain", "OK"))
        assertEquals(stream("/status.m3u"), resolver.resolve(url("/status.m3u")))
    }

    @Test
    fun redirectsRejectUnsupportedSchemesCredentialsAndCycles() = runBlocking {
        server.enqueue(redirect("file:///private/radio"))
        assertEquals(stream("/bad.m3u"), resolver.resolve(url("/bad.m3u")))

        server.enqueue(redirect(url("/credentials").replace("://", "://user:password@")))
        assertEquals(stream("/bad.m3u"), resolver.resolve(url("/bad.m3u")))

        server.enqueue(redirect(url("/empty-credentials").replace("http://", "//@")))
        assertEquals(stream("/bad.m3u"), resolver.resolve(url("/bad.m3u")))

        server.enqueue(redirect("/second.m3u"))
        server.enqueue(redirect("/first.m3u#same-server-request"))
        assertEquals(stream("/first.m3u"), resolver.resolve(url("/first.m3u")))
        assertEquals(5, server.requestCount)
    }

    @Test
    fun recursivePlaylistsStopAtCyclesAndHaveADepthLimit() = runBlocking {
        server.enqueue(playlist("text/plain", "#EXTM3U\nsecond.m3u"))
        server.enqueue(playlist("text/plain", "#EXTM3U\nfirst.m3u"))
        assertEquals(stream("/second.m3u"), resolver.resolve(url("/first.m3u")))
        assertEquals(2, server.requestCount)

        for (index in 1..4) {
            server.enqueue(playlist("text/plain", "#EXTM3U\n${index + 1}.m3u"))
        }
        assertEquals(stream("/5.m3u"), resolver.resolve(url("/1.m3u")))
        assertEquals(6, server.requestCount)
    }

    @Test
    fun stopsAtTheByteLimitEvenIfServerIgnoresRange() = runBlocking {
        val prefix = "#EXTM3U\n#" + "x".repeat(65_500) + "\n"
        val longReference = "https://example.test/actual-audio"
        server.enqueue(playlist("text/plain", "$prefix$longReference"))
        assertEquals(stream("/oversized.m3u"), resolver.resolve(url("/oversized.m3u")))
        assertEquals("bytes=0-65535", server.takeRequest().getHeader("Range"))
    }

    @Test
    fun cancellationClosesTheCallWhileAnOpenBodyIsBeingRead() = runBlocking {
        val bodyStarted = CountDownLatch(1)
        val callCanceled = CountDownLatch(1)
        val client = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun responseBodyStart(call: Call) {
                bodyStarted.countDown()
            }

            override fun canceled(call: Call) {
                callCanceled.countDown()
            }
        }).build()
        server.enqueue(playlist("text/plain", "#EXTM3U\n#${"x".repeat(4096)}").throttleBody(32, 1, TimeUnit.SECONDS))
        var result: ResolvedStream? = null
        val job = launch { result = PlaylistResolver(client).resolve(url("/slow.m3u")) }
        withContext(Dispatchers.IO) { assertTrue(bodyStarted.await(5, TimeUnit.SECONDS)) }
        withTimeout(2_000) { job.cancelAndJoin() }
        assertTrue(callCanceled.await(2, TimeUnit.SECONDS))
        assertNull(result)
    }

    private fun url(path: String): String = server.url(path).toString()

    private fun stream(path: String): ResolvedStream = ResolvedStream(url(path), hls = false)

    private fun playlist(mime: String, body: String): MockResponse =
        MockResponse().setHeader("Content-Type", mime).setBody(body)

    private fun redirect(target: String): MockResponse =
        MockResponse().setResponseCode(302).setHeader("Location", target)
}
