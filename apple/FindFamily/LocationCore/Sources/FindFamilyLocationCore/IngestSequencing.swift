import Foundation

/// Per-sender monotonic acceptance for inbound peer location fixes (matches Android `IngestSequencing`).
///
/// Prevents delayed, replayed, or out-of-order fixes from moving a peer's displayed location,
/// battery state, or dwell time backwards.
public enum IngestSequencing {
    /// Ordering stamp at epoch-second precision (matching SQLite column storage).
    public struct FixStamp: Sendable, Equatable, Comparable {
        public let reportedAtSec: Int64
        public let measuredAtSec: Int64
        public let payloadHash: Int32

        public init(reportedAtSec: Int64, measuredAtSec: Int64, payloadHash: Int32) {
            self.reportedAtSec = reportedAtSec
            self.measuredAtSec = measuredAtSec
            self.payloadHash = payloadHash
        }

        public static func < (lhs: FixStamp, rhs: FixStamp) -> Bool {
            if lhs.reportedAtSec != rhs.reportedAtSec { return lhs.reportedAtSec < rhs.reportedAtSec }
            if lhs.measuredAtSec != rhs.measuredAtSec { return lhs.measuredAtSec < rhs.measuredAtSec }
            return lhs.payloadHash < rhs.payloadHash
        }
    }

    /// True iff `candidate` is strictly newer than the sender's stored high-water stamp.
    public static func accepts(candidate: FixStamp, stored: FixStamp?) -> Bool {
        guard let stored else { return true }
        return candidate > stored
    }

    /// Deterministic payload hash built solely from IEEE-754 value bits and UTF-8 source bytes
    /// (never Swift's per-process random `Hasher`).
    public static func payloadHash(
        lat: Double,
        lon: Double,
        speed: Float,
        acc: Float,
        battery: Float,
        sourceName: String
    ) -> Int32 {
        var hash = foldBits(lat.bitPattern)
        hash = hash &* 31 &+ foldBits(lon.bitPattern)
        hash = hash &* 31 &+ Int32(bitPattern: speed.bitPattern)
        hash = hash &* 31 &+ Int32(bitPattern: acc.bitPattern)
        hash = hash &* 31 &+ Int32(bitPattern: battery.bitPattern)
        hash = hash &* 31 &+ deterministicStringHash(sourceName)
        return hash
    }

    /// Folds an inbound batch per sender against `previousHighWater`.
    ///
    /// - Drops any fix not strictly newer than the running per-sender high-water mark.
    /// - When a later fix in the same batch wins only on `payloadHash` inside the same
    ///   `(reportedAtSec, measuredAtSec)` second, it replaces that batch entry rather than
    ///   appending a duplicate same-second row.
    public static func foldBatch<T>(
        items: [T],
        userId: (T) -> Int64,
        stamp: (T) -> FixStamp,
        previousHighWater: [Int64: FixStamp]
    ) -> [T] {
        var highWater = previousHighWater
        var accepted: [T] = []
        accepted.reserveCapacity(items.count)
        var batchLatestIndex: [Int64: Int] = [:]

        for item in items {
            let uid = userId(item)
            let s = stamp(item)
            let stored = highWater[uid]
            guard accepts(candidate: s, stored: stored) else { continue }
            if let idx = batchLatestIndex[uid],
               let prev = stored,
               s.reportedAtSec == prev.reportedAtSec,
               s.measuredAtSec == prev.measuredAtSec
            {
                accepted[idx] = item
            } else {
                batchLatestIndex[uid] = accepted.count
                accepted.append(item)
            }
            highWater[uid] = s
        }
        return accepted
    }

    private static func foldBits(_ bits: UInt64) -> Int32 {
        Int32(truncatingIfNeeded: bits ^ (bits >> 32))
    }

    /// Java/Kotlin `String.hashCode()` equivalent (UTF-16 code units, base 31) for cross-platform determinism.
    private static func deterministicStringHash(_ s: String) -> Int32 {
        var h: Int32 = 0
        for u in s.utf16 {
            h = h &* 31 &+ Int32(u)
        }
        return h
    }
}
