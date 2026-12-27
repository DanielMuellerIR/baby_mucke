import XCTest
@testable import BabyMucke

// Testet die Lade-/Seed-/Migrations- und Import-Normalisierung des StationStore
// ueber die oeffentliche API mit injiziertem Temp-Ordner. StationStore ist
// @MainActor, daher die Klasse ebenfalls.
@MainActor
final class StationStoreLogicTests: XCTestCase {

    private final class PlayerFake: StationListPlayback {
        var currentStation: Station?
        var selectedStations: [Station] = []
        var refreshedStations: [Station] = []
        var stopAndClearCount = 0

        func select(_ station: Station) {
            selectedStations.append(station)
            currentStation = station
        }

        func refreshCurrentStation(_ station: Station) {
            refreshedStations.append(station)
            currentStation = station
        }

        func stopAndClearSelection() {
            stopAndClearCount += 1
            currentStation = nil
        }
    }

    func testLoadedDuplicateIDsArePersistedAndEditedIndependently() throws {
        let base = tempBase()
        let id = UUID().uuidString
        try writeStations(#"[{"id":"\#(id)","name":"A","url":"https://a.example"},{"id":"\#(id)","name":"B","url":"https://b.example"}]"#, into: base)
        let store = StationStore(directory: base)
        XCTAssertEqual(store.stations.count, 2)
        XCTAssertNotEqual(store.stations[0].id, store.stations[1].id)
        let ids = store.stations.map(\.id)
        let reloaded = StationStore(directory: base)
        XCTAssertEqual(reloaded.stations.map(\.id), ids)
        var second = reloaded.stations[1]
        second.name = "Edited"
        try reloaded.upsert(second)
        XCTAssertEqual(reloaded.stations.map(\.name), ["A", "Edited"])
        try reloaded.delete(reloaded.stations[0])
        XCTAssertEqual(reloaded.stations.map(\.id), [second.id])
    }

    func testDuplicateMigrationKeepsLastPlayedEnabledStation() throws {
        let base = tempBase()
        let suiteName = "bm-store-\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }
        let id = UUID()
        let store = StationStore(directory: base, defaults: defaults)
        store.markPlayed(Station(id: id, name: "B", url: "https://b.example"))
        try writeStations(#"[{"id":"\#(id)","name":"A","url":"https://a.example","enabled":false},{"id":"\#(id)","name":"B","url":"https://b.example"}]"#, into: base)
        store.loadStations()
        XCTAssertEqual(store.lastPlayed?.name, "B")
        XCTAssertEqual(store.stations.last?.id, id)
        XCTAssertNotEqual(store.stations.first?.id, id)
        XCTAssertEqual(StationStore(directory: base, defaults: defaults).lastPlayed?.name, "B")
    }

    func testLoadingEmptyStationListDoesNotRestoreSeeds() throws {
        let base = tempBase()
        try writeStations("[]", into: base)
        XCTAssertTrue(StationStore(directory: base).stations.isEmpty)
    }

    private var tempDirs: [URL] = []

    override func tearDown() {
        super.tearDown()
        for url in tempDirs {
            try? FileManager.default.removeItem(at: url)
        }
        tempDirs.removeAll()
    }

    private func tempBase() -> URL {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("bm-store-\(UUID().uuidString)", isDirectory: true)
        tempDirs.append(dir)
        return dir
    }

    // Schreibt eine stations.json in den Unterordner, den StationStore.init erwartet.
    private func writeStations(_ json: String, into base: URL) throws {
        let dir = base.appendingPathComponent("BabyMucke", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        try Data(json.utf8).write(to: dir.appendingPathComponent("stations.json"))
    }

    private func importStations(_ stations: [Station], into store: StationStore,
                                from base: URL) throws {
        let file = base.appendingPathComponent("import-sync.json")
        try JSONEncoder().encode(stations).write(to: file)
        try store.importStations(fromFile: file)
    }

    // MARK: - Laden / Seed / Migration

    func testFreshDirSeedsNonEmpty() {
        // Ohne vorhandene Liste werden die gebuendelten Seeds geladen.
        let store = StationStore(directory: tempBase())
        XCTAssertFalse(store.stations.isEmpty)
    }

    func testEditedListIsPreserved() throws {
        let base = tempBase()
        try writeStations(#"[{"name":"Eins","url":"http://a"},{"name":"Zwei","url":"http://b"}]"#, into: base)
        let store = StationStore(directory: base)
        // Eine bearbeitete (nicht-Demo-)Liste bleibt unveraendert.
        XCTAssertEqual(store.stations.map(\.name), ["Eins", "Zwei"])
    }

    func testLegacyDemoListIsMigrated() throws {
        let base = tempBase()
        let demo = StationStore.builtinDefaults.map { $0.toStation() }
        let json = String(decoding: try JSONEncoder().encode(demo), as: UTF8.self)
        try writeStations(json, into: base)
        let store = StationStore(directory: base)
        // Die unberuehrte 4-Sender-Demoliste wird durch die gebuendelten Seeds ersetzt.
        XCTAssertNotEqual(store.stations.map(\.name), StationStore.builtinDefaults.map(\.name))
    }

    func testEditedLegacyFlagsArePreserved() throws {
        let base = tempBase()
        var demo = StationStore.builtinDefaults.map { $0.toStation() }
        demo[0].enabled.toggle()
        let json = String(decoding: try JSONEncoder().encode(demo), as: UTF8.self)
        try writeStations(json, into: base)

        let store = StationStore(directory: base)
        XCTAssertEqual(store.stations, demo, "ein geänderter Aktiv-Status ist Nutzerdaten")
    }

    func testMissingIDsArePersistedOnce() throws {
        let base = tempBase()
        try writeStations(#"[{"name":"Eins","url":"http://eins.example"}]"#, into: base)

        let first = StationStore(directory: base)
        let firstID = try XCTUnwrap(first.stations.first?.id)
        let second = StationStore(directory: base)
        XCTAssertEqual(second.stations.first?.id, firstID)

        let data = try Data(contentsOf: second.stationsURL)
        let rows = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [[String: Any]])
        XCTAssertEqual(rows.first?["id"] as? String, firstID.uuidString)
    }

    func testIDMigrationWriteFailureKeepsLoadedStations() throws {
        let base = tempBase()
        let json = #"[{"name":"Eigener Sender","url":"https://own.example/live"}]"#
        try writeStations(json, into: base)
        let dir = base.appendingPathComponent("BabyMucke")
        try FileManager.default.setAttributes([.posixPermissions: 0o555], ofItemAtPath: dir.path)
        defer { try? FileManager.default.setAttributes([.posixPermissions: 0o755], ofItemAtPath: dir.path) }

        let store = StationStore(directory: base)
        XCTAssertEqual(store.stations.map(\.name), ["Eigener Sender"])
        XCTAssertEqual(try Data(contentsOf: store.stationsURL), Data(json.utf8))
        XCTAssertFalse(FileManager.default.fileExists(atPath: dir.appendingPathComponent("stations.json.bak").path))
    }

    func testFailedRecoveryBackupBlocksLaterStationWrites() throws {
        let base = tempBase()
        let original = "[{broken station data"
        try writeStations(original, into: base)
        let backup = base.appendingPathComponent("BabyMucke/stations.json.bak")
        try FileManager.default.createDirectory(at: backup, withIntermediateDirectories: true)
        try Data("keep".utf8).write(to: backup.appendingPathComponent("sentinel"))
        let store = StationStore(directory: base)
        try FileManager.default.removeItem(at: backup)
        let station = Station(name: "Neu", url: "https://new.example")

        XCTAssertThrowsError(try store.upsert(station))
        XCTAssertThrowsError(try store.delete(station))
        XCTAssertThrowsError(try importStations([station], into: store, from: base))
        store.saveStations()
        XCTAssertEqual(try Data(contentsOf: store.stationsURL), Data(original.utf8))
    }

    func testFailedStationReadBlocksLaterWrites() throws {
        let base = tempBase()
        let file = base.appendingPathComponent("BabyMucke/stations.json")
        try FileManager.default.createDirectory(at: file, withIntermediateDirectories: true)
        let store = StationStore(directory: base)
        try FileManager.default.removeItem(at: file)
        let original = Data("later recovered data".utf8)
        try original.write(to: file)

        XCTAssertThrowsError(try store.upsert(Station(name: "Neu", url: "https://new.example")))
        XCTAssertEqual(try Data(contentsOf: file), original)
    }

    func testImportBackupFailureKeepsOriginalStations() throws {
        let base = tempBase()
        let store = StationStore(directory: base)
        let original = try Data(contentsOf: store.stationsURL)
        let originalStations = store.stations
        let backup = store.dir.appendingPathComponent("stations.backup.json")
        try FileManager.default.createDirectory(at: backup, withIntermediateDirectories: true)
        try Data("keep".utf8).write(to: backup.appendingPathComponent("sentinel"))

        XCTAssertThrowsError(try importStations([Station(name: "Neu", url: "https://new.example")], into: store, from: base))
        XCTAssertEqual(store.stations, originalStations)
        XCTAssertEqual(try Data(contentsOf: store.stationsURL), original)
    }

    // MARK: - Wiedergabe-Auswahl

    func testDefaultStationSkipsDisabledFavorite() {
        let suiteName = "BabyMuckeTests.default.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }
        let store = StationStore(directory: tempBase(), defaults: defaults)
        let disabledFavorite = Station(
            name: "Aus", url: "http://invalid/disabled", enabled: false, favorite: true
        )
        let enabled = Station(name: "An", url: "http://invalid/enabled")
        store.stations = [disabledFavorite, enabled]
        store.markPlayed(disabledFavorite)

        XCTAssertEqual(store.defaultStation?.id, enabled.id)

        let activeFavorite = Station(name: "Favorit", url: "https://radio.example", favorite: true)
        store.stations.append(activeFavorite)
        XCTAssertEqual(store.defaultStation?.id, activeFavorite.id)
        store.markPlayed(enabled)
        XCTAssertEqual(store.defaultStation?.id, enabled.id)
    }

    func testDeleteCurrentStopsAndClearsWithoutActiveFallback() throws {
        let store = StationStore(directory: tempBase())
        let deleted = Station(name: "Gelöscht", url: "http://invalid/deleted")
        store.stations = [deleted]
        let player = PlayerFake()
        player.currentStation = deleted

        try store.delete(deleted)
        StationListSynchronizer.synchronize(store: store, player: player)

        XCTAssertEqual(player.stopAndClearCount, 1)
        XCTAssertNil(player.currentStation)
        XCTAssertTrue(player.selectedStations.isEmpty)
    }

    func testImportReplacesOrphanWithEnabledDefault() throws {
        let base = tempBase()
        let store = StationStore(directory: base)
        let old = Station(name: "Alt", url: "http://invalid/old")
        store.stations = [old]
        let disabledFavorite = Station(
            name: "Aus", url: "http://invalid/disabled", enabled: false, favorite: true
        )
        let enabled = Station(name: "An", url: "http://invalid/enabled")
        let player = PlayerFake()
        player.currentStation = old

        try importStations([disabledFavorite, enabled], into: store, from: base)
        StationListSynchronizer.synchronize(store: store, player: player)

        XCTAssertEqual(player.stopAndClearCount, 1)
        XCTAssertEqual(player.currentStation?.id, enabled.id)
        XCTAssertEqual(player.selectedStations.map(\.id), [enabled.id])
    }

    func testImportWithOnlyDisabledStationsStopsAndClearsOrphan() throws {
        let base = tempBase()
        let store = StationStore(directory: base)
        let old = Station(name: "Alt", url: "http://invalid/old")
        store.stations = [old]
        let player = PlayerFake()
        player.currentStation = old
        let disabled = Station(
            name: "Aus", url: "http://invalid/disabled", enabled: false, favorite: true
        )

        try importStations([disabled], into: store, from: base)
        StationListSynchronizer.synchronize(store: store, player: player)

        XCTAssertEqual(player.stopAndClearCount, 1)
        XCTAssertNil(player.currentStation)
        XCTAssertTrue(player.selectedStations.isEmpty)
    }

    func testImportRefreshesStillEnabledCurrentStation() throws {
        let base = tempBase()
        let store = StationStore(directory: base)
        let id = UUID()
        let old = Station(id: id, name: "Alt", url: "http://invalid/old")
        let imported = Station(id: id, name: "Neu", url: "http://invalid/new")
        store.stations = [old]
        let player = PlayerFake()
        player.currentStation = old

        try importStations([imported], into: store, from: base)
        StationListSynchronizer.synchronize(store: store, player: player)

        XCTAssertEqual(player.stopAndClearCount, 0)
        XCTAssertTrue(player.selectedStations.isEmpty)
        XCTAssertEqual(player.refreshedStations, [imported])
        XCTAssertEqual(player.currentStation, imported)
    }

    // MARK: - Import / Normalisierung

    func testImportReplacesStations() throws {
        let base = tempBase()
        let store = StationStore(directory: base)
        let file = base.appendingPathComponent("import.json")
        try Data(#"[{"name":"Imported","url":"http://x"}]"#.utf8).write(to: file)
        try store.importStations(fromFile: file)
        XCTAssertEqual(store.stations.map(\.name), ["Imported"])
    }

    func testImportDeduplicatesDuplicateIDs() throws {
        let base = tempBase()
        let store = StationStore(directory: base)
        let id = UUID().uuidString
        let json = #"[{"id":"\#(id)","name":"A","url":"http://a"},{"id":"\#(id)","name":"B","url":"http://b"}]"#
        let file = base.appendingPathComponent("dup.json")
        try Data(json.utf8).write(to: file)
        try store.importStations(fromFile: file)
        XCTAssertEqual(store.stations.count, 2)
        XCTAssertNotEqual(store.stations[0].id, store.stations[1].id)
    }

    func testImportTrimsAndDropsInvalid() throws {
        let base = tempBase()
        let store = StationStore(directory: base)
        let json = #"[{"name":"  Sauber  ","url":"  http://x  "},{"name":"","url":"http://y"}]"#
        let file = base.appendingPathComponent("mix.json")
        try Data(json.utf8).write(to: file)
        try store.importStations(fromFile: file)
        XCTAssertEqual(store.stations.count, 1)
        XCTAssertEqual(store.stations[0].name, "Sauber")
        XCTAssertEqual(store.stations[0].url, "http://x")
    }

    func testImportThrowsWhenAllInvalid() throws {
        let base = tempBase()
        let store = StationStore(directory: base)
        let file = base.appendingPathComponent("empty.json")
        try Data(#"[{"name":"","url":""}]"#.utf8).write(to: file)
        XCTAssertThrowsError(try store.importStations(fromFile: file))
    }

    // MARK: - Review-Funde 2026-08-21

    func testCorruptFileIsReplacedOnDisk() throws {
        let base = tempBase()
        try writeStations("das ist kein JSON", into: base)

        let first = StationStore(directory: base)
        XCTAssertFalse(first.stations.isEmpty)
        let firstIDs = first.stations.map(\.id)

        // Die beschaedigte Datei muss ERSETZT sein: Ein zweiter Start darf nicht
        // erneut in den Fehlerzweig laufen und neue UUIDs vergeben — sonst
        // passte `lastPlayedStationID` nach jedem Neustart zu keinem Sender.
        let bak = base.appendingPathComponent("BabyMucke/stations.json.bak")
        XCTAssertTrue(FileManager.default.fileExists(atPath: bak.path))
        let second = StationStore(directory: base)
        XCTAssertEqual(second.stations.map(\.id), firstIDs)
    }

    func testImportKeepsPreviousListWhenWritingFails() throws {
        let base = tempBase()
        try writeStations(#"[{"name":"Alt","url":"http://alt.example/stream"}]"#, into: base)
        let store = StationStore(directory: base)
        XCTAssertEqual(store.stations.map(\.name), ["Alt"])

        // Schreiben unmoeglich machen: Die Datei durch ein Verzeichnis ersetzen.
        let target = base.appendingPathComponent("BabyMucke/stations.json")
        try FileManager.default.removeItem(at: target)
        try FileManager.default.createDirectory(at: target, withIntermediateDirectories: true)

        let neu = Station(name: "Neu", url: "http://neu.example/stream")
        XCTAssertThrowsError(try importStations([neu], into: store, from: base))
        // Kein halber Zustand: Die Oberflaeche darf keinen Import bestaetigen,
        // der nach dem naechsten Start wieder weg waere.
        XCTAssertEqual(store.stations.map(\.name), ["Alt"])
    }

    func testUpsertAndDeleteRollBackWhenWritingFails() throws {
        let base = tempBase()
        let suiteName = "BabyMuckeTests.write-failure.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }
        try writeStations(#"[{"name":"Alt","url":"http://alt.example"}]"#, into: base)
        let store = StationStore(directory: base, defaults: defaults)
        let original = try XCTUnwrap(store.stations.first)
        store.markPlayed(original)

        try FileManager.default.removeItem(at: store.stationsURL)
        try FileManager.default.createDirectory(at: store.stationsURL, withIntermediateDirectories: true)

        XCTAssertThrowsError(try store.upsert(Station(name: "Neu", url: "http://neu.example")))
        XCTAssertEqual(store.stations, [original])
        XCTAssertThrowsError(try store.delete(original))
        XCTAssertEqual(store.stations, [original])
        XCTAssertEqual(store.lastPlayed?.id, original.id)
    }

    func testImportRejectsHostlessURLs() throws {
        let base = tempBase()
        let store = StationStore(directory: base)
        let file = base.appendingPathComponent("hostless.json")
        try Data(#"[{"name":"Kaputt","url":"https://"},{"name":"Auch","url":"https:foo"},{"name":"Und","url":"http:/kaputt"}]"#.utf8)
            .write(to: file)
        XCTAssertThrowsError(try store.importStations(fromFile: file))
    }

    func testStationURLRequiresHost() {
        // Foundation akzeptiert diese drei Formen, alle haben keinen Host.
        XCTAssertFalse(StationURL.isPlayable("https://"))
        XCTAssertFalse(StationURL.isPlayable("https:foo"))
        XCTAssertFalse(StationURL.isPlayable("http:/kaputt"))
        XCTAssertFalse(StationURL.isPlayable("ftp://host/stream"))
        XCTAssertFalse(StationURL.isPlayable("   "))
        XCTAssertTrue(StationURL.isPlayable("http://a.example/stream"))
        XCTAssertTrue(StationURL.isPlayable(" https://b.example:8000/live "))
        XCTAssertFalse(StationURL.isPlayable("https://b.example:0/live"))
        XCTAssertFalse(StationURL.isPlayable("https://b.example:65536/live"))
        XCTAssertTrue(StationURL.isPlayable("https://b.example:65535/live"))
    }

    func testICYSessionRegistryRejectsLateResponsesAndCompletions() {
        let firstSession = URLSession(configuration: .ephemeral)
        let secondSession = URLSession(configuration: .ephemeral)
        defer {
            firstSession.invalidateAndCancel()
            secondSession.invalidateAndCancel()
        }
        let first = firstSession.dataTask(with: URL(string: "https://first.example")!)
        let second = secondSession.dataTask(with: URL(string: "https://second.example")!)
        XCTAssertEqual(first.taskIdentifier, second.taskIdentifier)
        var received: [String] = []
        var registry = ICYSessionRegistry()
        registry.register(task: first) { received.append("A:\($0)") }
        registry.register(task: second) { received.append("B:\($0)") }

        XCTAssertNil(registry.handlerForResponse(task: first))
        registry.complete(task: first)
        registry.handlerForResponse(task: second)?("Titel")
        XCTAssertEqual(received, ["B:Titel"])

        registry.complete(task: second)
        XCTAssertNil(registry.handlerForResponse(task: second))
    }
}
