import Foundation

/// Identifies a unique outbound delivery target (either a paired user or a temporary link).
public struct UploadTargetKey: Codable, Hashable, Sendable {
    public let recipientId: Int64
    public let isTemporaryLink: Bool

    public init(recipientId: Int64, isTemporaryLink: Bool) {
        self.recipientId = recipientId
        self.isTemporaryLink = isTemporaryLink
    }
}

/// One coalesced, pending encrypted-publish payload awaiting retry after a transient failure.
public struct PendingUpload: Codable, Sendable, Equatable {
    public let recipientId: Int64
    public let isTemporaryLink: Bool
    public let latitude: Double
    public let longitude: Double
    public let speed: Float
    public let accuracy: Float
    public let battery: Float
    public let measuredAtEpochMillis: Int64
    public let reportedAtEpochMillis: Int64
    public let source: String
    public var attemptCount: Int
    public var nextRetryEpochSeconds: Double
    public let enqueuedAtEpochSeconds: Double

    public var key: UploadTargetKey {
        UploadTargetKey(recipientId: recipientId, isTemporaryLink: isTemporaryLink)
    }

    public init(
        recipientId: Int64,
        isTemporaryLink: Bool,
        latitude: Double,
        longitude: Double,
        speed: Float,
        accuracy: Float,
        battery: Float,
        measuredAtEpochMillis: Int64,
        reportedAtEpochMillis: Int64,
        source: String = "LIVE",
        attemptCount: Int = 0,
        nextRetryEpochSeconds: Double,
        enqueuedAtEpochSeconds: Double
    ) {
        self.recipientId = recipientId
        self.isTemporaryLink = isTemporaryLink
        self.latitude = latitude
        self.longitude = longitude
        self.speed = speed
        self.accuracy = accuracy
        self.battery = battery
        self.measuredAtEpochMillis = measuredAtEpochMillis
        self.reportedAtEpochMillis = reportedAtEpochMillis
        self.source = source
        self.attemptCount = attemptCount
        self.nextRetryEpochSeconds = nextRetryEpochSeconds
        self.enqueuedAtEpochSeconds = enqueuedAtEpochSeconds
    }
}

/// Pure, persistable offline outbox with per-recipient coalescing and bounded exponential backoff.
///
/// Guarantees:
/// - **Coalescing:** At most one pending fix per `(recipientId, isTemporaryLink)` — a newer fix
///   replaces any older unsent fix so reconnect sends the freshest position instead of flooding history.
/// - **Bounded backoff:** Failed retries back off exponentially (`2 s -> 4 s -> 8 s -> 16 s -> 32 s -> 60 s`)
///   and expire after `maxAgeSeconds` (15 min) or `maxAttempts` (20).
/// - **Instant reconnect flush:** `onConnectivityRestored(now:)` resets all due timestamps to `now`.
public struct UploadOutbox: Codable, Sendable, Equatable {
    public static let baseBackoffSeconds: TimeInterval = 2.0
    public static let maxBackoffSeconds: TimeInterval = 60.0
    public static let maxAgeSeconds: TimeInterval = 15.0 * 60.0
    public static let maxAttempts: Int = 20

    private var entries: [UploadTargetKey: PendingUpload]

    public init(entries: [PendingUpload] = []) {
        var map: [UploadTargetKey: PendingUpload] = [:]
        for item in entries {
            map[item.key] = item
        }
        self.entries = map
    }

    public var isEmpty: Bool { entries.isEmpty }
    public var count: Int { entries.count }

    public var allItems: [PendingUpload] {
        entries.values.sorted {
            if $0.isTemporaryLink != $1.isTemporaryLink { return !$0.isTemporaryLink }
            return $0.recipientId < $1.recipientId
        }
    }

    /// Computes bounded exponential backoff for 1-based `attemptNumber` (`2, 4, 8, 16, 32, 60`).
    public static func backoffSeconds(forAttempt attemptNumber: Int) -> TimeInterval {
        guard attemptNumber >= 1 else { return baseBackoffSeconds }
        let shift = min(attemptNumber - 1, 10)
        let raw = baseBackoffSeconds * Double(1 << shift)
        return min(maxBackoffSeconds, raw)
    }

    /// Enqueues a failed publish for later retry, coalescing with any older fix for the same target.
    ///
    /// - If the existing entry for `item.key` is strictly newer (by `reportedAtEpochMillis`, then
    ///   `measuredAtEpochMillis`), the older item is ignored.
    /// - Otherwise the entry is replaced and scheduled for retry after the first backoff step
    ///   (or immediately on connectivity restore).
    public mutating func enqueue(_ item: PendingUpload, nowEpochSeconds: Double) {
        if let existing = entries[item.key] {
            if existing.reportedAtEpochMillis > item.reportedAtEpochMillis
                || (existing.reportedAtEpochMillis == item.reportedAtEpochMillis
                    && existing.measuredAtEpochMillis > item.measuredAtEpochMillis)
            {
                return
            }
        }
        var fresh = item
        let nextAttempt = max(1, item.attemptCount)
        fresh.attemptCount = nextAttempt
        fresh.nextRetryEpochSeconds = max(
            item.nextRetryEpochSeconds,
            nowEpochSeconds + Self.backoffSeconds(forAttempt: nextAttempt)
        )
        entries[item.key] = fresh
    }

    /// Returns all pending items whose retry deadline has arrived and that have not expired.
    public func dueItems(nowEpochSeconds: Double) -> [PendingUpload] {
        allItems.filter { item in
            let age = nowEpochSeconds - item.enqueuedAtEpochSeconds
            return age <= Self.maxAgeSeconds
                && item.attemptCount < Self.maxAttempts
                && item.nextRetryEpochSeconds <= nowEpochSeconds
        }
    }

    /// Removes a successfully delivered target from the outbox.
    public mutating func markSucceeded(_ key: UploadTargetKey) {
        entries.removeValue(forKey: key)
    }

    /// Advances exponential backoff after a failed retry, dropping expired/exhausted entries.
    public mutating func markFailed(_ key: UploadTargetKey, nowEpochSeconds: Double) {
        guard var item = entries[key] else { return }
        item.attemptCount += 1
        let age = nowEpochSeconds - item.enqueuedAtEpochSeconds
        if item.attemptCount >= Self.maxAttempts || age > Self.maxAgeSeconds {
            entries.removeValue(forKey: key)
            return
        }
        item.nextRetryEpochSeconds = nowEpochSeconds + Self.backoffSeconds(forAttempt: item.attemptCount)
        entries[key] = item
    }

    /// Marks every non-expired pending item immediately due for retry when network/socket recovers.
    public mutating func onConnectivityRestored(nowEpochSeconds: Double) {
        for (key, var item) in entries {
            let age = nowEpochSeconds - item.enqueuedAtEpochSeconds
            if age > Self.maxAgeSeconds || item.attemptCount >= Self.maxAttempts {
                entries.removeValue(forKey: key)
            } else {
                item.nextRetryEpochSeconds = nowEpochSeconds
                entries[key] = item
            }
        }
    }

    /// Drops expired items and any targets no longer in the active sharing roster.
    public mutating func prune(
        activeUserIds: Set<Int64>,
        activeLinkIds: Set<Int64>,
        nowEpochSeconds: Double
    ) {
        for (key, item) in entries {
            let age = nowEpochSeconds - item.enqueuedAtEpochSeconds
            let stillActive = key.isTemporaryLink
                ? activeLinkIds.contains(key.recipientId)
                : activeUserIds.contains(key.recipientId)
            if !stillActive || age > Self.maxAgeSeconds || item.attemptCount >= Self.maxAttempts {
                entries.removeValue(forKey: key)
            }
        }
    }

    /// Clears all queued uploads (e.g. when sharing stops).
    public mutating func clear() {
        entries.removeAll()
    }

    public func encodeJSON() throws -> Data {
        try JSONEncoder().encode(allItems)
    }

    public static func decodeJSON(_ data: Data) -> UploadOutbox {
        guard let decoded = try? JSONDecoder().decode([PendingUpload].self, from: data) else {
            return UploadOutbox()
        }
        return UploadOutbox(entries: decoded)
    }
}
