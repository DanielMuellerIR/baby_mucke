import Foundation

// Bindet jeden Callback an genau die Task, für die er registriert wurde. Die
// kleine Zustandskomponente lässt sich ohne echte Netzwerkverbindung testen.
struct ICYSessionRegistry {
    typealias Handler = (String) -> Void

    private var activeTask: URLSessionTask?
    private var handler: Handler?

    mutating func register(task: URLSessionTask, handler: @escaping Handler) {
        activeTask = task
        self.handler = handler
    }

    func handlerForResponse(task: URLSessionTask) -> Handler? {
        // taskIdentifier ist nur innerhalb einer URLSession eindeutig.
        guard activeTask === task else { return nil }
        return handler
    }

    mutating func complete(task: URLSessionTask) {
        guard activeTask === task else { return }
        activeTask = nil
        handler = nil
    }
}

// Liest den ICY-Live-Titel (StreamTitle) direkt aus dem Shoutcast/Icecast-
// Stream. AVPlayer spielt zwar den Stream, reicht diese Live-Metadaten aber bei
// vielen Sendern nicht verlaesslich an die App weiter. Deshalb oeffnen wir eine
// zweite leichte Verbindung nur fuer Metadaten.
final class ICYMetadataReader: NSObject, URLSessionDataDelegate {
    private var session: URLSession?
    private var task: URLSessionDataTask?

    // Eigene serielle Delegate-Queue fuer ALLE Callbacks. Sie wird ueber
    // Session-Wechsel hinweg wiederverwendet, damit Callbacks einer alten und
    // einer frisch gestarteten Session nie nebenlaeufig laufen. Der Parser-Zustand
    // unten wird ausschliesslich auf dieser Queue angefasst (in didReceive ...),
    // nie vom aufrufenden Main-Thread — deshalb braucht er kein Locking.
    private let delegateQueue: OperationQueue = {
        let q = OperationQueue()
        q.maxConcurrentOperationCount = 1
        q.name = "de.babymucke.icy-metadata"
        return q
    }()

    // Parser-Zustand. Nur auf delegateQueue gelesen/geschrieben (siehe oben).
    private var currentTask: URLSessionDataTask?
    // Titel-Callback GENAU dieses Streams. Frueher lag er als austauschbare
    // `onTitle`-Eigenschaft offen und wurde erst im verzoegerten Main-Queue-Block
    // aufgeloest: Beim Senderwechsel konnte ein noch laufender Callback der alten
    // Task den bereits ersetzten Handler des NEUEN Senders erwischen — der alte
    // Titel lief dann durch dessen Generationspruefung und erschien unter dem
    // falschen Sender (auch in verlauf.json). Jetzt haengt der Handler am
    // Parser-Zustand und wird zusammen mit `currentTask` gesetzt und geraeumt.
    private var metadataCharset: String?
    private var currentHandler: ((String) -> Void)?
    private var sessionRegistry = ICYSessionRegistry()
    private var metaint = 0
    private var skip = 0
    private var inMeta = false
    private var metaLeft = 0
    private var buf = [UInt8]()
    private var lastTitle = ""

    // Der Titel-Callback wird zusammen mit dem Stream uebergeben und gehoert
    // fest zu ihm. Eine getrennt setzbare Eigenschaft laedt genau zu dem Fehler
    // ein, den `currentHandler` oben beschreibt.
    func start(url: URL, onTitle: @escaping (String) -> Void) {
        stop()
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 20
        let s = URLSession(configuration: cfg, delegate: self, delegateQueue: delegateQueue)
        session = s
        var req = URLRequest(url: url)
        req.setValue("1", forHTTPHeaderField: "Icy-MetaData")
        req.setValue("BabyMucke/\(AppInfo.version)", forHTTPHeaderField: "User-Agent")
        let t = s.dataTask(with: req)
        task = t
        // Die Registrierung muss fertig sein, bevor die Task eine Response
        // liefern kann. Danach entscheidet ihre Identität statt der Callback-Reihenfolge.
        let registration = BlockOperation { [weak self] in
            self?.sessionRegistry.register(
                task: t,
                handler: onTitle
            )
        }
        delegateQueue.addOperations([registration], waitUntilFinished: true)
        t.resume()
    }

    // Nur Session/Task abbauen (laeuft auf dem aufrufenden Main-Thread). Der
    // Parser-Zustand wird hier bewusst NICHT zurueckgesetzt — das geschieht beim
    // naechsten Stream in didReceive response auf der Delegate-Queue, damit es
    // nie mit einem noch laufenden Callback der alten Session kollidiert.
    func stop() {
        task?.cancel()
        task = nil
        session?.invalidateAndCancel()
        session = nil
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask,
                    didReceive response: URLResponse,
                    completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        // Eine verspätete Response einer abgebrochenen Task darf weder den
        // neuen Handler übernehmen noch dessen Parser-Zustand überschreiben.
        guard let handler = sessionRegistry.handlerForResponse(
            task: dataTask
        ) else {
            completionHandler(.cancel)
            return
        }
        currentTask = dataTask
        currentHandler = handler
        metaint = 0
        skip = 0
        inMeta = false
        metaLeft = 0
        buf.removeAll(keepingCapacity: false)
        lastTitle = ""

        let http = response as? HTTPURLResponse
        metadataCharset = http?.value(forHTTPHeaderField: "icy-charset") ?? response.textEncodingName
        if let v = http?.value(forHTTPHeaderField: "icy-metaint") ?? http?.value(forHTTPHeaderField: "Icy-MetaInt"),
           let n = Int(v), n > 0 {
            metaint = n
            skip = n
            completionHandler(.allow)
        } else {
            completionHandler(.cancel)
        }
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        guard dataTask === currentTask, metaint > 0 else { return }
        for b in data {
            if !inMeta {
                if skip > 0 {
                    skip -= 1
                    continue
                }
                metaLeft = Int(b) * 16
                if metaLeft == 0 {
                    skip = metaint
                } else {
                    inMeta = true
                    buf.removeAll(keepingCapacity: true)
                }
            } else {
                buf.append(b)
                metaLeft -= 1
                if metaLeft == 0 {
                    parse(buf)
                    inMeta = false
                    skip = metaint
                }
            }
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        sessionRegistry.complete(task: task)
        // Nur der Abschluss der AKTUELLEN Task darf den Parserzustand raeumen.
        // Alte und neue URLSession teilen sich diese serielle Queue, garantieren
        // aber keine sitzungsuebergreifende Reihenfolge: Der Abschluss der beim
        // Senderwechsel abgebrochenen Task kann NACH der Response der neuen
        // eintreffen. Ohne diese Wache loeschte er deren gerade initialisierten
        // Zustand, und der neue Stream lief bis zum naechsten Neuaufbau der
        // Metadatenverbindung ohne Live-Titel und ohne Verlaufseintraege.
        guard task === currentTask else { return }
        metaint = 0
        skip = 0
        inMeta = false
        metaLeft = 0
        buf.removeAll(keepingCapacity: false)
        currentTask = nil
        currentHandler = nil
    }

    private func parse(_ bytes: [UInt8]) {
        let startMarker = Array("StreamTitle='".utf8)
        let endMarker = Array("';".utf8)
        guard let s = indexOf(startMarker, in: bytes) else { return }
        let titleStart = s + startMarker.count
        guard let e = indexOf(endMarker, in: bytes, from: titleStart) else { return }
        let titleBytes = Array(bytes[titleStart..<e])
        let title = Self.decodeICY(titleBytes, charset: metadataCharset).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !title.isEmpty, title != lastTitle else { return }
        lastTitle = title
        // Handler SOFORT auf der Delegate-Queue aufloesen, nicht erst im
        // verzoegerten Main-Queue-Block: Sonst liefe der Titel in den
        // inzwischen ausgetauschten Handler des naechsten Senders.
        guard let handler = currentHandler else { return }
        DispatchQueue.main.async { handler(title) }
    }

    // Viele Sender schicken keine UTF-8-Titel. Die Reihenfolge ist wichtig:
    // Latin-1 akzeptiert jedes Byte und muss deshalb letzter echter Fallback sein.
    static func decodeICY(_ bytes: [UInt8], charset: String? = nil) -> String {
        let data = Data(bytes)
        if let charset {
            let encoding = CFStringConvertIANACharSetNameToEncoding(charset as CFString)
            if encoding != kCFStringEncodingInvalidId,
               let title = String(data: data, encoding: String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(encoding))) {
                return title
            }
        }
        if let u = String(data: data, encoding: .utf8), !u.contains("\u{FFFD}") {
            return u
        }
        if looksLikeWindows1251(bytes) {
            let cp1251 = CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(CFStringEncodings.windowsCyrillic.rawValue))
            if let cyr = String(data: data, encoding: String.Encoding(rawValue: cp1251)),
               cyr.unicodeScalars.contains(where: { (0x0400...0x04FF).contains($0.value) }) {
                return cyr
            }
        }
        let cp932 = CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(CFStringEncodings.dosJapanese.rawValue))
        if let sj = String(data: data, encoding: String.Encoding(rawValue: cp932)),
           hasJapaneseRun(sj) {
            return sj
        }
        return String(data: data, encoding: .isoLatin1) ?? ""
    }

    private static func looksLikeWindows1251(_ bytes: [UInt8]) -> Bool {
        var run = 0
        for b in bytes {
            if b >= 0xC0 || b == 0xA8 || b == 0xB8 {
                run += 1
                if run >= 3 { return true }
            } else {
                run = 0
            }
        }
        return false
    }

    // Einzelne Latin-1-Umlaute sind auch gültige CP932-Bytes. Nur eine Folge
    // voller japanischer Zeichen liefert hier ausreichend Evidenz für CP932.
    private static func hasJapaneseRun(_ text: String) -> Bool {
        var run = 0
        for scalar in text.unicodeScalars {
            if (0x3040...0x30FF).contains(scalar.value) || (0x4E00...0x9FFF).contains(scalar.value) {
                run += 1
                if run >= 3 { return true }
            } else { run = 0 }
        }
        return false
    }

    private func indexOf(_ needle: [UInt8], in haystack: [UInt8], from: Int = 0) -> Int? {
        guard !needle.isEmpty, haystack.count >= needle.count else { return nil }
        let last = haystack.count - needle.count
        var i = from
        while i <= last {
            var match = true
            for j in 0..<needle.count where haystack[i + j] != needle[j] {
                match = false
                break
            }
            if match { return i }
            i += 1
        }
        return nil
    }
}
