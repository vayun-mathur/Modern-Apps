import Foundation

/// Peer key lookup over the live relay's binary WebSocket (`wss://api.maproj.org/api/ws`) —
/// the same GETKEY exchange the Android client uses, so both platforms read a peer's key
/// capability through one code path and one set of status codes:
///
///     client→server  [0x04][u64 target]
///     server→client  [0x05][status][u64 target][bundle…]
///
/// status: 0 = not registered, 1 = classic key only (outdated app), 2 = PQC bundle follows.
///
/// Asked on the app's live relay socket (`RelaySocket`) when it is subscribed. Otherwise
/// one request/response on a throwaway connection, deliberately with **no SUB frame**:
/// SUB is what makes the relay treat a socket as a live subscriber and fan that user's
/// locations out to it instead of the queue, so a SUB here would steal pushes from the
/// real socket. Without SUB the throwaway socket is inert apart from this exchange.
enum RelayKeyLookup {
    /// Key capability of a peer, as reported by the relay.
    enum Status: UInt8 {
        case noKey = 0
        case classic = 1
        case pqc = 2
    }

    struct KeyResult: Equatable {
        let status: Status
        /// The peer's public bundle — present only for `.pqc`.
        let bundle: Data?
    }

    private static let url: URL? = URL(string: "wss://api.maproj.org/api/ws")

    /// Matches the Android client's GETKEY timeout.
    private static let timeout: TimeInterval = 5

    static let opGetKeyRequest: UInt8 = 0x04
    static let opGetKeyResponse: UInt8 = 0x05

    /// Builds a client→server GETKEY frame: `[0x04][u64 target BE]`.
    static func buildRequestFrame(userId: Int64) -> Data {
        var request = Data([opGetKeyRequest])
        withUnsafeBytes(of: UInt64(bitPattern: userId).bigEndian) { request.append(contentsOf: $0) }
        return request
    }

    /// Looks up `userId`'s key over WebSocket. Reuses the live `RelaySocket` when subscribed;
    /// otherwise opens a bounded ephemeral WebSocket (with no SUB) and closes it cleanly.
    /// Returns nil when the socket can't be established or the reply doesn't arrive in time;
    /// callers treat that as "unknown" rather than "absent".
    static func getKey(userId: Int64) async -> KeyResult? {
        if let live = await RelaySocket.shared.getKey(userId: userId) { return live }
        guard let url = Self.url, url.scheme == "wss" else { return nil }
        let cfg = URLSessionConfiguration.ephemeral
        cfg.waitsForConnectivity = false
        cfg.timeoutIntervalForRequest = 10
        cfg.tlsMinimumSupportedProtocolVersion = .TLSv12
        let session = URLSession(configuration: cfg)
        let task = session.webSocketTask(with: url)
        task.resume()
        defer {
            task.cancel(with: .normalClosure, reason: nil)
            session.invalidateAndCancel()
        }

        let request = buildRequestFrame(userId: userId)
        return await withTaskGroup(of: KeyResult?.self) { group in
            group.addTask {
                guard (try? await task.send(.data(request))) != nil else { return nil }
                while !Task.isCancelled {
                    guard let message = try? await task.receive() else { return nil }
                    guard case .data(let frame) = message else { continue }
                    if let result = parse(frame, target: userId) { return result }
                }
                return nil
            }
            group.addTask {
                try? await Task.sleep(nanoseconds: UInt64(timeout * 1_000_000_000))
                if !Task.isCancelled {
                    task.cancel(with: .goingAway, reason: nil)
                }
                return nil
            }
            let first = await group.next() ?? nil
            group.cancelAll()
            return first
        }
    }

    /// Parses `[0x05][status][u64 target][bundle…]`, or nil if this isn't the KEYRESP for
    /// `target`.
    static func parse(_ frame: Data, target: Int64) -> KeyResult? {
        guard let reply = parseAny(frame), reply.target == target else { return nil }
        return reply.result
    }

    /// Parses any KEYRESP `[0x05][status][u64 target][bundle…]` into its target and result
    /// (shared with `RelaySocket`, which matches replies to its pending lookups).
    static func parseAny(_ frame: Data) -> (target: Int64, result: KeyResult)? {
        let bytes = [UInt8](frame)
        guard bytes.count >= 10, bytes[0] == opGetKeyResponse,
              let status = Status(rawValue: bytes[1]) else { return nil }
        var echoed: UInt64 = 0
        for i in 0..<8 { echoed = (echoed << 8) | UInt64(bytes[2 + i]) }
        let bundle = bytes.count > 10 ? Data(bytes[10...]) : nil
        return (Int64(bitPattern: echoed), KeyResult(status: status, bundle: bundle))
    }
}
