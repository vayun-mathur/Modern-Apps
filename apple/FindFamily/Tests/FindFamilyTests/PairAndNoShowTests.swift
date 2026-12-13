import XCTest
@testable import FindFamily

final class PairAndNoShowTests: XCTestCase {
    func testPairVerdicts() {
        XCTAssertEqual(PairAuth.checkInbound(expected: nil, incoming: "x"), .acceptPin)
        XCTAssertEqual(PairAuth.checkInbound(expected: nil, incoming: nil), .acceptLegacy)
        XCTAssertEqual(PairAuth.checkInbound(expected: "x", incoming: "x"), .acceptMatch)
        XCTAssertEqual(PairAuth.checkInbound(expected: "x", incoming: "y"), .dropMismatch)
        XCTAssertEqual(PairAuth.checkInbound(expected: "x", incoming: nil), .dropMissing)
    }

    func testPairIdShape() {
        let id = PairAuth.generatePairId()
        XCTAssertEqual(id.count, 22) // 16 bytes, base64url unpadded
        XCTAssertFalse(id.contains("="))
    }

    func testNoShowDueAndArrival() {
        let t = Date(timeIntervalSince1970: 1_000_000)
        let alert = NoShowAlert(id: 1, watchedUserId: 2, waypointId: nil,
                                expectedAt: t, graceSeconds: 900, fired: false, oneShot: true)
        XCTAssertFalse(NoShowPolicy.shouldFire(alert, now: t, arrived: false))
        XCTAssertTrue(NoShowPolicy.shouldFire(alert, now: t.addingTimeInterval(900), arrived: false))
        XCTAssertFalse(NoShowPolicy.shouldFire(alert, now: t.addingTimeInterval(900), arrived: true))
        let fix = LocationValue(id: 1, userid: 2, coord: Coord(0, 0), speed: 0, acc: 10,
                                timestamp: t.addingTimeInterval(60), battery: 50)
        XCTAssertTrue(NoShowPolicy.hasArrived(alert, fix: fix, waypoint: nil))
    }

    func testCanonicalInviteHost() {
        XCTAssertTrue(Networking.shared.inviteLink().hasPrefix("https://maproj.org/ff/share#id="))
    }
}
