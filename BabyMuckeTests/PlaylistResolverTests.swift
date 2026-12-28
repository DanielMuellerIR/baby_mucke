import XCTest
@testable import BabyMucke

// Testet die reinen Parse-/Heuristik-Anteile des Playlist-Resolvers
// (needsResolution, firstMediaURL). Die netzgebundenen Teile
// (resolve, fetchHead) nutzen für Redirect-Basis-Tests ein lokales URLProtocol.
final class PlaylistResolverTests: XCTestCase {

    // MARK: - needsResolution

    func testNeedsResolutionForPlaylistContainers() {
        XCTAssertTrue(PlaylistResolver.needsResolution(URL(string: "http://x/y.pls")!))
        XCTAssertTrue(PlaylistResolver.needsResolution(URL(string: "http://x/list.m3u")!))
        XCTAssertTrue(PlaylistResolver.needsResolution(URL(string: "http://x/list.asx")!))
        XCTAssertTrue(PlaylistResolver.needsResolution(URL(string: "http://x/list.xspf")!))
        XCTAssertTrue(PlaylistResolver.needsResolution(URL(string: "http://opml.radiotime.com/Tune.ashx?id=1")!))
    }

    // Regressions-Guard: TuneIn-Endpunkt mit Endung "-pls" (gebuendelter
    // Sender HardBase.FM) muss als aufzuloesende Playlist erkannt werden —
    // auch mit angehaengtem Query (der Pfad endet dann weiterhin auf "-pls").
    func testNeedsResolutionForDashPlsEndpoint() {
        XCTAssertTrue(PlaylistResolver.needsResolution(URL(string: "http://listen.hardbase.fm/tunein-aac-hd-pls")!))
        XCTAssertTrue(PlaylistResolver.needsResolution(URL(string: "http://listen.hardbase.fm/tunein-aac-hd-pls?ref=app")!))
    }

    // Regressions-Guard: Playlist-Endung im Pfad bleibt auch dann erkannt,
    // wenn die URL zusaetzlich einen Query-Teil hat (Shoutcast-Muster).
    func testNeedsResolutionForPlaylistPathWithQuery() {
        XCTAssertTrue(PlaylistResolver.needsResolution(URL(string: "http://host:8000/listen.pls?sid=1")!))
    }

    // Regressions-Guard (Review-Fund F7): Playlist-Endungen zaehlen nur im
    // URL-Pfad. Eine direkte Stream-URL, bei der ".pls"/".m3u"/".asx" nur im
    // Query oder Fragment auftaucht, ist KEINE Playlist und darf keinen
    // unnoetigen Aufloesungs-Request ausloesen.
    func testNoResolutionForPlaylistMarkersInQueryOrFragment() {
        XCTAssertFalse(PlaylistResolver.needsResolution(URL(string: "https://x.com/stream.mp3?file=.pls")!))
        XCTAssertFalse(PlaylistResolver.needsResolution(URL(string: "https://x.com/stream.aac?playlist=.m3u")!))
        XCTAssertFalse(PlaylistResolver.needsResolution(URL(string: "https://x.com/stream.mp3#.asx")!))
    }

    func testNoResolutionForDirectStreamsAndHLS() {
        XCTAssertFalse(PlaylistResolver.needsResolution(URL(string: "https://x/stream.mp3")!))
        XCTAssertFalse(PlaylistResolver.needsResolution(URL(string: "https://x/stream.aac")!))
        // .m3u8 ist HLS und wird absichtlich NICHT als Playlist-Container behandelt.
        XCTAssertFalse(PlaylistResolver.needsResolution(URL(string: "https://x/master.m3u8")!))
        // "-pls" mitten im Host (nicht an einer Pfad-Grenze) ist KEINE Playlist.
        XCTAssertFalse(PlaylistResolver.needsResolution(URL(string: "https://my-pls-cdn.example/stream.mp3")!))
    }

    // MARK: - firstMediaURL

    func testFirstMediaURLFromPLS() {
        let body = "[playlist]\nNumberOfEntries=1\nFile1=http://stream.example/aac\nTitle1=Test\n"
        XCTAssertEqual(PlaylistResolver.firstMediaURL(in: body)?.absoluteString, "http://stream.example/aac")
    }

    func testFirstMediaURLFromM3U() {
        let body = "#EXTM3U\n#EXTINF:-1,Test\nhttp://stream.example/mp3\n"
        XCTAssertEqual(PlaylistResolver.firstMediaURL(in: body)?.absoluteString, "http://stream.example/mp3")
    }

    func testFirstMediaURLFromASXDoubleQuote() {
        let body = "<asx version=\"3.0\"><entry><ref href=\"http://a.example/stream\"/></entry></asx>"
        XCTAssertEqual(PlaylistResolver.firstMediaURL(in: body)?.absoluteString, "http://a.example/stream")
    }

    // Regressions-Guard: ASX mit href in EINFACHEN Anfuehrungszeichen.
    func testFirstMediaURLFromASXSingleQuote() {
        let body = "<asx version='3.0'><entry><ref href='http://b.example/stream'/></entry></asx>"
        XCTAssertEqual(PlaylistResolver.firstMediaURL(in: body)?.absoluteString, "http://b.example/stream")
    }

    func testFirstMediaURLFromXSPFLocation() {
        let body = "<playlist><trackList><track><location>http://c.example/stream</location></track></trackList></playlist>"
        XCTAssertEqual(PlaylistResolver.firstMediaURL(in: body)?.absoluteString, "http://c.example/stream")
    }

    func testFirstMediaURLNilForNoURL() {
        XCTAssertNil(PlaylistResolver.firstMediaURL(in: "kein link hier\nnur text"))
    }

    func testXMLPlaylistDecodesQueryEntities() {
        let expected = "https://stream.example/live?token=abc&sid=1"
        let xspf = "<playlist><trackList><track><location>https://stream.example/live?token=abc&amp;sid=1</location></track></trackList></playlist>"
        let asx = "<asx><entry><ref href='https://stream.example/live?token=abc&amp;sid=1'/></entry></asx>"
        XCTAssertEqual(PlaylistResolver.firstMediaURL(in: xspf)?.absoluteString, expected)
        XCTAssertEqual(PlaylistResolver.firstMediaURL(in: asx)?.absoluteString, expected)
    }

    func testRelativePlaylistEntriesUseDocumentURL() {
        let base = URL(string: "https://cdn.example/radio/lists/current.m3u")!
        for body in ["#EXTM3U\n../live.mp3", "[playlist]\nNumberOfEntries=1\nFile1=../live.mp3",
                     "<playlist><trackList><track><location>../live.mp3</location></track></trackList></playlist>",
                     "<asx><entry><ref href='../live.mp3'/></entry></asx>"] {
            XCTAssertEqual(PlaylistResolver.firstMediaURL(in: body, baseURL: base)?.absoluteString,
                           "https://cdn.example/radio/live.mp3")
        }
    }

    func testXMLPlaylistHandlesNumericEntitiesAndCDATA() {
        let xml = "<playlist xmlns='http://xspf.org/ns/0/'><trackList><track><location><![CDATA[https://stream.example/live?a=1]]>&#38;b=2</location></track></trackList></playlist>"
        XCTAssertEqual(PlaylistResolver.firstMediaURL(in: xml)?.absoluteString, "https://stream.example/live?a=1&b=2")
    }

    func testPlaylistRejectsNonHTTPMediaSchemes() {
        let base = URL(string: "https://example.com/list.m3u")!
        for body in ["file:///private/music.mp3", "[playlist]\nFile1=ftp://example.com/live",
                     "<asx><ref href='httpsomething://example.com/live'/></asx>"] {
            XCTAssertNil(PlaylistResolver.firstMediaURL(in: body, baseURL: base))
        }
    }

    func testXMLPlaylistHandlesBOMAndDecodedLegacyEncoding() {
        let xml = "\u{FEFF}<?xml version='1.0' encoding='ISO-8859-1'?>\n<playlist><trackList><track><location>https://stream.example/été</location></track></trackList></playlist>"
        XCTAssertEqual(PlaylistResolver.firstMediaURL(in: xml)?.absoluteString,
                       "https://stream.example/%C3%A9t%C3%A9")
    }

    func testResolverUsesFinalResponseURLAsRelativeBase() async {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [PlaylistResponseProtocol.self]
        let session = URLSession(configuration: configuration)
        defer { session.invalidateAndCancel() }
        let resolved = await PlaylistResolver.resolve("https://origin.example/start.m3u", session: session)
        XCTAssertEqual(resolved?.absoluteString, "https://cdn.example/radio/live.mp3")
        let classic = await PlaylistResolver.resolve("https://origin.example/classic.m3u", session: session)
        XCTAssertEqual(classic?.absoluteString, "https://origin.example/live.mp3")
        let query = await PlaylistResolver.resolve("https://origin.example/query.m3u", session: session)
        XCTAssertEqual(query?.absoluteString, "https://cdn.example/radio/listen?sid=1")
    }

    func testResolverPreservesHLSAndRejectsNonPlaylistResponses() async {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [PlaylistResponseProtocol.self]
        let session = URLSession(configuration: config)
        defer { session.invalidateAndCancel() }
        for path in ["hls.m3u", "mime.m3u", "error.m3u", "missing.m3u", "message.m3u", "archive.m3u/live.wav"] {
            let raw = "https://origin.example/" + path
            let result = await PlaylistResolver.resolve(raw, session: session)
            XCTAssertEqual(result?.absoluteString, raw, path)
        }
    }

    func testResolverKeepsRedirectedMediaURLAndRejectsControlBytesAndStatusWords() async {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [PlaylistResponseProtocol.self]
        let session = URLSession(configuration: config)
        defer { session.invalidateAndCancel() }
        for path in ["ogg", "octet", "video", "binary", "status"] {
            let result = await PlaylistResolver.resolve("https://origin.example/\(path).m3u", session: session)
            XCTAssertEqual(result?.absoluteString, "https://cdn.example/\(path)", path)
        }
        let base = URL(string: "https://origin.example/list.m3u")
        XCTAssertNil(PlaylistResolver.firstMediaURL(in: "#EXTM3U\ninvalid\u{02}path.mp3", baseURL: base))
    }

    func testResolverFollowsASXEntryReference() async {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [PlaylistResponseProtocol.self]
        let session = URLSession(configuration: config)
        defer { session.invalidateAndCancel() }
        let result = await PlaylistResolver.resolve("https://origin.example/outer.asx", session: session)
        XCTAssertEqual(result?.absoluteString, "https://origin.example/live.mp3")
    }

    func testResolverParsesOctetStreamAndAlternativePlaylistMIMETypes() async {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [PlaylistResponseProtocol.self]
        let session = URLSession(configuration: config)
        defer { session.invalidateAndCancel() }

        let cases: [(String, String)] = [
            ("https://origin.example/relative.m3u", "https://origin.example/live.mp3"),
            ("https://origin.example/utf16.asx", "https://origin.example/live.mp3"),
            ("https://origin.example/octet-pls.pls", "https://stream.example/octet.aac"),
            ("https://origin.example/binary-m3u.m3u", "https://cdn.example/radio/octet.mp3"),
            ("https://origin.example/octet-binary.pls", "https://cdn.example/stream"),
            ("https://origin.example/scpls.pls", "https://stream.example/scpls.aac"),
            ("https://origin.example/asf-audio.asx", "https://stream.example/asf-audio.mp3"),
            ("https://origin.example/wax.asx", "https://stream.example/wax.mp3"),
            ("https://origin.example/wvx.asx", "https://stream.example/wvx.mp3"),
        ]
        for (input, expected) in cases {
            let result = await PlaylistResolver.resolve(input, session: session)
            XCTAssertEqual(result?.absoluteString, expected, input)
        }
    }

}

private final class PlaylistResponseProtocol: URLProtocol {
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let path = request.url!.path
        let body: String
        var mime = "text/plain"
        var status = 200
        var finalURL = request.url!
        switch path {
        case "/mime.m3u": body = "#EXTM3U\n100.ts"; mime = "application/vnd.apple.mpegurl"
        case "/hls.m3u": body = "#EXTM3U\n#EXT-X-TARGETDURATION:10\n100.ts\n101.ts"
        case "/classic.m3u": body = "#EXTM3U\n#EXTINF:-1,Radio\nlive.mp3"; mime = "application/x-mpegurl"
        case "/query.m3u":
            body = "listen?sid=1"
            finalURL = URL(string: "https://cdn.example/radio/radio.m3u")!
        case "/outer.asx": body = "<ASX><ENTRYREF HREF='inner'/></ASX>"
        case "/inner": body = "<ASX><ENTRY><REF HREF='live.mp3'/></ENTRY></ASX>"
        case "/error.m3u": body = "https://wrong.example/live.mp3"; status = 503
        case "/missing.m3u": body = "temporarily-unavailable.mp3"; status = 404
        case "/message.m3u": body = "Service unavailable"
        case "/archive.m3u/live.wav": body = "RIFFbinarydata"; mime = "audio/wav"
        case "/ogg.m3u", "/octet.m3u", "/video.m3u", "/binary.m3u", "/status.m3u":
            let name = request.url!.deletingPathExtension().lastPathComponent
            finalURL = URL(string: "https://cdn.example/\(name)")!
            mime = ["ogg": "application/ogg", "octet": "application/octet-stream", "video": "video/mp4"][name] ?? "text/plain"
            body = name == "status" ? "OK" : (name == "binary" ? "OggS\u{00}\u{02}header" : "plain-looking-media")
        case "/relative.m3u":
            body = "../live.mp3"
            mime = "application/octet-stream"
        case "/utf16.asx":
            body = "<ASX><ENTRY><REF HREF='live.mp3'/></ENTRY></ASX>"
            mime = "audio/x-ms-asf"
        case "/octet-pls.pls":
            body = "[playlist]\nNumberOfEntries=1\nFile1=https://stream.example/octet.aac\n"
            mime = "application/octet-stream"
        case "/binary-m3u.m3u":
            body = "#EXTM3U\n../octet.mp3"
            finalURL = URL(string: "https://cdn.example/radio/lists/stream.m3u")!
            mime = "binary/octet-stream"
        case "/octet-binary.pls":
            body = "OggS\u{00}\u{02}header"
            finalURL = URL(string: "https://cdn.example/stream")!
            mime = "application/octet-stream"
        case "/scpls.pls":
            body = "[playlist]\nNumberOfEntries=1\nFile1=https://stream.example/scpls.aac\n"
            mime = "audio/scpls"
        case "/asf-audio.asx", "/wax.asx", "/wvx.asx":
            let name = request.url!.deletingPathExtension().lastPathComponent
            body = "<ASX><ENTRY><REF HREF='https://stream.example/\(name).mp3'/></ENTRY></ASX>"
            mime = ["asf-audio": "audio/x-ms-asf", "wax": "audio/x-ms-wax", "wvx": "video/x-ms-wvx"][name]!
        default:
            body = "../live.mp3"
            finalURL = URL(string: "https://cdn.example/radio/lists/current.m3u")!
        }
        let response = HTTPURLResponse(url: finalURL, statusCode: status, httpVersion: nil,
                                       headerFields: ["Content-Type": mime])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: path == "/utf16.asx" ? body.data(using: .utf16)! : Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}
