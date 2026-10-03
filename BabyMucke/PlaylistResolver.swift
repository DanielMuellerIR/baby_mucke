import Foundation

// Loest Playlist-URLs (.pls/.m3u/.asx/.xspf, radiotime Tune.ashx) zur
// eigentlichen Stream-URL auf. AVPlayer braucht normalerweise die rohe
// MP3/AAC/HLS-Adresse und kann viele klassische Radio-Playlistcontainer nicht
// direkt als Sender abspielen.
enum PlaylistResolver {
    static func resolve(_ raw: String, depth: Int = 0, session: URLSession = .shared) async -> URL? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: trimmed) else { return nil }
        if depth > 3 { return url }
        guard needsResolution(url) else { return url }
        guard let head = await fetchHead(url, session: session) else { return url }
        if head.isHLS || isHLS(head.text) { return head.url }
        guard let inner = firstMediaURL(in: head.text, baseURL: head.url) else { return url }
        if inner.absoluteString == url.absoluteString { return url }
        return await resolve(inner.absoluteString, depth: depth + 1, session: session)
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
    static func fetchHead(_ url: URL, session: URLSession = .shared) async -> (text: String, url: URL, isHLS: Bool)? {
        var req = URLRequest(url: url)
        req.setValue("bytes=0-65535", forHTTPHeaderField: "Range")
        req.setValue("BabyMucke/\(AppInfo.version)", forHTTPHeaderField: "User-Agent")
        req.timeoutInterval = 8
        do {
            let (bytes, response) = try await session.bytes(for: req)
            defer { bytes.task.cancel() }
            guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else { return nil }
            let mime = http.mimeType?.lowercased() ?? ""
            if mime.hasPrefix("audio/"), !["audio/x-mpegurl", "audio/mpegurl", "audio/x-scpls"].contains(mime) { return nil }
            var data = Data()
            data.reserveCapacity(65536)
            for try await byte in bytes {
                data.append(byte)
                if data.count >= 65536 { break }
            }
            guard let text = String(data: data, encoding: .utf8) ?? String(data: data, encoding: .isoLatin1) else { return nil }
            return (text, response.url ?? url, ["application/vnd.apple.mpegurl", "application/x-mpegurl"].contains(mime))
        } catch {
            return nil
        }
    }

    private static func isHLS(_ text: String) -> Bool {
        text.split(whereSeparator: \.isNewline).contains { $0.trimmingCharacters(in: .whitespaces).hasPrefix("#EXT-X-") }
    }

    static func firstMediaURL(in text: String, baseURL: URL? = nil) -> URL? {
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
            return delegate.mediaURL
        }

        let lines = body.split(whereSeparator: \.isNewline)
        let isPLS = lines.contains { $0.trimmingCharacters(in: .whitespaces).lowercased() == "[playlist]" }
        for line in lines {
            let value = line.trimmingCharacters(in: .whitespaces)
            if isPLS, value.lowercased().hasPrefix("file"), let eq = value.firstIndex(of: "=") {
                if let url = mediaURL(String(value[value.index(after: eq)...]), baseURL: baseURL) { return url }
            }
        }
        guard !isPLS else { return nil }
        let isM3U = lines.contains { $0.trimmingCharacters(in: .whitespaces).uppercased() == "#EXTM3U" }
        for line in lines {
            let value = line.trimmingCharacters(in: .whitespaces)
            if value.isEmpty || value.hasPrefix("#") || value.hasPrefix("[") { continue }
            if let url = mediaURL(value, baseURL: isM3U ? baseURL : nil) { return url }
        }
        return nil
    }

    private static func mediaURL(_ value: String, baseURL: URL?) -> URL? {
        let value = value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !value.isEmpty,
              let url = URL(string: value, relativeTo: baseURL)?.absoluteURL,
              let scheme = url.scheme?.lowercased(), ["http", "https"].contains(scheme),
              let host = url.host, !host.isEmpty else { return nil }
        return url
    }

    // XMLParser dekodiert benannte und numerische Entities sowie CDATA korrekt.
    private final class MediaXMLDelegate: NSObject, XMLParserDelegate {
        let baseURL: URL?
        var mediaURL: URL?
        private var location: String?

        init(baseURL: URL?) { self.baseURL = baseURL }

        func parser(_ parser: XMLParser, didStartElement elementName: String,
                    namespaceURI: String?, qualifiedName qName: String?,
                    attributes attributeDict: [String: String]) {
            guard mediaURL == nil else { return }
            if elementName.lowercased() == "location" {
                location = ""
            } else if ["ref", "entryref"].contains(elementName.lowercased()),
                      let href = attributeDict.first(where: { $0.key.lowercased() == "href" })?.value {
                mediaURL = PlaylistResolver.mediaURL(href, baseURL: baseURL)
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
            if mediaURL == nil { mediaURL = PlaylistResolver.mediaURL(location, baseURL: baseURL) }
            self.location = nil
        }
    }

}
