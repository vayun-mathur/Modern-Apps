import Foundation
import XCTest
@testable import FindFamilyLocationCore

final class WifiAnchorPolicyTests: XCTestCase {
    private let baseDate = Date(timeIntervalSince1970: 1_766_000_000)
    private let homeLat = 37.7749
    private let homeLon = -122.4194
    private let homeBssid = "AA:BB:CC:DD:EE:01"
    private let officeBssid = "AA:BB:CC:DD:EE:02"

    private func northOf(_ meters: Double) -> Double {
        homeLat + meters / 111_195.0
    }

    private func sample(
        lat: Double? = nil,
        lon: Double? = nil,
        acc: Double? = 12,
        speed: Double? = 0,
        speedAcc: Double? = 0.5,
        at: TimeInterval
    ) -> FixSample {
        FixSample(
            latitude: lat ?? homeLat,
            longitude: lon ?? homeLon,
            accuracyMeters: acc,
            speedMetersPerSecond: speed,
            speedAccuracyMetersPerSecond: speedAcc,
            monotonicSeconds: at
        )
    }

    private func confirmedHomePolicy() -> WifiAnchorPolicy {
        var policy = WifiAnchorPolicy()
        policy.setConnectedBssid(homeBssid, at: 0)
        XCTAssertEqual(policy.filter(sample(acc: 15, at: 10), nowMonotonic: 10), .passThrough)
        XCTAssertEqual(policy.filter(sample(lat: northOf(5), acc: 10, at: 20), nowMonotonic: 20), .passThrough)
        XCTAssertTrue(policy.anchor(for: homeBssid)?.isConfirmed == true)
        return policy
    }

    func testNormalizeBssidHandlesIosSingleDigitOctetsAndRejectsSentinels() {
        XCTAssertEqual(WifiAnchorPolicy.normalizeBssid("  AA:BB:CC:DD:EE:01 "), "aa:bb:cc:dd:ee:01")
        // iOS NEHotspotNetwork strips leading zeros in octets.
        XCTAssertEqual(WifiAnchorPolicy.normalizeBssid("0:1A:2:3:4c:f"), "00:1a:02:03:4c:0f")
        // Locally administered unicast AP (mesh router virtual BSSID) is accepted.
        XCTAssertEqual(WifiAnchorPolicy.normalizeBssid("06:11:22:33:44:55"), "06:11:22:33:44:55")

        XCTAssertNil(WifiAnchorPolicy.normalizeBssid(nil))
        XCTAssertNil(WifiAnchorPolicy.normalizeBssid(""))
        XCTAssertNil(WifiAnchorPolicy.normalizeBssid("00:00:00:00:00:00"))
        XCTAssertNil(WifiAnchorPolicy.normalizeBssid("0:0:0:0:0:0"))
        XCTAssertNil(WifiAnchorPolicy.normalizeBssid("02:00:00:00:00:00"))
        XCTAssertNil(WifiAnchorPolicy.normalizeBssid("2:0:0:0:0:0"))
        XCTAssertNil(WifiAnchorPolicy.normalizeBssid("ff:ff:ff:ff:ff:ff"))
        XCTAssertNil(WifiAnchorPolicy.normalizeBssid("01:00:5e:00:00:01"))
        XCTAssertNil(WifiAnchorPolicy.normalizeBssid("aa:bb:cc:dd:ee"))
        XCTAssertNil(WifiAnchorPolicy.normalizeBssid("zz:bb:cc:dd:ee:01"))
    }

    func testLearningRequiresTwoConsistentSettledFixesAndRefinesAccuracy() {
        var policy = WifiAnchorPolicy()
        policy.setConnectedBssid(homeBssid, at: 0)

        // Coarse (> 50 m) or moving fixes do not seed an anchor.
        XCTAssertEqual(policy.filter(sample(acc: 80, at: 1), nowMonotonic: 1), .passThrough)
        XCTAssertNil(policy.anchor(for: homeBssid))
        XCTAssertEqual(policy.filter(sample(acc: 10, speed: 8, at: 2), nowMonotonic: 2), .passThrough)
        XCTAssertNil(policy.anchor(for: homeBssid))

        // First good fix seeds an unconfirmed anchor.
        _ = policy.filter(sample(lat: homeLat, acc: 40, at: 10), nowMonotonic: 10)
        XCTAssertEqual(policy.anchor(for: homeBssid)?.confirmedFixes, 1)
        XCTAssertEqual(policy.anchor(for: homeBssid)?.isConfirmed, false)

        // Far second fix replaces the unconfirmed seed instead of confirming.
        _ = policy.filter(sample(lat: northOf(200), acc: 30, at: 20), nowMonotonic: 20)
        XCTAssertEqual(policy.anchor(for: homeBssid)?.confirmedFixes, 1)

        // Consistent sharper fix within 40 m confirms and refines toward the sharper fix.
        let sharpLat = northOf(210)
        _ = policy.filter(sample(lat: sharpLat, acc: 8, at: 30), nowMonotonic: 30)
        guard let confirmed = policy.anchor(for: homeBssid) else {
            return XCTFail("Expected confirmed anchor")
        }
        XCTAssertTrue(confirmed.isConfirmed)
        XCTAssertEqual(confirmed.confirmedFixes, 2)
        XCTAssertEqual(confirmed.accuracyMeters, 8)
        XCTAssertLessThan(abs(confirmed.latitude - sharpLat), abs(confirmed.latitude - northOf(200)))
    }

    func testSuppressesIndoorSpikesWhilePassingNormalJitter() {
        var policy = confirmedHomePolicy()

        // Normal jitter inside 35 m passes through and refines anchor.
        XCTAssertEqual(policy.filter(sample(lat: northOf(15), acc: 12, at: 30), nowMonotonic: 30), .passThrough)
        XCTAssertEqual(policy.anchor(for: homeBssid)?.confirmedFixes, 3)

        // 120 m indoor jump is suppressed.
        if case .suppressed = policy.filter(sample(lat: northOf(120), acc: 35, at: 40), nowMonotonic: 40) {
            // expected
        } else {
            XCTFail("Expected 120 m indoor jump to be suppressed")
        }

        // 2 km coarse cell-tower jump is suppressed.
        if case .suppressed = policy.filter(sample(lat: northOf(2000), acc: 600, at: 50), nowMonotonic: 50) {
            // expected
        } else {
            XCTFail("Expected 2 km coarse jump to be suppressed")
        }

        // Isolated speed glitch at anchor is suppressed.
        if case .suppressed = policy.filter(sample(lat: homeLat, acc: 15, speed: 8, at: 60), nowMonotonic: 60) {
            // expected
        } else {
            XCTFail("Expected isolated speed glitch to be suppressed")
        }

        // Isolated 250 m sharp spike followed by a settled fix stays anchored.
        if case .suppressed = policy.filter(sample(lat: northOf(250), acc: 20, at: 70), nowMonotonic: 70) {
            // expected
        } else {
            XCTFail("Expected isolated 250 m spike to be suppressed")
        }
        XCTAssertEqual(policy.filter(sample(lat: northOf(4), acc: 10, at: 80), nowMonotonic: 80), .passThrough)
        XCTAssertFalse(policy.isMobileBssid(homeBssid))
    }

    func testMobileHotspotEscapeStreakEvictsAnchorAndMarksBssidMobile() {
        var policy = confirmedHomePolicy()

        // 3 consecutive good-accuracy fixes > 150 m away escape on the 3rd fix.
        guard case .suppressed = policy.filter(sample(lat: northOf(180), acc: 20, at: 30), nowMonotonic: 30) else {
            return XCTFail("Expected fix 1 to be suppressed")
        }
        guard case .suppressed = policy.filter(sample(lat: northOf(240), acc: 20, at: 40), nowMonotonic: 40) else {
            return XCTFail("Expected fix 2 to be suppressed")
        }
        XCTAssertEqual(policy.filter(sample(lat: northOf(310), acc: 20, at: 50), nowMonotonic: 50), .passThrough)
        XCTAssertTrue(policy.isMobileBssid(homeBssid))
        XCTAssertNil(policy.anchor(for: homeBssid))

        // Stopped hotspot stays marked mobile for the session and never re-learns an anchor.
        XCTAssertEqual(policy.filter(sample(lat: northOf(310), acc: 8, at: 60), nowMonotonic: 60), .passThrough)
        XCTAssertEqual(policy.filter(sample(lat: northOf(310), acc: 8, at: 70), nowMonotonic: 70), .passThrough)
        XCTAssertNil(policy.anchor(for: homeBssid))
    }

    func testCarAndTrainWifiEscapeWhileBadIndoorCentroidStaysSuppressed() {
        // Car Wi-Fi: 3 consecutive fast fixes (> 2.5 m/s) escape even while BSSID callback re-fires.
        var carPolicy = confirmedHomePolicy()
        guard case .suppressed = carPolicy.filter(sample(lat: northOf(15), acc: 15, speed: 6, at: 30), nowMonotonic: 30) else {
            return XCTFail("Expected fast fix 1 suppressed")
        }
        carPolicy.setConnectedBssid(homeBssid, at: 35)
        guard case .suppressed = carPolicy.filter(sample(lat: northOf(60), acc: 15, speed: 9, at: 40), nowMonotonic: 40) else {
            return XCTFail("Expected fast fix 2 suppressed")
        }
        XCTAssertEqual(carPolicy.filter(sample(lat: northOf(120), acc: 15, speed: 12, at: 50), nowMonotonic: 50), .passThrough)
        XCTAssertTrue(carPolicy.isMobileBssid(homeBssid))

        // Stationary bad indoor centroid (75 m acc stuck at 200 m) never escapes.
        var centroidPolicy = confirmedHomePolicy()
        for i in 1...4 {
            let t = TimeInterval(i * 20) + 20
            guard case .suppressed = centroidPolicy.filter(
                sample(lat: northOf(200), acc: 75, speed: 0, at: t),
                nowMonotonic: t
            ) else {
                return XCTFail("Expected stationary bad centroid to stay suppressed")
            }
        }
        XCTAssertFalse(centroidPolicy.isMobileBssid(homeBssid))

        // Progressively moving train Wi-Fi (70 m acc, no speed) escapes on 3rd fix.
        var trainPolicy = confirmedHomePolicy()
        guard case .suppressed = trainPolicy.filter(sample(lat: northOf(250), acc: 70, speed: nil, at: 30), nowMonotonic: 30) else {
            return XCTFail("Expected train fix 1 suppressed")
        }
        guard case .suppressed = trainPolicy.filter(sample(lat: northOf(600), acc: 70, speed: nil, at: 50), nowMonotonic: 50) else {
            return XCTFail("Expected train fix 2 suppressed")
        }
        XCTAssertEqual(trainPolicy.filter(sample(lat: northOf(1100), acc: 70, speed: nil, at: 70), nowMonotonic: 70), .passThrough)
        XCTAssertTrue(trainPolicy.isMobileBssid(homeBssid))
    }

    func testDisconnectSwitchAndLruEviction() {
        var policy = confirmedHomePolicy()

        // Disconnect immediately stops anchoring.
        policy.setConnectedBssid(nil, at: 30)
        XCTAssertEqual(policy.filter(sample(lat: northOf(200), acc: 40, at: 35), nowMonotonic: 35), .passThrough)

        // Switch to a different BSSID does not apply the old anchor.
        policy.setConnectedBssid(officeBssid, at: 40)
        XCTAssertEqual(policy.filter(sample(lat: northOf(5000), acc: 12, at: 45), nowMonotonic: 45), .passThrough)
        XCTAssertNotNil(policy.anchor(for: officeBssid))

        // LRU cache caps at maxAnchors (64) and evicts least recently used.
        var lru = WifiAnchorPolicy()
        let total = WifiAnchorPolicy.maxAnchors + 4
        for i in 0..<total {
            let bssid = String(format: "aa:bb:cc:dd:00:%02x", i)
            lru.setConnectedBssid(bssid, at: TimeInterval(i))
            _ = lru.filter(sample(at: TimeInterval(i + 1)), nowMonotonic: TimeInterval(i + 1))
        }
        XCTAssertEqual(lru.anchorCount, WifiAnchorPolicy.maxAnchors)
        XCTAssertNil(lru.anchor(for: "aa:bb:cc:dd:00:00"))
        XCTAssertNil(lru.anchor(for: "aa:bb:cc:dd:00:03"))
        XCTAssertNotNil(lru.anchor(for: "aa:bb:cc:dd:00:04"))
    }

    func testLocationEngineSuppressesIndoorDriftAndAllowsHotspotEscape() {
        var engine = LocationEngine()
        let t0 = baseDate

        // Start sharing in background with Always auth and connected home Wi-Fi.
        _ = engine.reconfigure(
            isSharing: true, authorization: .always, isForeground: false,
            lowPowerMode: false, isCharging: false, nowMonotonic: 100
        )
        engine.setConnectedWifiBssid(homeBssid, at: 100)

        // Two settled fixes confirm the home Wi-Fi anchor.
        let fix1 = FixCandidate(latitude: homeLat, longitude: homeLon, accuracyMeters: 12, speedMetersPerSecond: 0, speedAccuracyMetersPerSecond: 0.5, measuredAt: t0, monotonicSeconds: 102)
        let raw1 = sample(lat: homeLat, acc: 12, at: 102)
        _ = engine.onLocationFix(fix1, rawSample: raw1, now: t0, nowMonotonic: 102)

        let fix2 = FixCandidate(latitude: northOf(4), longitude: homeLon, accuracyMeters: 10, speedMetersPerSecond: 0, speedAccuracyMetersPerSecond: 0.5, measuredAt: t0.addingTimeInterval(10), monotonicSeconds: 112)
        let raw2 = sample(lat: northOf(4), acc: 10, at: 112)
        _ = engine.onLocationFix(fix2, rawSample: raw2, now: t0.addingTimeInterval(10), nowMonotonic: 112)
        XCTAssertTrue(engine.wifiAnchor.anchor(for: homeBssid)?.isConfirmed == true)

        // Settle into stationaryBackground after 4+ min.
        let stillTick = engine.onHeartbeatTick(
            battery: 85, targetIds: [1], now: t0.addingTimeInterval(320), nowMonotonic: 420
        )
        XCTAssertEqual(stillTick.plan.mode, .stationaryBackground)
        XCTAssertFalse(engine.motion.isMoving)

        // Indoor 250 m jump arrives while still on home Wi-Fi -> suppressed!
        // MovementDetector stays stationary, plan stays stationaryBackground, heldFix doesn't jump to 250 m!
        let jumpTime = t0.addingTimeInterval(330)
        let jumpCandidate = FixCandidate(
            latitude: northOf(250), longitude: homeLon, accuracyMeters: 45,
            speedMetersPerSecond: 0, speedAccuracyMetersPerSecond: 0.5,
            measuredAt: jumpTime, monotonicSeconds: 430
        )
        let jumpRaw = sample(lat: northOf(250), acc: 45, at: 430)
        let afterJump = engine.onLocationFix(jumpCandidate, rawSample: jumpRaw, now: jumpTime, nowMonotonic: 430)
        XCTAssertFalse(engine.motion.isMoving)
        XCTAssertEqual(afterJump.plan.mode, .stationaryBackground)
        XCTAssertLessThan(
            FixPolicy.haversineMeters(
                lat1: homeLat, lon1: homeLon,
                lat2: engine.heldFix?.latitude ?? 0, lon2: engine.heldFix?.longitude ?? 0
            ),
            20.0
        )

        // Now simulate a mobile hotspot driving away: 3 consecutive fast/far fixes break out!
        for step in 1...3 {
            let mt = TimeInterval(440 + step * 10)
            let dt = t0.addingTimeInterval(340 + TimeInterval(step * 10))
            let dist = Double(step) * 200.0
            let c = FixCandidate(
                latitude: northOf(dist), longitude: homeLon, accuracyMeters: 15,
                speedMetersPerSecond: 10, speedAccuracyMetersPerSecond: 1,
                measuredAt: dt, monotonicSeconds: mt
            )
            let r = sample(lat: northOf(dist), acc: 15, speed: 10, speedAcc: 1, at: mt)
            _ = engine.onLocationFix(c, rawSample: r, now: dt, nowMonotonic: mt)
        }
        XCTAssertTrue(engine.wifiAnchor.isMobileBssid(homeBssid))
        XCTAssertTrue(engine.motion.isMoving)
        XCTAssertEqual(engine.currentPlan.mode, .activeMoving)
        XCTAssertGreaterThan(
            FixPolicy.haversineMeters(
                lat1: homeLat, lon1: homeLon,
                lat2: engine.heldFix?.latitude ?? 0, lon2: engine.heldFix?.longitude ?? 0
            ),
            500.0
        )
    }
}
