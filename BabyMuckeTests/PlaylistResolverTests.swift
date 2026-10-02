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
    }

}

private final class PlaylistResponseProtocol: URLProtocol {
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let response = HTTPURLResponse(url: URL(string: "https://cdn.example/radio/lists/current.m3u")!,
                                       statusCode: 200, httpVersion: nil, headerFields: nil)!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data("#EXTM3U\n../live.mp3".utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}
