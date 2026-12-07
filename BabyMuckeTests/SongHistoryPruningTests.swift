import XCTest
@testable import BabyMucke

// Testet die Verlaufs-Pruning-Logik (note/closeCurrent/remove/clear) mit
// kontrollierten Zeitstempeln. Jeder Test bekommt einen eigenen Temp-Ordner
// injiziert, damit kein gemeinsamer verlauf.json-Zustand die Tests koppelt.
// SongHistory ist @MainActor, daher die Klasse ebenfalls.
@MainActor
final class SongHistoryPruningTests: XCTestCase {

    // Fester Zeitanker, damit die Dauer-Schwellen deterministisch sind.
    private let t0 = Date(timeIntervalSince1970: 1_700_000_000)
    private var tempDirs: [URL] = []

    override func tearDown() {
        super.tearDown()
        for url in tempDirs {
            try? FileManager.default.removeItem(at: url)
        }
        tempDirs.removeAll()
    }

    private func freshHistory(in directory: URL? = nil) -> SongHistory {
        let dir = directory ?? {
            let d = FileManager.default.temporaryDirectory
                .appendingPathComponent("bm-test-\(UUID().uuidString)", isDirectory: true)
            tempDirs.append(d)
            return d
        }()
        return SongHistory(directory: dir)
    }

    func testSaveAndLoadRoundtrip() {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("bm-test-\(UUID().uuidString)", isDirectory: true)
        tempDirs.append(dir)

        let h1 = SongHistory(directory: dir)
        h1.note(station: "S1", raw: "Artist1 - Title1", at: t0)
        h1.note(station: "S2", raw: "Artist2 - Title2", at: t0.addingTimeInterval(30))
        h1.closeCurrent(at: t0.addingTimeInterval(60))

        let h2 = SongHistory(directory: dir)
        XCTAssertEqual(h2.entries.count, 2)
        XCTAssertEqual(h2.entries[0].station, "S1")
        XCTAssertEqual(h2.entries[0].raw, "Artist1 - Title1")
        XCTAssertEqual(h2.entries[0].artist, "Artist1")
        XCTAssertEqual(h2.entries[0].title, "Title1")
        XCTAssertEqual(h2.entries[1].station, "S2")
        XCTAssertEqual(h2.entries[1].raw, "Artist2 - Title2")
        XCTAssertEqual(h2.entries[1].artist, "Artist2")
        XCTAssertEqual(h2.entries[1].title, "Title2")
    }

    func testNoteAddsOpenEntryAndSplits() {
        let h = freshHistory()
        h.note(station: "S", raw: "Daft Punk - Get Lucky", at: t0)
        XCTAssertEqual(h.entries.count, 1)
        XCTAssertEqual(h.entries[0].raw, "Daft Punk - Get Lucky")
        XCTAssertEqual(h.entries[0].artist, "Daft Punk")
        XCTAssertEqual(h.entries[0].title, "Get Lucky")
        XCTAssertNil(h.entries[0].end)   // laeuft noch
    }

    func testNoteIgnoresEmptyRaw() {
        let h = freshHistory()
        h.note(station: "S", raw: "   ", at: t0)
        XCTAssertTrue(h.entries.isEmpty)
    }

    func testNoteDedupesConsecutiveSameTitle() {
        let h = freshHistory()
        h.note(station: "S", raw: "Same Song", at: t0)
        h.note(station: "S", raw: "Same Song", at: t0.addingTimeInterval(3))
        // Gleicher offener Titel desselben Senders -> kein zweiter Eintrag.
        XCTAssertEqual(h.entries.count, 1)
    }

    func testShortTitleFragmentDoesNotSplitThePreviousSong() {
        let h = freshHistory()
        h.note(station: "DLF", raw: "Nachrichten", at: t0)
        let firstID = h.entries.first?.id
        h.note(station: "DLF", raw: "Jingle", at: t0.addingTimeInterval(30))
        h.note(station: "DLF", raw: "Nachrichten", at: t0.addingTimeInterval(33))
        h.closeCurrent(at: t0.addingTimeInterval(60))

        XCTAssertEqual(h.entries.count, 1)
        XCTAssertEqual(h.entries.first?.id, firstID)
        XCTAssertEqual(h.entries.first?.start, t0)
        XCTAssertEqual(h.entries.first?.end, t0.addingTimeInterval(60))
    }

    func testLoadPrunesOldFragmentsAndKeepsSeparateListens() throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("bm-test-\(UUID().uuidString)", isDirectory: true)
        tempDirs.append(dir)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        func entry(_ station: String, _ raw: String, _ start: TimeInterval, _ end: TimeInterval) -> SongEntry {
            SongEntry(station: station, raw: raw, start: t0.addingTimeInterval(start), end: t0.addingTimeInterval(end))
        }
        let first = entry("DLF", "Nachrichten", 0, 25)
        let firstContinued = entry("DLF", "Nachrichten", 26, 55)
        let jingle = entry("DLF", "Jingle", 55, 65)
        let third = entry("DLF", "Nachrichten", 65, 90)
        let laterListen = entry("DLF", "Nachrichten", 150, 180)
        let otherStation = entry("WDR", "Nachrichten", 180, 210)
        let differentTitle = entry("WDR", "Wetter", 210, 240)
        let repeatedLater = entry("WDR", "Nachrichten", 240, 270)
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .iso8601
        let file = dir.appendingPathComponent("verlauf.json")
        try encoder.encode([first, firstContinued, jingle, third, laterListen, otherStation, differentTitle, repeatedLater])
            .write(to: file)

        let expected = [first, firstContinued, third, laterListen, otherStation, differentTitle, repeatedLater]
        XCTAssertEqual(SongHistory(directory: dir).entries, expected)
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        XCTAssertEqual(try decoder.decode([SongEntry].self, from: Data(contentsOf: file)), expected)
    }

    func testRestartDoesNotExtendClosedEntry() {
        let h = freshHistory()
        h.note(station: "S", raw: "Song", at: t0)
        h.closeCurrent(at: t0.addingTimeInterval(30))
        h.note(station: "S", raw: "Song", at: t0.addingTimeInterval(32))
        XCTAssertEqual(h.entries.count, 2)
        XCTAssertEqual(h.entries.first?.end, t0.addingTimeInterval(30))
        XCTAssertNil(h.entries.last?.end)
    }

    func testShortFragmentRemovedWhenNextSongStarts() {
        let h = freshHistory()
        h.note(station: "S", raw: "Kurz", at: t0)
        // Naechster Titel nach nur 2 s -> "Kurz" (< 5 s) wird beim Schliessen entfernt.
        h.note(station: "S", raw: "Lang", at: t0.addingTimeInterval(2))
        XCTAssertEqual(h.entries.map(\.raw), ["Lang"])
    }

    func testLongEntryIsKept() {
        let h = freshHistory()
        h.note(station: "S", raw: "Erster", at: t0)
        // 10 s spaeter naechster Titel -> "Erster" (>= 5 s) bleibt erhalten.
        h.note(station: "S", raw: "Zweiter", at: t0.addingTimeInterval(10))
        XCTAssertEqual(h.entries.map(\.raw), ["Erster", "Zweiter"])
        XCTAssertEqual(h.entries[0].end, t0.addingTimeInterval(10))
    }

    func testRemoveOlderThanCutoff() throws {
        let h = freshHistory()
        h.note(station: "S", raw: "Alt", at: t0)
        h.note(station: "S", raw: "Neu", at: t0.addingTimeInterval(10))   // schliesst "Alt" bei +10
        h.closeCurrent(at: t0.addingTimeInterval(20))                      // schliesst "Neu" bei +20
        XCTAssertEqual(h.entries.count, 2)

        try h.remove(olderThan: t0.addingTimeInterval(15))
        // "Alt" endete bei +10 (< +15) -> weg; "Neu" endete bei +20 -> bleibt.
        XCTAssertEqual(h.entries.map(\.raw), ["Neu"])
    }

    func testClearEmptiesHistory() throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("bm-test-\(UUID().uuidString)", isDirectory: true)
        tempDirs.append(dir)
        let h = freshHistory(in: dir)
        h.note(station: "S", raw: "Irgendwas", at: t0)
        try h.clear()
        XCTAssertTrue(h.entries.isEmpty)
        XCTAssertTrue(SongHistory(directory: dir).entries.isEmpty)
    }

    func testFailedUserDeletionsRetainDiskAndVisibleEntries() throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("bm-test-\(UUID().uuidString)", isDirectory: true)
        tempDirs.append(dir)
        let h = freshHistory(in: dir)
        h.note(station: "S", raw: "Gehoert", at: t0)
        let end = t0.addingTimeInterval(30)
        h.closeCurrent(at: end)
        let entry = try XCTUnwrap(h.entries.first)
        let file = dir.appendingPathComponent("verlauf.json")
        let original = try Data(contentsOf: file)

        let files = FileManager.default
        try files.setAttributes([.posixPermissions: 0o555], ofItemAtPath: dir.path)
        defer { try? files.setAttributes([.posixPermissions: 0o700], ofItemAtPath: dir.path) }
        XCTAssertThrowsError(try h.clear())
        XCTAssertThrowsError(try h.remove(olderThan: end.addingTimeInterval(1)))
        XCTAssertThrowsError(try h.delete(entry))
        XCTAssertEqual(h.entries, [entry])
        XCTAssertEqual(try Data(contentsOf: file), original)

        try files.setAttributes([.posixPermissions: 0o700], ofItemAtPath: dir.path)
        try h.delete(entry)
        XCTAssertTrue(h.entries.isEmpty)
        XCTAssertTrue(SongHistory(directory: dir).entries.isEmpty)
    }

    func testUnreadableHistoryIsPreservedBeforeRecordingNewSongs() throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("bm-test-\(UUID().uuidString)", isDirectory: true)
        tempDirs.append(dir)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let original = Data("[{\"raw\":\"recoverable title\"}".utf8)
        try original.write(to: dir.appendingPathComponent("verlauf.json"))

        let history = SongHistory(directory: dir)
        history.note(station: "S", raw: "Neuer Titel", at: t0)

        XCTAssertEqual(try Data(contentsOf: dir.appendingPathComponent("verlauf.json.bak")), original)
        XCTAssertEqual(SongHistory(directory: dir).entries.map(\.raw), ["Neuer Titel"])
    }
    func testFailedHistoryBackupBlocksLaterWrites() throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("bm-test-\(UUID().uuidString)", isDirectory: true)
        tempDirs.append(dir)
        let backup = dir.appendingPathComponent("verlauf.json.bak")
        try FileManager.default.createDirectory(at: backup, withIntermediateDirectories: true)
        try Data("keep".utf8).write(to: backup.appendingPathComponent("sentinel"))
        let original = Data("[{broken history data".utf8)
        let file = dir.appendingPathComponent("verlauf.json")
        try original.write(to: file)
        let history = SongHistory(directory: dir)
        try FileManager.default.removeItem(at: backup)

        history.note(station: "S", raw: "Neuer Titel", at: t0)
        history.closeCurrent(at: t0.addingTimeInterval(30))
        XCTAssertThrowsError(try history.clear())
        XCTAssertEqual(history.entries.map(\.raw), ["Neuer Titel"])
        XCTAssertEqual(try Data(contentsOf: file), original)
    }

    func testFailedHistoryReadBlocksLaterWrites() throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("bm-test-\(UUID().uuidString)", isDirectory: true)
        tempDirs.append(dir)
        let file = dir.appendingPathComponent("verlauf.json")
        try FileManager.default.createDirectory(at: file, withIntermediateDirectories: true)
        let history = SongHistory(directory: dir)
        try FileManager.default.removeItem(at: file)
        let original = Data("later recovered data".utf8)
        try original.write(to: file)

        history.note(station: "S", raw: "Neuer Titel", at: t0)
        XCTAssertEqual(try Data(contentsOf: file), original)
    }

}
