import Foundation
import os

// Ein gehoerter Titel: Sender, ICY-Rohtext, optional aufgeteilt in Interpret
// und Titel, plus Start/Ende. `end == nil` bedeutet: Der Titel laeuft gerade.
struct SongEntry: Identifiable, Codable, Equatable, Sendable {
    var id: UUID
    var station: String
    var raw: String
    var artist: String?
    var title: String?
    var start: Date
    var end: Date?

    init(id: UUID = UUID(), station: String, raw: String, artist: String? = nil, title: String? = nil, start: Date, end: Date? = nil) {
        self.id = id
        self.station = station
        self.raw = raw
        self.artist = artist
        self.title = title
        self.start = start
        self.end = end
    }

    enum CodingKeys: String, CodingKey { case id, station, raw, artist, title, start, end }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = (try? c.decode(UUID.self, forKey: .id)) ?? UUID()
        station = try c.decode(String.self, forKey: .station)
        raw = try c.decode(String.self, forKey: .raw)
        artist = try c.decodeIfPresent(String.self, forKey: .artist)
        title = try c.decodeIfPresent(String.self, forKey: .title)
        start = try c.decode(Date.self, forKey: .start)
        end = try c.decodeIfPresent(Date.self, forKey: .end)
    }

    static func split(_ s: String) -> (artist: String?, title: String?) {
        let t = s.trimmingCharacters(in: .whitespacesAndNewlines)
        if let r = t.range(of: " - ") {
            let a = String(t[..<r.lowerBound]).trimmingCharacters(in: .whitespaces)
            let b = String(t[r.upperBound...]).trimmingCharacters(in: .whitespaces)
            return (a.isEmpty ? nil : a, b.isEmpty ? nil : b)
        }
        return (nil, t.isEmpty ? nil : t)
    }
}

// Fuehrt den lokalen Verlauf. Beim Songwechsel, Senderwechsel oder Stop wird
// der offene Eintrag geschlossen. Kurze Fragmente werden wie in der Mac-App
// entfernt, damit Puffer- und Senderwechsel-Glitches den Verlauf nicht fluten.
@MainActor
final class SongHistory: ObservableObject {
    @Published private(set) var entries: [SongEntry] = []

    private var persistenceError: Error?
    private var precedingEntryID: UUID?
    private let fileURL: URL
    private let maxEntries = 2000
    private let shortImmediate: TimeInterval = 5
    private let shortLaunchQuit: TimeInterval = 20
    private static let log = Logger(subsystem: "de.babymucke.BabyMucke", category: "SongHistory")

    // ISO-8601-Coder fuer die verlauf.json. Nur hier genutzt, deshalb als private
    // statische Helfer statt globaler JSONDecoder/JSONEncoder-Extensions.
    private static let isoDecoder: JSONDecoder = {
        let d = JSONDecoder()
        d.dateDecodingStrategy = .iso8601
        return d
    }()
    private static let isoEncoder: JSONEncoder = {
        let e = JSONEncoder()
        e.dateEncodingStrategy = .iso8601
        e.outputFormatting = [.prettyPrinted, .sortedKeys]
        return e
    }()

    // `directory` ist standardmaessig der App-Support-Ordner und wird nur fuer
    // Tests injiziert, damit diese nicht auf der gemeinsamen verlauf.json arbeiten.
    init(directory: URL? = nil) {
        let dir = directory ?? FileManager.default
            .urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("BabyMucke", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        fileURL = dir.appendingPathComponent("verlauf.json")
        load()
    }

    func note(station: String, raw: String, at date: Date = Date()) {
        let text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return }
        if let last = entries.last, last.end == nil,
           last.station == station, last.raw == text {
            return
        }
        let previous = entries.last.flatMap { $0.end == nil ? $0 : nil }
        let canResume = previous.map {
            $0.station == station && (0..<shortImmediate).contains(date.timeIntervalSince($0.start))
        } ?? false
        finishCurrent(at: date, pruningBelow: shortImmediate)
        let (artist, title) = SongEntry.split(text)
        let entry = SongEntry(station: station, raw: text, artist: artist, title: title, start: date)
        if canResume, let last = entries.last, last.id == precedingEntryID,
           last.station == station, last.raw == text, last.end == previous?.start {
            entries[entries.count - 1].end = nil
            precedingEntryID = nil
        } else {
            precedingEntryID = previous?.id == entries.last?.id ? previous?.id : nil
            entries.append(entry)
        }
        if entries.count > maxEntries { entries.removeFirst(entries.count - maxEntries) }
        save()
    }

    func closeCurrent(at date: Date = Date()) {
        precedingEntryID = nil
        if finishCurrent(at: date, pruningBelow: shortImmediate) { save() }
    }

    @discardableResult
    private func finishCurrent(at date: Date, pruningBelow maxSeconds: TimeInterval) -> Bool {
        var changed = false
        if let i = entries.indices.last, entries[i].end == nil {
            entries[i].end = date
            changed = true
        }
        if removeShort(maxSeconds) { changed = true }
        return changed
    }

    func clear() throws {
        try commitDeletion(keeping: [])
    }

    // Verlaufs-Eintraege entfernen, deren Ende (bzw. Start, falls noch laufend)
    // vor `cutoff` liegt. In der Mac-App loescht derselbe Button zusaetzlich
    // Aufnahmen; die gibt es auf iOS nicht, hier also nur die Eintraege.
    func remove(olderThan cutoff: Date) throws {
        // Offene Eintraege (end == nil) laufen noch. Sie duerfen nie durch
        // "aelter als X" entfernt werden, nur weil ihr Start alt ist — sonst
        // verschwaende ein Titel, der laenger als das Zeitfenster durchlaeuft,
        // mitten in der Wiedergabe aus dem Verlauf. Deshalb .distantFuture als
        // Vergleichswert: Der offene Eintrag wird erst beim naechsten
        // closeCurrent() (mit gesetztem Ende) prunebar.
        try commitDeletion(keeping: entries.filter { ($0.end ?? .distantFuture) >= cutoff })
    }

    func delete(_ entry: SongEntry) throws {
        try commitDeletion(keeping: entries.filter { $0.id != entry.id })
    }

    private func commitDeletion(keeping remaining: [SongEntry]) throws {
        guard remaining.count != entries.count else { return }
        try write(remaining)
        entries = remaining
    }

    private func removeShort(_ maxSeconds: TimeInterval) -> Bool {
        let before = entries.count
        entries.removeAll { e in
            guard let end = e.end else { return false }
            return end.timeIntervalSince(e.start) < maxSeconds
        }
        return entries.count != before
    }

    private func load() {
        let data: Data
        do {
            data = try Data(contentsOf: fileURL)
        } catch CocoaError.fileReadNoSuchFile {
            return
        } catch {
            persistenceError = error
            Self.log.error("verlauf.json konnte nicht gelesen werden: \(error)")
            return
        }
        do {
            entries = try Self.isoDecoder.decode([SongEntry].self, from: data)
        } catch {
            Self.log.error("verlauf.json konnte nicht dekodiert werden: \(error)")
            do {
                try data.write(to: fileURL.appendingPathExtension("bak"), options: .atomic)
            } catch {
                // Ohne Sicherung bleiben neue Einträge nur im Speicher.
                persistenceError = error
                Self.log.error("verlauf.json bleibt unverändert, Backup fehlgeschlagen: \(error)")
            }
            return
        }
        // Ein beim letzten Beenden/Absturz offen gebliebener Eintrag (end == nil)
        // wird hier mit dem aktuellen Zeitpunkt geschlossen. Das ist bewusst eine
        // Naeherung — die echte Endzeit ist unbekannt; "jetzt" haelt den Eintrag
        // aber konsistent (geschlossen) und macht ihn regulaer prune-bar, statt
        // ihn dauerhaft als "laeuft noch" zu fuehren.
        if finishCurrent(at: Date(), pruningBelow: shortLaunchQuit) { save() }
    }

    private func save() {
        guard persistenceError == nil else { return }
        do {
            try write(entries)
        } catch {
            Self.log.error("verlauf.json konnte nicht gespeichert werden: \(error)")
        }
    }

    private func write(_ snapshot: [SongEntry]) throws {
        if let persistenceError { throw persistenceError }
        let data = try Self.isoEncoder.encode(snapshot)
        try data.write(to: fileURL, options: .atomic)
    }
}
