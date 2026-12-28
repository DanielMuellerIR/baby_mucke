import Foundation

// Loest Playlist-URLs (.pls/.m3u/.asx/.xspf, radiotime Tune.ashx) zur
// eigentlichen Stream-URL auf. AVPlayer braucht normalerweise die rohe
// MP3/AAC/HLS-Adresse und kann viele klassische Radio-Playlistcontainer nicht
// direkt als Sender abspielen.
enum PlaylistResolver {
    private struct MediaReference {
        let url: URL
        var playlist = false
    }

    private enum ResponseKind: Equatable {
        case passthrough, m3u, text, other

        init(mime: String) {
            switch mime {
            case "application/vnd.apple.mpegurl", "application/ogg":
                self = .passthrough
            case "audio/x-mpegurl", "audio/mpegurl", "application/x-mpegurl", "application/mpegurl":
                self = .m3u
            case "", "application/xml", "application/octet-stream", "binary/octet-stream":
                self = .text
            // Gängige PLS-/ASX-Varianten aus dem audio/*-/video/*-Durchreichzweig ausnehmen.
            case "audio/x-scpls", "audio/scpls", "audio/x-ms-asf", "audio/x-ms-wax",
                 "video/x-ms-asf", "video/x-ms-wvx":
                self = .other
            default:
                if mime.hasPrefix("text/") {
                    self = .text
                } else if ["audio/", "video/", "image/"].contains(where: mime.hasPrefix) {
                    self = .passthrough
                } else {
                    self = .other
                }
            }
        }
    }

    static func resolve(_ raw: String, depth: Int = 0, session: URLSession = .shared) async -> URL? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: trimmed) else { return nil }
        return await resolve(MediaReference(url: url), depth: depth, session: session)
    }

    private static func resolve(_ reference: MediaReference, depth: Int, session: URLSession) async -> URL {
        let url = reference.url
        guard depth <= 3, reference.playlist || needsResolution(url) else { return url }
        guard let head = await fetchHead(url, session: session) else { return url }
        guard let text = head.text else { return head.url }
        let pathSuggestsM3U = head.kind == .text && [head.url, url].contains { $0.pathExtension.lowercased() == "m3u" }
        guard let inner = firstReference(in: text, baseURL: head.url, m3u: head.kind == .m3u,
                                         pathSuggestsM3U: pathSuggestsM3U),
              inner.url != url, inner.url != head.url else { return head.url }
        return await resolve(inner, depth: depth + 1, session: session)
    }

    static func needsResolution(_ url: URL) -> Bool {
        // Nur den URL-Pfad pruefen, nicht Query oder Fragment: eine direkte
        // Stream-URL wie "https://x.com/stream.mp3?file=.pls" ist keine
        // Playlist, nur weil ".pls" in einem Query-Parameter auftaucht.
        // Nebeneffekt: Ein "-pls?"-Sonderfall ist nicht mehr noetig, weil der
        // Pfad nie ein "?" enthaelt — ein Query direkt nach "-pls" landet im
        // hasSuffix-Fall.
        let s = url.path.lowercased()
        if s.contains(".m3u8") { return false }
        // "-pls" am Ende eines Pfadsegments faengt TuneIn-Endpunkte wie
        // ".../tunein-aac-hd-pls" ab, die eine PLS-Playlist liefern, aber weder auf
        // ".pls" noch "/pls" enden. Bewusst grenzgebunden, damit eine direkte
        // Stream-URL wie "https://x.example/my-pls-stream.mp3" nicht faelschlich
        // als Playlist behandelt wird.
        return s.contains(".pls") || s.contains(".m3u") || s.contains(".asx")
            || s.contains(".xspf") || s.contains("tune.ashx") || s.contains("/pls")
            || s.hasSuffix("-pls") || s.contains("-pls/")
    }

    // Nur den Kopf der Datei laden: Falls die Heuristik irrt und die URL schon
    // ein Audiostream ist, ziehen wir nicht versehentlich beliebig viele Bytes.
    private static func fetchHead(_ url: URL, session: URLSession) async -> (text: String?, url: URL, kind: ResponseKind)? {
        var req = URLRequest(url: url)
        req.setValue("bytes=0-65535", forHTTPHeaderField: "Range")
        req.setValue("BabyMucke/\(AppInfo.version)", forHTTPHeaderField: "User-Agent")
        req.timeoutInterval = 8
        do {
            let (bytes, response) = try await session.bytes(for: req)
            defer { bytes.task.cancel() }
            guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else { return nil }
            let kind = ResponseKind(mime: http.mimeType?.lowercased() ?? "")
            let finalURL = http.url ?? url
            if kind == .passthrough { return (nil, finalURL, kind) }
            var data = Data()
            data.reserveCapacity(65536)
            var utf16 = false
            for try await byte in bytes {
                data.append(byte)
                if data.count == 2 {
                    utf16 = data.elementsEqual([0xff, 0xfe]) || data.elementsEqual([0xfe, 0xff])
                }
                // Bei UTF-16 gehören Nullbytes bereits zum ersten XML-Tag.
                if !utf16 && ((byte < 32 && ![9, 10, 13].contains(byte)) || byte == 127) {
                    return (nil, finalURL, kind)
                }
                if data.count >= 65536 { break }
            }
            if utf16 {
                guard let xml = String(data: data, encoding: .utf16),
                      xml.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("<"),
                      !xml.unicodeScalars.contains(where: {
                          ($0.value < 32 && ![9, 10, 13].contains($0.value)) || $0.value == 127
                      }) else { return (nil, finalURL, kind) }
                return (xml, finalURL, kind)
            }
            let text = String(data: data, encoding: .utf8) ?? String(data: data, encoding: .isoLatin1)
            return (text, finalURL, kind)
        } catch {
            return nil
        }
    }

    private static func isHLS(_ text: String) -> Bool {
        text.split(whereSeparator: \.isNewline).contains { $0.trimmingCharacters(in: .whitespaces).hasPrefix("#EXT-X-") }
    }

    static func firstMediaURL(in text: String, baseURL: URL? = nil) -> URL? {
        firstReference(in: text, baseURL: baseURL)?.url
    }

    private static func firstReference(in text: String, baseURL: URL?, m3u: Bool = false,
                                       pathSuggestsM3U: Bool = false) -> MediaReference? {
        guard !isHLS(text) else { return nil }
        var body = text.trimmingCharacters(in: .whitespacesAndNewlines.union(CharacterSet(charactersIn: "\u{FEFF}")))
        // Der String ist bereits dekodiert; eine alte Encoding-Angabe passt nicht
        // mehr zu den UTF-8-Bytes, die wir XMLParser übergeben.
        if body.hasPrefix("<?xml"), let end = body.range(of: "?>") {
            body.removeSubrange(body.startIndex..<end.upperBound)
            body = body.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        if body.hasPrefix("<") {
            let delegate = MediaXMLDelegate(baseURL: baseURL)
            let parser = XMLParser(data: Data(body.utf8))
            parser.shouldProcessNamespaces = true
            parser.shouldResolveExternalEntities = false
            parser.delegate = delegate
            _ = parser.parse()
            return delegate.reference
        }

        let lines = body.split(whereSeparator: \.isNewline)
        let isPLS = lines.contains { $0.trimmingCharacters(in: .whitespaces).lowercased() == "[playlist]" }
        for line in lines {
            let value = line.trimmingCharacters(in: .whitespaces)
            if isPLS, value.lowercased().hasPrefix("file"), let eq = value.firstIndex(of: "=") {
                if let url = mediaURL(String(value[value.index(after: eq)...]), baseURL: baseURL) {
                    return MediaReference(url: url)
                }
            }
        }
        guard !isPLS else { return nil }
        let isM3U = m3u || lines.contains { $0.trimmingCharacters(in: .whitespaces).uppercased() == "#EXTM3U" }
        for line in lines {
            let value = line.trimmingCharacters(in: .whitespaces)
            if value.isEmpty || value.hasPrefix("#") || value.hasPrefix("[") || value.contains(where: \.isWhitespace) {
                continue
            }
            // Bei unmarkiertem Text relative Pfade nur mit erkennbarer URL-Struktur übernehmen.
            let components = URLComponents(string: value)
            let pathExtension = components.map { ($0.path as NSString).pathExtension }
            let hasPathSyntax = value.contains("/") || pathExtension?.isEmpty == false || components?.query != nil
            let allowRelative = isM3U || (pathSuggestsM3U && hasPathSyntax)
            if let url = mediaURL(value, baseURL: allowRelative ? baseURL : nil) { return MediaReference(url: url) }
        }
        return nil
    }

    private static func mediaURL(_ value: String, baseURL: URL?) -> URL? {
        let value = value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !value.isEmpty, !value.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains),
              let url = URL(string: value, relativeTo: baseURL)?.absoluteURL,
              let scheme = url.scheme?.lowercased(), ["http", "https"].contains(scheme),
              let host = url.host, !host.isEmpty else { return nil }
        return url
    }

    // XMLParser dekodiert benannte und numerische Entities sowie CDATA korrekt.
    private final class MediaXMLDelegate: NSObject, XMLParserDelegate {
        let baseURL: URL?
        var reference: MediaReference?
        private var location: String?

        init(baseURL: URL?) { self.baseURL = baseURL }

        func parser(_ parser: XMLParser, didStartElement elementName: String,
                    namespaceURI: String?, qualifiedName qName: String?,
                    attributes attributeDict: [String: String]) {
            guard reference == nil else { return }
            if elementName.lowercased() == "location" {
                location = ""
            } else if ["ref", "entryref"].contains(elementName.lowercased()),
                      let href = attributeDict.first(where: { $0.key.lowercased() == "href" })?.value,
                      let url = PlaylistResolver.mediaURL(href, baseURL: baseURL) {
                reference = MediaReference(url: url, playlist: elementName.lowercased() == "entryref")
            }
        }

        func parser(_ parser: XMLParser, foundCharacters string: String) {
            location? += string
        }

        func parser(_ parser: XMLParser, foundCDATA CDATABlock: Data) {
            location? += String(decoding: CDATABlock, as: UTF8.self)
        }

        func parser(_ parser: XMLParser, didEndElement elementName: String,
                    namespaceURI: String?, qualifiedName qName: String?) {
            guard elementName.lowercased() == "location", let location else { return }
            if reference == nil, let url = PlaylistResolver.mediaURL(location, baseURL: baseURL) {
                reference = MediaReference(url: url)
            }
            self.location = nil
        }
    }

}
