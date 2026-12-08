import XCTest
@testable import BabyMucke

@MainActor
final class RadioPlayerTests: XCTestCase {
    func testDisabledStationDoesNotRecordPlayback() {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("bm-disabled-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let player = RadioPlayer(history: SongHistory(directory: directory), remoteCommands: nil)
        let station = Station(name: "Aus", url: "https://example.invalid/fixture", enabled: false)
        var started = false
        player.togglePlayback(fallbackStation: station) { _ in started = true }
        XCTAssertFalse(started)
        XCTAssertFalse(player.isPlaybackActive)
    }

    func testToggleStopsLoadingAndKeepsTheSelectedStation() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("bm-player-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let player = RadioPlayer(history: SongHistory(directory: directory), remoteCommands: nil)
        let station = Station(name: "Test", url: "https://example.invalid/radio.m3u")
        let fallback = Station(name: "Ersatz", url: "https://example.invalid/another.m3u")
        var started: [Station.ID] = []

        player.togglePlayback(fallbackStation: station) { started.append($0.id) }
        XCTAssertTrue(player.isLoading)
        XCTAssertFalse(player.isPlaying)

        // Beide Aktionen laufen synchron, bevor der Playlist-Task anlaufen kann.
        player.togglePlayback(fallbackStation: fallback) { started.append($0.id) }
        XCTAssertFalse(player.isPlaybackActive)
        XCTAssertEqual(player.currentStation?.id, station.id)
        XCTAssertEqual(started, [station.id])
    }
}
