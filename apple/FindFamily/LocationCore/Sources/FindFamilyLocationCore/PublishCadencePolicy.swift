import Foundation

/// Record of the last outbound publish, used to deduplicate idle ticks.
public struct PublishedSnapshot: Sendable, Equatable {
    public let fixMonotonicSeconds: TimeInterval
    public let battery: Float
    public let targetIds: Set<Int64>
    public let publishedAtMonotonic: TimeInterval

    public init(
        fixMonotonicSeconds: TimeInterval,
        battery: Float,
        targetIds: Set<Int64>,
        publishedAtMonotonic: TimeInterval
    ) {
        self.fixMonotonicSeconds = fixMonotonicSeconds
        self.battery = battery
        self.targetIds = targetIds
        self.publishedAtMonotonic = publishedAtMonotonic
    }
}

/// Inputs to `PublishCadencePolicy.shouldPublish(_:)`.
public struct PublishCheckInput: Sendable, Equatable {
    public let fixMonotonicSeconds: TimeInterval
    public let battery: Float
    public let targetIds: Set<Int64>
    public let nowMonotonic: TimeInterval
    public let last: PublishedSnapshot?
    public let isMoving: Bool
    public let force: Bool

    public init(
        fixMonotonicSeconds: TimeInterval,
        battery: Float,
        targetIds: Set<Int64>,
        nowMonotonic: TimeInterval,
        last: PublishedSnapshot?,
        isMoving: Bool,
        force: Bool
    ) {
        self.fixMonotonicSeconds = fixMonotonicSeconds
        self.battery = battery
        self.targetIds = targetIds
        self.nowMonotonic = nowMonotonic
        self.last = last
        self.isMoving = isMoving
        self.force = force
    }
}

/// Pure outbound publish deduplication & heartbeat cadence policy (exact parity with Android `PublishCadencePolicy`).
///
/// Eliminates redundant SQLite inserts and PQC encryptions on idle stationary ticks while publishing immediately on:
/// - forced checks (burst completion, ceiling check, direct sync),
/// - first publish after start,
/// - a fresh location fix (throttled to `movingMinPublishGapSeconds` = 10 s while moving),
/// - roster growth (`targetIds` gained a new peer or temporary link),
/// - meaningful battery change (`>= 2%` or crossing the 15% low-battery threshold),
/// - periodic keepalive (`30 s` moving, `5 min` stationary).
public enum PublishCadencePolicy {
    public static let heartbeatIntervalSeconds: TimeInterval = 30.0
    public static let movingMinPublishGapSeconds: TimeInterval = 10.0
    public static let stationaryRepublishIntervalSeconds: TimeInterval = 5.0 * 60.0
    public static let batteryDeltaThreshold: Float = 2.0

    private static let minValidBattery: Float = 0.0
    private static let maxValidBattery: Float = 100.0

    public static func shouldPublish(_ input: PublishCheckInput) -> Bool {
        guard let last = input.last else { return true }
        if input.force { return true }
        let elapsed = input.nowMonotonic - last.publishedAtMonotonic
        if input.fixMonotonicSeconds != last.fixMonotonicSeconds {
            return !input.isMoving || elapsed >= movingMinPublishGapSeconds
        }
        if !input.targetIds.subtracting(last.targetIds).isEmpty {
            return true
        }
        if batteryChangedSignificantly(previous: last.battery, current: input.battery) {
            return true
        }
        let maxGap = input.isMoving ? heartbeatIntervalSeconds : stationaryRepublishIntervalSeconds
        return elapsed >= maxGap
    }

    private static func batteryChangedSignificantly(previous: Float, current: Float) -> Bool {
        let prevValid = previous.isFinite && (minValidBattery...maxValidBattery).contains(previous)
        let currValid = current.isFinite && (minValidBattery...maxValidBattery).contains(current)
        guard prevValid && currValid else { return false }
        let crossedLow = (previous > WaypointMembershipPolicy.lowBatteryThreshold)
            != (current > WaypointMembershipPolicy.lowBatteryThreshold)
        return crossedLow || abs(current - previous) >= batteryDeltaThreshold
    }
}
