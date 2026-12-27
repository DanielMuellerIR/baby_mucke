import XCTest
@testable import BabyMucke

// Testet die toleranten Codable-Decoder von Station und SeedStation.
// Handgepflegte JSON-Dateien duerfen Felder weglassen, ohne dass die ganze
// Liste unbrauchbar wird — genau das wird hier abgesichert.
final class StationDecodingTests: XCTestCase {

    private func decodeStations(_ json: String) throws -> [Station] {
        try JSONDecoder().decode([Station].self, from: Data(json.utf8))
    }

    func testStationFillsDefaultsForMissingFields() throws {
        let list = try decodeStations(#"[{"name":"WDR 5","url":"http://example/stream"}]"#)
        XCTAssertEqual(list.count, 1)
        let s = list[0]
        XCTAssertEqual(s.name, "WDR 5")
        XCTAssertEqual(s.url, "http://example/stream")
        XCTAssertTrue(s.enabled)        // Default true
        XCTAssertFalse(s.favorite)      // Default false
    }

    func testStationPreservesExplicitFields() throws {
        let uuid = UUID()
        let json = #"[{"id":"\#(uuid.uuidString)","name":"X","url":"u","enabled":false,"favorite":true}]"#
        let s = try decodeStations(json)[0]
        XCTAssertEqual(s.id, uuid)
        XCTAssertFalse(s.enabled)
        XCTAssertTrue(s.favorite)
    }

    func testStationDecodeFailsWithoutName() {
        // name und url sind Pflicht; fehlt name, muss das Dekodieren werfen.
        XCTAssertThrowsError(try decodeStations(#"[{"url":"u"}]"#))
    }

    func testStationGetsFreshIDWhenMissing() throws {
        // Ohne id wird je Eintrag eine frische, eindeutige UUID vergeben.
        let list = try decodeStations(#"[{"name":"X","url":"u1"},{"name":"Y","url":"u2"}]"#)
        XCTAssertEqual(list.count, 2)
        XCTAssertNotEqual(list[0].id, UUID(uuidString: "00000000-0000-0000-0000-000000000000"))
        XCTAssertNotEqual(list[1].id, UUID(uuidString: "00000000-0000-0000-0000-000000000000"))
        XCTAssertNotEqual(list[0].id, list[1].id)
    }

    func testSeedStationDefaultsAndToStation() throws {
        let seeds = try JSONDecoder().decode([SeedStation].self,
                                              from: Data(#"[{"name":"Seed","url":"http://seed/stream"}]"#.utf8))
        XCTAssertEqual(seeds.count, 1)
        XCTAssertTrue(seeds[0].enabled)
        XCTAssertFalse(seeds[0].favorite)

        let station = seeds[0].toStation()
        XCTAssertEqual(station.name, "Seed")
        XCTAssertEqual(station.url, "http://seed/stream")
        XCTAssertTrue(station.enabled)
    }
    func testICYDecodesLatin1WithoutMistakingUmlautsForJapanese() throws {
        for title in ["Die Ärzte - Männer sind Schweine", "Größe für Mädchen"] {
            let bytes = try XCTUnwrap(title.data(using: .isoLatin1))
            XCTAssertEqual(ICYMetadataReader.decodeICY(Array(bytes)), title)
        }
    }

    func testICYDecodesCyrillicAndJapaneseFixtures() throws {
        for (title, encoding) in [("Кино - Группа крови", CFStringEncodings.windowsCyrillic),
                                  ("坂本龍一 - 戦場のメリークリスマス", CFStringEncodings.dosJapanese)] {
            let nsEncoding = CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(encoding.rawValue))
            let bytes = try XCTUnwrap(title.data(using: String.Encoding(rawValue: nsEncoding)))
            XCTAssertEqual(ICYMetadataReader.decodeICY(Array(bytes)), title)
        }
        let short = [UInt8](arrayLiteral: 0x93, 0x8C, 0x8B, 0x9E)
        XCTAssertEqual(ICYMetadataReader.decodeICY(short, charset: "Shift_JIS"), "東京")
    }

}

extension StationDecodingTests {
    func testSharedICYExamples() throws {
        struct Example: Decodable {
            let bytes: [UInt8]
            let charset: String?
            let title: String
        }
        let url = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "icy", withExtension: "json"))
        let cases = try JSONDecoder().decode([Example].self, from: Data(contentsOf: url))
        XCTAssertFalse(cases.isEmpty)
        for example in cases {
            XCTAssertEqual(ICYMetadataReader.decodeICY(example.bytes, charset: example.charset), example.title)
        }
    }
}
