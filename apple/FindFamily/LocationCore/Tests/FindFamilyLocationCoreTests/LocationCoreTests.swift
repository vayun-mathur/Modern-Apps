import Foundation
import XCTest
@testable import FindFamilyLocationCore

final class LocationCoreTests: XCTestCase {
    private let baseDate = Date(timeIntervalSince1970: 1_766_000_000)
    private let homeLat = 37.7749
    private let homeLon = -122.4194

    private func northOf(_ meters: Double, from lat: Double? = nil) -> Double {
        (lat ?? homeLat) + meters / 111_195.0
    }

    // MARK: - FixPolicy & BurstCaptureWindow

    func testFixPolicyRejectsInvalidCoordsNullIslandNegativeAndCoarseAccuracy() {
        XCTAssertTrue(FixPolicy.isAcceptableFix(lat: homeLat, lon: homeLon, accuracyMeters: 15))
        XCTAssertTrue(FixPolicy.isAcceptableFix(lat: -90, lon: 180, accuracyMeters: 100))
        XCTAssertFalse(FixPolicy.isAcceptableFix(lat: 0, lon: 0, accuracyMeters: 5))
        XCTAssertFalse(FixPolicy.isAcceptableFix(lat: 90.1, lon: 0, accuracyMeters: 5))
        XCTAssertFalse(FixPolicy.isAcceptableFix(lat: 0, lon: -180.1, accuracyMeters: 5))
        XCTAssertFalse(FixPolicy.isAcceptableFix(lat: .nan, lon: homeLon, accuracyMeters: 5))
        XCTAssertFalse(FixPolicy.isAcceptableFix(lat: homeLat, lon: .infinity, accuracyMeters: 5))
        XCTAssertFalse(FixPolicy.isAcceptableFix(lat: homeLat, lon: homeLon, accuracyMeters: nil))
        XCTAssertFalse(FixPolicy.isAcceptableFix(lat: homeLat, lon: homeLon, accuracyMeters: -1))
        XCTAssertFalse(FixPolicy.isAcceptableFix(lat: homeLat, lon: homeLon, accuracyMeters: 100.1))
        XCTAssertFalse(FixPolicy.isAcceptableFix(lat: homeLat, lon: homeLon, accuracyMeters: .nan))
    }

    func testFixPolicyRejectsStaleFixesAndImplausibleAccuracyJumps() {
        let now = baseDate
        let held = FixCandidate(
            latitude: homeLat,
            longitude: homeLon,
            accuracyMeters: 8,
            measuredAt: now,
            monotonicSeconds: 100
        )
        XCTAssertTrue(FixPolicy.shouldAcceptFix(candidate: held, held: nil, now: now))

        // Stale incoming fix (> 120 s old) is rejected even with no held fix.
        let stale = FixCandidate(
            latitude: homeLat,
            longitude: homeLon,
            accuracyMeters: 5,
            measuredAt: now.addingTimeInterval(-121),
            monotonicSeconds: 101
        )
        XCTAssertFalse(FixPolicy.shouldAcceptFix(candidate: stale, held: nil, now: now))

        // Non-monotonic timestamp rejected even if sharper.
        let older = FixCandidate(
            latitude: homeLat,
            longitude: homeLon,
            accuracyMeters: 2,
            measuredAt: now,
            monotonicSeconds: 99
        )
        XCTAssertFalse(FixPolicy.shouldAcceptFix(candidate: older, held: held, now: now))

        // Coarse accuracy jump at same spot (45 m <= 2 * (8 + 40) = 96 m) is rejected.
        let coarseJitter = FixCandidate(
            latitude: northOf(45),
            longitude: homeLon,
            accuracyMeters: 40,
            measuredAt: now.addingTimeInterval(30),
            monotonicSeconds: 130
        )
        XCTAssertFalse(
            FixPolicy.shouldAcceptFix(
                candidate: coarseJitter,
                held: held,
                now: now.addingTimeInterval(30)
            )
        )

        // Equal or better accuracy replaces immediately.
        let sharper = FixCandidate(
            latitude: homeLat,
            longitude: homeLon,
            accuracyMeters: 8,
            measuredAt: now.addingTimeInterval(5),
            monotonicSeconds: 105
        )
        XCTAssertTrue(
            FixPolicy.shouldAcceptFix(
                candidate: sharper,
                held: held,
                now: now.addingTimeInterval(5)
            )
        )

        // Held fix older than 2 min is replaced by a coarser usable fix.
        let afterMaxAge = FixCandidate(
            latitude: homeLat,
            longitude: homeLon,
            accuracyMeters: 45,
            measuredAt: now.addingTimeInterval(125),
            monotonicSeconds: 225
        )
        XCTAssertTrue(
            FixPolicy.shouldAcceptFix(
                candidate: afterMaxAge,
                held: held,
                now: now.addingTimeInterval(125)
            )
        )

        // Real displacement (250 m > 2 * (8 + 30) = 76 m) replaces even inside 2 min.
        let movedIndoors = FixCandidate(
            latitude: northOf(250),
            longitude: homeLon,
            accuracyMeters: 30,
            measuredAt: now.addingTimeInterval(20),
            monotonicSeconds: 120
        )
        XCTAssertTrue(
            FixPolicy.shouldAcceptFix(
                candidate: movedIndoors,
                held: held,
                now: now.addingTimeInterval(20)
            )
        )
    }

    func testBurstCaptureWindowTracksBestFixAndStopsAtTargetAccuracy() {
        var burst = BurstCaptureWindow(startedAtMonotonic: 1000, timeoutSeconds: 25, targetAccuracyMeters: 25)
        let now = baseDate

        // Invalid & coarse fixes ignored.
        XCTAssertFalse(burst.record(
            FixCandidate(latitude: 0, longitude: 0, accuracyMeters: 5, measuredAt: now, monotonicSeconds: 1001),
            now: now
        ))
        XCTAssertFalse(burst.record(
            FixCandidate(latitude: homeLat, longitude: homeLon, accuracyMeters: 150, measuredAt: now, monotonicSeconds: 1002),
            now: now
        ))
        XCTAssertNil(burst.bestFix)

        // First usable fix (65 m) stored; target not reached yet.
        let first = FixCandidate(latitude: homeLat, longitude: homeLon, accuracyMeters: 65, measuredAt: now, monotonicSeconds: 1003)
        XCTAssertTrue(burst.record(first, now: now))
        XCTAssertEqual(burst.bestFix, first)
        XCTAssertFalse(burst.reachedTargetAccuracy)

        // Worse fix does not overwrite bestFix.
        let worse = FixCandidate(latitude: homeLat, longitude: homeLon, accuracyMeters: 80, measuredAt: now, monotonicSeconds: 1004)
        XCTAssertFalse(burst.record(worse, now: now))
        XCTAssertEqual(burst.bestFix, first)

        // Sharp fix (12 m <= 25 m) becomes bestFix and satisfies target.
        let sharp = FixCandidate(latitude: homeLat, longitude: homeLon, accuracyMeters: 12, measuredAt: now, monotonicSeconds: 1005)
        XCTAssertTrue(burst.record(sharp, now: now))
        XCTAssertEqual(burst.bestFix, sharp)
        XCTAssertTrue(burst.reachedTargetAccuracy)
        XCTAssertFalse(burst.isTimedOut(nowMonotonic: 1024))
        XCTAssertTrue(burst.isTimedOut(nowMonotonic: 1025))
    }

    // MARK: - MovementDetector

    func testMovementDetectorHandlesCoarseDepartureSpeedAndStillnessWindows() {
        var detector = MovementDetector()
        let anchor = FixSample(
            latitude: homeLat,
            longitude: homeLon,
            accuracyMeters: 15,
            speedMetersPerSecond: 0,
            speedAccuracyMetersPerSecond: 0.5,
            monotonicSeconds: 100
        )
        XCTAssertEqual(detector.onFix(anchor, nowMonotonic: 100), .none)
        XCTAssertFalse(detector.isMoving)

        // Coarse network jitter at home (40 m with 30 m acc: 40 <= 2*(15+30)) stays still.
        let jitter = FixSample(
            latitude: northOf(40),
            longitude: homeLon,
            accuracyMeters: 30,
            speedMetersPerSecond: 0,
            speedAccuracyMetersPerSecond: nil,
            monotonicSeconds: 130
        )
        XCTAssertEqual(detector.onFix(jitter, nowMonotonic: 130), .none)
        XCTAssertFalse(detector.isMoving)

        // Coarse 600 m fix 2 km away proves departure and flips to moving!
        let leftHome = FixSample(
            latitude: northOf(2000),
            longitude: homeLon,
            accuracyMeters: 600,
            speedMetersPerSecond: nil,
            speedAccuracyMetersPerSecond: nil,
            monotonicSeconds: 200
        )
        XCTAssertEqual(detector.onFix(leftHome, nowMonotonic: 200), .becameMoving)
        XCTAssertTrue(detector.isMoving)

        // CoreLocation stationary hint does not prematurely cancel moving inside the 4-min fix quiet window.
        XCTAssertEqual(detector.onCoreLocationStationaryHint(true, nowMonotonic: 300), .none)
        XCTAssertTrue(detector.isMoving)

        // After > 4 min with no fix movement and > 60 s with no motion wake, transitions to still.
        XCTAssertEqual(detector.onTick(nowMonotonic: 441), .becameStill)
        XCTAssertFalse(detector.isMoving)

        // Vehicle speed clearly above walking pace (10 m/s with 1 m/s uncertainty > 2 m/s) wakes moving.
        let driving = FixSample(
            latitude: northOf(2000),
            longitude: homeLon,
            accuracyMeters: 20,
            speedMetersPerSecond: 10,
            speedAccuracyMetersPerSecond: 1,
            monotonicSeconds: 450
        )
        XCTAssertEqual(detector.onFix(driving, nowMonotonic: 450), .becameMoving)
        XCTAssertTrue(detector.isMoving)
    }

    // MARK: - LocationPolicy & StationaryGeofence

    func testLocationPolicyAdaptiveModesAndGeofenceSizing() {
        let anchor = FixCandidate(
            latitude: homeLat,
            longitude: homeLon,
            accuracyMeters: 60,
            measuredAt: baseDate,
            monotonicSeconds: 500
        )

        // Sharing off -> completely off, zero background/geofences.
        let off = LocationPolicy.plan(LocationPolicyInput(
            isSharing: false,
            authorization: .always,
            isForeground: true,
            isMoving: true,
            isBurstActive: true,
            lowPowerMode: false,
            stationaryAnchor: anchor
        ))
        XCTAssertEqual(off, .off)
        XCTAssertFalse(off.allowsBackgroundUpdates)
        XCTAssertNil(off.stationaryGeofence)
        XCTAssertNil(off.bgAppRefreshIntervalSeconds)

        // WhenInUse in background -> completely off (no illegal background updates).
        let whenInUseBg = LocationPolicy.plan(LocationPolicyInput(
            isSharing: true,
            authorization: .whenInUse,
            isForeground: false,
            isMoving: true,
            isBurstActive: false,
            lowPowerMode: false,
            stationaryAnchor: anchor
        ))
        XCTAssertEqual(whenInUseBg, .off)

        // Foreground -> activeMoving with best accuracy and 5 m filter.
        let fg = LocationPolicy.plan(LocationPolicyInput(
            isSharing: true,
            authorization: .always,
            isForeground: true,
            isMoving: false,
            isBurstActive: false,
            lowPowerMode: false,
            stationaryAnchor: anchor
        ))
        XCTAssertEqual(fg.mode, .activeMoving)
        XCTAssertEqual(fg.desiredAccuracy, .best)
        XCTAssertEqual(fg.distanceFilterMeters, 5)
        XCTAssertNil(fg.stationaryGeofence)
        XCTAssertTrue(fg.allowsBackgroundUpdates)
        XCTAssertTrue(fg.backgroundActivitySession)

        // Stationary background -> hundredMeters, 75 m filter, significant-change, exit geofence bubble!
        let stationary = LocationPolicy.plan(LocationPolicyInput(
            isSharing: true,
            authorization: .always,
            isForeground: false,
            isMoving: false,
            isBurstActive: false,
            lowPowerMode: false,
            stationaryAnchor: anchor
        ))
        XCTAssertEqual(stationary.mode, .stationaryBackground)
        XCTAssertEqual(stationary.desiredAccuracy, .hundredMeters)
        XCTAssertEqual(stationary.distanceFilterMeters, 75)
        XCTAssertTrue(stationary.significantLocationChanges)
        XCTAssertEqual(stationary.bgAppRefreshIntervalSeconds, 900)
        XCTAssertEqual(stationary.stationaryGeofence?.radiusMeters, 120) // 2 * 60 m

        // Low Power Mode widens stationary distance filter to 150 m.
        let stationaryLpm = LocationPolicy.plan(LocationPolicyInput(
            isSharing: true,
            authorization: .always,
            isForeground: false,
            isMoving: false,
            isBurstActive: false,
            lowPowerMode: true,
            stationaryAnchor: FixCandidate(
                latitude: homeLat, longitude: homeLon, accuracyMeters: 10,
                measuredAt: baseDate, monotonicSeconds: 500
            )
        ))
        XCTAssertEqual(stationaryLpm.distanceFilterMeters, 150)
        XCTAssertEqual(stationaryLpm.stationaryGeofence?.radiusMeters, 100) // clamped min 100 m

        // Large accuracy clamps geofence radius at 300 m.
        XCTAssertEqual(StationaryGeofence.radius(forFixAccuracyMeters: 250), 300)

        // Geofence recenter threshold suppresses churn below 50 m.
        let g1 = StationaryGeofence(latitude: homeLat, longitude: homeLon, radiusMeters: 100)
        let gNear = StationaryGeofence(latitude: northOf(20), longitude: homeLon, radiusMeters: 100)
        let gFar = StationaryGeofence(latitude: northOf(60), longitude: homeLon, radiusMeters: 100)
        XCTAssertFalse(gNear.requiresUpdate(from: g1))
        XCTAssertTrue(gFar.requiresUpdate(from: g1))
    }

    // MARK: - ForcedFixPolicy

    func testForcedFixPolicyIntervalsAnd15MinCeiling() {
        XCTAssertEqual(ForcedFixPolicy.intervalSeconds(isCharging: true, lowPowerMode: true), 300)
        XCTAssertEqual(ForcedFixPolicy.intervalSeconds(isCharging: false, lowPowerMode: false), 600)
        XCTAssertEqual(ForcedFixPolicy.intervalSeconds(isCharging: false, lowPowerMode: true), 900)

        // Fresh held fix at t=1000, last attempt at t=1000 -> not due at t=1500.
        XCTAssertNil(ForcedFixPolicy.dueReason(
            nowMonotonic: 1500,
            heldFixMonotonic: 1490,
            lastAttemptMonotonic: 1000,
            intervalSeconds: 600,
            ceilingEnabled: true
        ))
        // Even with a 1-second-old held fix, 14 min since last active attempt triggers ceiling!
        XCTAssertEqual(
            ForcedFixPolicy.dueReason(
                nowMonotonic: 1840,
                heldFixMonotonic: 1839,
                lastAttemptMonotonic: 1000,
                intervalSeconds: 600,
                ceilingEnabled: true
            ),
            .activeCheckCeiling
        )
        // With ceiling disabled (no recipients), fresh held fix triggers nothing.
        XCTAssertNil(ForcedFixPolicy.dueReason(
            nowMonotonic: 1840,
            heldFixMonotonic: 1839,
            lastAttemptMonotonic: 1000,
            intervalSeconds: 600,
            ceilingEnabled: false
        ))
    }

    // MARK: - WaypointMembershipPolicy (#1007 + hysteresis)

    func testWaypointMembershipSpecificityHysteresisRenameAndGeocodeThrottle() {
        let outer = WaypointZone(id: 1, name: "Neighborhood", latitude: homeLat, longitude: homeLon, rangeMeters: 1000)
        let inner = WaypointZone(id: 2, name: "Home", latitude: homeLat, longitude: homeLon, rangeMeters: 100)

        // Overlapping zones choose the most specific (smallest range).
        XCTAssertEqual(
            WaypointMembershipPolicy.resolveWaypoint(
                previousWaypointId: nil, fixLat: homeLat, fixLon: homeLon,
                fixAccuracyMeters: 10, zones: [outer, inner]
            ),
            MembershipResolution(waypointId: 2, waypointName: "Home")
        )

        // Exit hysteresis: range 100 m -> 1.2x = 120 m. At 115 m with 10 m acc: 115 - 10 = 105 < 120 -> stays in!
        XCTAssertEqual(
            WaypointMembershipPolicy.resolveWaypoint(
                previousWaypointId: 2, fixLat: northOf(115), fixLon: homeLon,
                fixAccuracyMeters: 10, zones: [inner]
            ),
            MembershipResolution(waypointId: 2, waypointName: "Home")
        )

        // Past hysteresis: 150 - 10 = 140 >= 120 -> exited.
        XCTAssertEqual(
            WaypointMembershipPolicy.resolveWaypoint(
                previousWaypointId: 2, fixLat: northOf(150), fixLon: homeLon,
                fixAccuracyMeters: 10, zones: [inner]
            ),
            MembershipResolution(waypointId: nil, waypointName: nil)
        )

        // Coarse fix (> 100 m) keeps previous zone and picks up rename, or clears if deleted.
        let renamed = WaypointZone(id: 2, name: "Apartment", latitude: homeLat, longitude: homeLon, rangeMeters: 100)
        XCTAssertEqual(
            WaypointMembershipPolicy.resolveWaypoint(
                previousWaypointId: 2, fixLat: northOf(5000), fixLon: homeLon,
                fixAccuracyMeters: 250, zones: [renamed]
            ),
            MembershipResolution(waypointId: 2, waypointName: "Apartment")
        )
        XCTAssertEqual(
            WaypointMembershipPolicy.resolveWaypoint(
                previousWaypointId: 2, fixLat: northOf(5000), fixLon: homeLon,
                fixAccuracyMeters: 250, zones: []
            ),
            MembershipResolution(waypointId: nil, waypointName: nil)
        )

        // Never geocode inside a saved place; always geocode Unnamed Location; 50 m outside reuse.
        XCTAssertFalse(WaypointMembershipPolicy.shouldGeocode(GeocodeCheckInput(
            resolvedWaypointName: "Home", currentLocationName: "Unnamed Location",
            lastGeocodedLat: nil, lastGeocodedLon: nil, fixLat: homeLat, fixLon: homeLon
        )))
        XCTAssertTrue(WaypointMembershipPolicy.shouldGeocode(GeocodeCheckInput(
            resolvedWaypointName: nil, currentLocationName: "Unnamed Location",
            lastGeocodedLat: homeLat, lastGeocodedLon: homeLon, fixLat: homeLat, fixLon: homeLon
        )))
        XCTAssertFalse(WaypointMembershipPolicy.shouldGeocode(GeocodeCheckInput(
            resolvedWaypointName: nil, currentLocationName: "Market St",
            lastGeocodedLat: homeLat, lastGeocodedLon: homeLon, fixLat: northOf(20), fixLon: homeLon
        )))
        XCTAssertTrue(WaypointMembershipPolicy.shouldGeocode(GeocodeCheckInput(
            resolvedWaypointName: nil, currentLocationName: "Market St",
            lastGeocodedLat: homeLat, lastGeocodedLon: homeLon, fixLat: northOf(75), fixLon: homeLon
        )))

        // Dwell time preserved on rename.
        XCTAssertEqual(
            WaypointMembershipPolicy.nextLocationChangeEpochSec(LocationChangeTimeInput(
                previousWaypointId: 2, currentWaypointId: 2,
                previousLocationName: "Home", newLocationName: "Apartment",
                previousChangeEpochSec: 1_000, fixTimestampEpochSec: 9_999
            )),
            1_000
        )

        // Low-battery and entry/exit alert gates.
        XCTAssertTrue(WaypointMembershipPolicy.shouldNotifyLowBattery(
            isSelf: false, isNetworkSighting: false, currentBattery: 15, previousBattery: 50
        ))
        XCTAssertFalse(WaypointMembershipPolicy.shouldNotifyLowBattery(
            isSelf: false, isNetworkSighting: false, currentBattery: 14, previousBattery: 15
        ))
        XCTAssertFalse(WaypointMembershipPolicy.shouldNotifyLowBattery(
            isSelf: true, isNetworkSighting: false, currentBattery: 10, previousBattery: 50
        ))
        XCTAssertFalse(WaypointMembershipPolicy.shouldNotifyLowBattery(
            isSelf: false, isNetworkSighting: true, currentBattery: 0, previousBattery: 50
        ))
        XCTAssertEqual(
            WaypointMembershipPolicy.entryExitEvent(EntryExitInput(
                isSelf: false, previousWaypointId: nil, currentWaypointId: 2,
                currentWaypointName: "Home", previousWaypointName: nil, notifyTransitions: true
            )),
            .entered("Home")
        )
        XCTAssertEqual(
            WaypointMembershipPolicy.entryExitEvent(EntryExitInput(
                isSelf: false, previousWaypointId: nil, currentWaypointId: 2,
                currentWaypointName: "Home", previousWaypointName: nil, notifyTransitions: false
            )),
            .none
        )
    }

    // MARK: - PublishCadencePolicy

    func testPublishCadenceDeduplicatesStationaryAndHonoursAllTriggers() {
        let last = PublishedSnapshot(
            fixMonotonicSeconds: 10, battery: 80, targetIds: [1], publishedAtMonotonic: 100
        )
        // Idle stationary 30 s later -> suppressed.
        XCTAssertFalse(PublishCadencePolicy.shouldPublish(PublishCheckInput(
            fixMonotonicSeconds: 10, battery: 80, targetIds: [1],
            nowMonotonic: 130, last: last, isMoving: false, force: false
        )))
        // Stationary keepalive at 5 min -> fires!
        XCTAssertTrue(PublishCadencePolicy.shouldPublish(PublishCheckInput(
            fixMonotonicSeconds: 10, battery: 80, targetIds: [1],
            nowMonotonic: 400, last: last, isMoving: false, force: false
        )))
        // Moving throttle blocks rapid fresh fix inside 10 s, allows at 10 s.
        XCTAssertFalse(PublishCadencePolicy.shouldPublish(PublishCheckInput(
            fixMonotonicSeconds: 15, battery: 80, targetIds: [1],
            nowMonotonic: 105, last: last, isMoving: true, force: false
        )))
        XCTAssertTrue(PublishCadencePolicy.shouldPublish(PublishCheckInput(
            fixMonotonicSeconds: 15, battery: 80, targetIds: [1],
            nowMonotonic: 110, last: last, isMoving: true, force: false
        )))
        // Roster growth -> immediate publish.
        XCTAssertTrue(PublishCadencePolicy.shouldPublish(PublishCheckInput(
            fixMonotonicSeconds: 10, battery: 80, targetIds: [1, 2],
            nowMonotonic: 102, last: last, isMoving: false, force: false
        )))
        // >= 2% battery drop -> immediate publish.
        XCTAssertTrue(PublishCadencePolicy.shouldPublish(PublishCheckInput(
            fixMonotonicSeconds: 10, battery: 78, targetIds: [1],
            nowMonotonic: 102, last: last, isMoving: false, force: false
        )))
    }

    // MARK: - IngestSequencing

    func testIngestSequencingDropsStaleDuplicatesAndFoldsSameSecondTies() {
        struct Item: Equatable {
            let uid: Int64
            let rep: Int64
            let meas: Int64
            let hash: Int32
            let tag: String
        }
        let prior: [Int64: IngestSequencing.FixStamp] = [
            10: IngestSequencing.FixStamp(reportedAtSec: 100, measuredAtSec: 100, payloadHash: 50),
        ]
        let batch = [
            Item(uid: 10, rep: 99, meas: 99, hash: 999, tag: "stale"),
            Item(uid: 10, rep: 100, meas: 100, hash: 50, tag: "exact-dup"),
            Item(uid: 10, rep: 101, meas: 101, hash: 10, tag: "t101-low"),
            Item(uid: 10, rep: 101, meas: 101, hash: 20, tag: "t101-high"),
            Item(uid: 20, rep: 50, meas: 50, hash: 1, tag: "other-peer"),
        ]
        let folded = IngestSequencing.foldBatch(
            items: batch,
            userId: { $0.uid },
            stamp: { IngestSequencing.FixStamp(reportedAtSec: $0.rep, measuredAtSec: $0.meas, payloadHash: $0.hash) },
            previousHighWater: prior
        )
        XCTAssertEqual(folded.map(\.tag), ["t101-high", "other-peer"])
    }

    // MARK: - UploadOutbox

    func testUploadOutboxCoalescesBacksOffFlushesOnReconnectAndPersists() throws {
        var outbox = UploadOutbox()
        let t0 = baseDate.timeIntervalSince1970
        let oldUpload = PendingUpload(
            recipientId: 42, isTemporaryLink: false,
            latitude: homeLat, longitude: homeLon, speed: 0, accuracy: 10, battery: 80,
            measuredAtEpochMillis: 1_000_000, reportedAtEpochMillis: 1_000_000,
            nextRetryEpochSeconds: t0, enqueuedAtEpochSeconds: t0
        )
        outbox.enqueue(oldUpload, nowEpochSeconds: t0)
        XCTAssertEqual(outbox.count, 1)
        // Not due immediately: first backoff is 2 s.
        XCTAssertTrue(outbox.dueItems(nowEpochSeconds: t0 + 1).isEmpty)
        XCTAssertEqual(outbox.dueItems(nowEpochSeconds: t0 + 2).count, 1)

        // Newer fix for same recipient coalesces (replaces older fix instead of queueing 2).
        let newerUpload = PendingUpload(
            recipientId: 42, isTemporaryLink: false,
            latitude: northOf(100), longitude: homeLon, speed: 3, accuracy: 8, battery: 79,
            measuredAtEpochMillis: 1_005_000, reportedAtEpochMillis: 1_005_000,
            nextRetryEpochSeconds: t0 + 1, enqueuedAtEpochSeconds: t0 + 1
        )
        outbox.enqueue(newerUpload, nowEpochSeconds: t0 + 1)
        XCTAssertEqual(outbox.count, 1)
        XCTAssertEqual(outbox.allItems.first?.latitude, northOf(100))

        // Exponential backoff progression: 2 -> 4 -> 8 -> 16 -> 32 -> 60 -> 60.
        XCTAssertEqual(UploadOutbox.backoffSeconds(forAttempt: 1), 2)
        XCTAssertEqual(UploadOutbox.backoffSeconds(forAttempt: 2), 4)
        XCTAssertEqual(UploadOutbox.backoffSeconds(forAttempt: 3), 8)
        XCTAssertEqual(UploadOutbox.backoffSeconds(forAttempt: 4), 16)
        XCTAssertEqual(UploadOutbox.backoffSeconds(forAttempt: 5), 32)
        XCTAssertEqual(UploadOutbox.backoffSeconds(forAttempt: 6), 60)
        XCTAssertEqual(UploadOutbox.backoffSeconds(forAttempt: 9), 60)

        // Failed retry advances backoff to attempt 2 (4 s).
        let key = UploadTargetKey(recipientId: 42, isTemporaryLink: false)
        outbox.markFailed(key, nowEpochSeconds: t0 + 3)
        XCTAssertTrue(outbox.dueItems(nowEpochSeconds: t0 + 6).isEmpty)
        XCTAssertEqual(outbox.dueItems(nowEpochSeconds: t0 + 7).count, 1)

        // Connectivity restored makes it due immediately!
        outbox.onConnectivityRestored(nowEpochSeconds: t0 + 4)
        XCTAssertEqual(outbox.dueItems(nowEpochSeconds: t0 + 4).count, 1)

        // JSON persistence round-trip preserves exact state.
        let encoded = try outbox.encodeJSON()
        let decoded = UploadOutbox.decodeJSON(encoded)
        XCTAssertEqual(decoded, outbox)

        // Pruning drops inactive recipients.
        outbox.prune(activeUserIds: [], activeLinkIds: [], nowEpochSeconds: t0 + 5)
        XCTAssertTrue(outbox.isEmpty)
    }

    // MARK: - End-to-End LocationEngine State Machine

    func testLocationEngineLifecycleBurstStationaryGeofenceOfflineAndTeardown() {
        var engine = LocationEngine()
        let t0 = baseDate

        // 1. Start sharing in foreground with Always auth -> triggers initial on-demand burst.
        let start = engine.reconfigure(
            isSharing: true, authorization: .always, isForeground: true,
            lowPowerMode: false, isCharging: false, nowMonotonic: 100
        )
        XCTAssertTrue(start.startBurstCapture)
        XCTAssertEqual(start.plan.mode, .burst)
        XCTAssertEqual(start.plan.desiredAccuracy, .best)

        // 2. Sharp fix (12 m) arrives -> completes burst immediately, forces publish, steps to activeMoving.
        let fix1 = FixCandidate(
            latitude: homeLat, longitude: homeLon, accuracyMeters: 12,
            speedMetersPerSecond: 0, speedAccuracyMetersPerSecond: 0.5,
            measuredAt: t0, monotonicSeconds: 102
        )
        let raw1 = FixSample(
            latitude: homeLat, longitude: homeLon, accuracyMeters: 12,
            speedMetersPerSecond: 0, speedAccuracyMetersPerSecond: 0.5,
            monotonicSeconds: 102
        )
        let afterFix1 = engine.onLocationFix(fix1, rawSample: raw1, now: t0, nowMonotonic: 102)
        XCTAssertTrue(afterFix1.burstCompleted)
        XCTAssertTrue(afterFix1.shouldPublishFix)
        XCTAssertTrue(afterFix1.forcePublish)
        XCTAssertEqual(afterFix1.plan.mode, .activeMoving)

        // Simulate offline publish failure -> queued in outbox.
        let failed = PendingUpload(
            recipientId: 7, isTemporaryLink: false,
            latitude: homeLat, longitude: homeLon, speed: 0, accuracy: 12, battery: 80,
            measuredAtEpochMillis: Int64(t0.timeIntervalSince1970 * 1000),
            reportedAtEpochMillis: Int64(t0.timeIntervalSince1970 * 1000),
            nextRetryEpochSeconds: t0.timeIntervalSince1970,
            enqueuedAtEpochSeconds: t0.timeIntervalSince1970
        )
        engine.recordPublishOutcome(
            fixMonotonicSeconds: 102, battery: 80, targetIds: [7],
            succeededTargets: [], failedUploads: [failed], now: t0, nowMonotonic: 102
        )
        XCTAssertEqual(engine.outbox.count, 1)

        // 3. Reconnect -> immediately flags outbox flush!
        _ = engine.onConnectivityChanged(isReachable: false, now: t0.addingTimeInterval(1))
        let reconnect = engine.onConnectivityChanged(isReachable: true, now: t0.addingTimeInterval(2))
        XCTAssertTrue(reconnect.flushOutbox)
        engine.recordOutboxRetryOutcome(key: failed.key, succeeded: true, now: t0.addingTimeInterval(2))
        XCTAssertTrue(engine.outbox.isEmpty)

        // 4. App goes to background, stays still past 4 min -> steps down to stationaryBackground with geofence!
        _ = engine.reconfigure(
            isSharing: true, authorization: .always, isForeground: false,
            lowPowerMode: false, isCharging: false, nowMonotonic: 110
        )
        let stillTick = engine.onHeartbeatTick(
            battery: 80, targetIds: [7], now: t0.addingTimeInterval(350), nowMonotonic: 450
        )
        XCTAssertEqual(stillTick.plan.mode, .stationaryBackground)
        XCTAssertEqual(stillTick.plan.desiredAccuracy, .hundredMeters)
        XCTAssertNotNil(stillTick.plan.stationaryGeofence)
        XCTAssertTrue(stillTick.plan.significantLocationChanges)
        // Stationary keepalive fires because 450 - 102 = 348 s >= 300 s.
        XCTAssertTrue(stillTick.shouldPublishFix)

        // 5. Stationary geofence exit wakes app -> immediately starts high-accuracy burst and marks moving!
        let exitWake = engine.onStationaryGeofenceExit(nowMonotonic: 500)
        XCTAssertTrue(exitWake.startBurstCapture)
        XCTAssertEqual(exitWake.plan.mode, .burst)
        XCTAssertTrue(engine.motion.isMoving)

        // 6. Burst times out after 25 s with no new fix -> completes burst cleanly and steps down to activeMoving.
        let timeoutTick = engine.onHeartbeatTick(
            battery: 80, targetIds: [7], now: t0.addingTimeInterval(430), nowMonotonic: 530
        )
        XCTAssertTrue(timeoutTick.burstCompleted)
        XCTAssertEqual(timeoutTick.plan.mode, .activeMoving)
        XCTAssertTrue(timeoutTick.forcePublish)

        // 7. Monotonic reportedAt never regresses even if wall clock steps backward.
        let r1 = engine.nextReportedAt(wallNow: t0.addingTimeInterval(500))
        let r2 = engine.nextReportedAt(wallNow: t0.addingTimeInterval(100))
        XCTAssertGreaterThan(r2, r1)

        // 8. Sharing disabled -> full teardown (zero radios, zero geofences, zero outbox).
        let stopped = engine.reconfigure(
            isSharing: false, authorization: .always, isForeground: false,
            lowPowerMode: false, isCharging: false, nowMonotonic: 600
        )
        XCTAssertEqual(stopped.plan, .off)
        XCTAssertNil(engine.heldFix)
        XCTAssertNil(engine.burstWindow)
        XCTAssertTrue(engine.outbox.isEmpty)
    }

    func testLiveUpdatesStreamDisabledWhenStationaryAndAuthorizationTransitions() {
        var engine = LocationEngine()

        // Not determined -> completely off.
        let notDet = engine.reconfigure(
            isSharing: true, authorization: .notDetermined, isForeground: true,
            lowPowerMode: false, isCharging: false, nowMonotonic: 10
        )
        XCTAssertEqual(notDet.plan, .off)

        // WhenInUse in foreground -> starts initial burst for foreground only, no background/geofence/liveUpdates.
        let wiuFg = engine.reconfigure(
            isSharing: true, authorization: .whenInUse, isForeground: true,
            lowPowerMode: false, isCharging: false, nowMonotonic: 20
        )
        XCTAssertTrue(wiuFg.startBurstCapture)
        XCTAssertEqual(wiuFg.plan.mode, .burst)
        XCTAssertFalse(wiuFg.plan.allowsBackgroundUpdates)
        XCTAssertFalse(wiuFg.plan.backgroundActivitySession)
        XCTAssertFalse(wiuFg.plan.liveUpdatesStream)
        XCTAssertNil(wiuFg.plan.bgAppRefreshIntervalSeconds)

        // WhenInUse in background -> turns off cleanly.
        let wiuBg = engine.reconfigure(
            isSharing: true, authorization: .whenInUse, isForeground: false,
            lowPowerMode: false, isCharging: false, nowMonotonic: 30
        )
        XCTAssertEqual(wiuBg.plan, .off)

        // Upgrade to Always in background with active fix -> stationary disables liveUpdatesStream!
        _ = engine.reconfigure(
            isSharing: true, authorization: .always, isForeground: false,
            lowPowerMode: false, isCharging: false, nowMonotonic: 40
        )
        let fix = FixCandidate(
            latitude: homeLat, longitude: homeLon, accuracyMeters: 15,
            measuredAt: baseDate, monotonicSeconds: 42
        )
        let raw = FixSample(
            latitude: homeLat, longitude: homeLon, accuracyMeters: 15,
            speedMetersPerSecond: 0, speedAccuracyMetersPerSecond: 0, monotonicSeconds: 42
        )
        _ = engine.onLocationFix(fix, rawSample: raw, now: baseDate, nowMonotonic: 42)
        // Wait past stillness windows (> 4 min) -> stationaryBackground with liveUpdatesStream == false!
        let still = engine.onHeartbeatTick(
            battery: 90, targetIds: [1], now: baseDate.addingTimeInterval(300), nowMonotonic: 342
        )
        XCTAssertEqual(still.plan.mode, .stationaryBackground)
        XCTAssertFalse(still.plan.liveUpdatesStream)
        XCTAssertTrue(still.plan.significantLocationChanges)
        XCTAssertNotNil(still.plan.stationaryGeofence)

        // Active viewer flag elevates back to activeMoving + best accuracy + liveUpdatesStream.
        let viewer = engine.reconfigure(
            isSharing: true, authorization: .always, isForeground: false, hasActiveViewers: true,
            lowPowerMode: false, isCharging: false, nowMonotonic: 350
        )
        XCTAssertEqual(viewer.plan.mode, .activeMoving)
        XCTAssertEqual(viewer.plan.desiredAccuracy, .best)
        XCTAssertTrue(viewer.plan.liveUpdatesStream)
    }

    func testArrivalAutoToggleZonesAndOutboxExpirationAndNonRegressingCoalesce() {
        let home = WaypointZone(id: 1, name: "Home", latitude: homeLat, longitude: homeLon, rangeMeters: 100)
        let city = WaypointZone(id: 2, name: "City", latitude: homeLat, longitude: homeLon, rangeMeters: 2000)

        // Accurate fix inside both returns both IDs for arrival auto-toggles.
        XCTAssertEqual(
            Set(WaypointMembershipPolicy.insideWaypointIdsForArrival(
                fixLat: homeLat, fixLon: homeLon, fixAccuracyMeters: 20, zones: [home, city]
            )),
            Set([1, 2])
        )
        // Boundary accuracy (distance 90 + acc 15 = 105 >= 100) does not trigger Home arrival.
        XCTAssertEqual(
            WaypointMembershipPolicy.insideWaypointIdsForArrival(
                fixLat: northOf(90), fixLon: homeLon, fixAccuracyMeters: 15, zones: [home, city]
            ),
            [2]
        )
        // Coarse fix (> 100 m) returns empty.
        XCTAssertTrue(
            WaypointMembershipPolicy.insideWaypointIdsForArrival(
                fixLat: homeLat, fixLon: homeLon, fixAccuracyMeters: 120, zones: [home, city]
            ).isEmpty
        )

        // Outbox ignores older fix when a newer fix is already queued, and drops expired entries.
        var outbox = UploadOutbox()
        let t0 = baseDate.timeIntervalSince1970
        let fresh = PendingUpload(
            recipientId: 9, isTemporaryLink: true,
            latitude: northOf(50), longitude: homeLon, speed: 1, accuracy: 10, battery: 70,
            measuredAtEpochMillis: 2_000_000, reportedAtEpochMillis: 2_000_000,
            nextRetryEpochSeconds: t0, enqueuedAtEpochSeconds: t0
        )
        let stale = PendingUpload(
            recipientId: 9, isTemporaryLink: true,
            latitude: homeLat, longitude: homeLon, speed: 0, accuracy: 10, battery: 75,
            measuredAtEpochMillis: 1_000_000, reportedAtEpochMillis: 1_000_000,
            nextRetryEpochSeconds: t0, enqueuedAtEpochSeconds: t0
        )
        outbox.enqueue(fresh, nowEpochSeconds: t0)
        outbox.enqueue(stale, nowEpochSeconds: t0 + 1)
        XCTAssertEqual(outbox.allItems.first?.reportedAtEpochMillis, 2_000_000)

        // Past maxAge (15 min) -> expired on dueItems and markFailed.
        XCTAssertTrue(outbox.dueItems(nowEpochSeconds: t0 + UploadOutbox.maxAgeSeconds + 1).isEmpty)
        outbox.markFailed(fresh.key, nowEpochSeconds: t0 + UploadOutbox.maxAgeSeconds + 1)
        XCTAssertTrue(outbox.isEmpty)
    }

    func testLocationEngine15MinActiveCheckCeilingTriggersBurstWhileStationary() {
        var engine = LocationEngine()
        let t0 = baseDate

        _ = engine.reconfigure(
            isSharing: true, authorization: .always, isForeground: false,
            lowPowerMode: true, isCharging: false, nowMonotonic: 100
        )
        // Consume initial burst with sharp fix at t=105.
        let fix = FixCandidate(
            latitude: homeLat, longitude: homeLon, accuracyMeters: 10,
            measuredAt: t0, monotonicSeconds: 105
        )
        let raw = FixSample(
            latitude: homeLat, longitude: homeLon, accuracyMeters: 10,
            speedMetersPerSecond: 0, speedAccuracyMetersPerSecond: 0, monotonicSeconds: 105
        )
        let afterFix = engine.onLocationFix(fix, rawSample: raw, now: t0, nowMonotonic: 105)
        XCTAssertTrue(afterFix.burstCompleted)

        // At 14 min after last active attempt (100 + 840 = 940), ceiling triggers a fresh burst!
        let ceilingTick = engine.onHeartbeatTick(
            battery: 80, targetIds: [5], now: t0.addingTimeInterval(840), nowMonotonic: 940
        )
        XCTAssertTrue(ceilingTick.startBurstCapture)
        XCTAssertEqual(ceilingTick.startedBurstReason, .activeCheckCeiling)
        XCTAssertEqual(ceilingTick.plan.mode, .burst)
    }
}
