import Foundation
import OSLog

private let netLog = Logger(subsystem: "cc.findfamily.ios.swift", category: "Networking")

enum NetworkError: Error {
    case invalidURL
    case badStatus(Int)
    case badBody
}

/// Thin URLSession wrapper for JSON POST endpoints.
final class NetworkClient {
    let baseURL: URL? = URL(string: "https://api.maproj.org")
    private let session: URLSession

    init() {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 60
        cfg.timeoutIntervalForResource = 120
        cfg.waitsForConnectivity = true
        cfg.httpMaximumConnectionsPerHost = 4
        cfg.tlsMinimumSupportedProtocolVersion = .TLSv12
        self.session = URLSession(configuration: cfg)
    }

    func postJSON(path: String, jsonBody: Data) async throws -> (Data, HTTPURLResponse) {
        guard let baseURL, baseURL.scheme == "https" else {
            throw NetworkError.invalidURL
        }
        var req = URLRequest(url: baseURL.appendingPathComponent(path))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = jsonBody
        let (data, resp) = try await session.data(for: req)
        guard let http = resp as? HTTPURLResponse else { throw NetworkError.badBody }
        return (data, http)
    }
}

// MARK: - Networking singleton

/// Mirrors `Networking.kt` from Modern-Apps. Owns identity (userid, RSA + PQC key pairs),
/// registration with the server, and the encrypted publish/receive flows.
///
/// PQC support mirrors Office's Android `PqcIdentity.loadOrCreate` system:
///   - Device PQC identity uses `PQCKeyManager` which stores `ff_pqcKemPub/Priv`, `ff_pqcDsaPub/Priv`
///     (same as Android's `ff_pqc` prefix) in Keychain, with bundle format [4B kemLen][kemPub][dsaPub]
///     and sealed layout [4B encapLen][encap][aes] (aes = [12B iv][ct||tag]), KDF SHA256(BE32(1)||Z).
///   - Server parallel endpoints `/api/pqc/*` store PQC bundles separately from RSA.
///
/// This app is **post-quantum only**: it publishes to and receives from the `_pqc` queues
/// exclusively and never touches the classic RSA location/UWB queues, and it registers only a
/// PQC bundle. Publish, receive and peer key lookup ride the relay socket (`RelaySocket`)
/// when it is up; the HTTP `_pqc` endpoints here remain the fallback. Android keeps its classic fallback for other peers, but it always prefers PQC
/// when the peer has a bundle registered — which this app does on every launch.
@MainActor
final class Networking: ObservableObject {
    static let shared = Networking()

    private let client = NetworkClient()
    private(set) var userid: Int64 = 0
    // PQC identity — mirrors Office/FF Android ff_pqc prefix. FindFamily is post-quantum only.
    private var pqcPublicBundleB64: String = ""
    private var pqcIdentity: PQCIdentity?
    var pqcAvailable: Bool { pqcIdentity != nil }
    /// Our public PQC bundle, sent with every relay-socket SUB (which doubles as registration).
    var pqcPublicBundle: Data? { pqcIdentity?.publicBundle }

    private var networkIsDown = false

    /// Local platform tag included in outgoing heartbeat payloads so peers learn we're on iOS.
    static let platformTag = "ios"

    @Published private(set) var isReady = false

    private init() {}

    func start() async {
        // Stable identity: only generate userid when Keychain explicitly reports notFound
        // (never when Keychain is temporarily unavailable, e.g. iOS prewarm before first unlock).
        switch Keychain.readInt64(key: "userid") {
        case .found(let stored) where stored != 0:
            userid = stored
        case .notFound, .found:
            userid = Int64.random(in: 1...Int64.max)
            Keychain.setInt64(userid, key: "userid")
        case .error(let status):
            netLog.error("Keychain unavailable for userid (OSStatus \(status)); deferring identity init")
            return
        }

        // PQC identity — post-quantum only. Run key load/generation off the main actor.
        do {
            let id = try await Task.detached(priority: .userInitiated) {
                try PQCKeyManager.shared.identity()
            }.value
            pqcIdentity = id
            pqcPublicBundleB64 = id.publicBundle.base64EncodedString()
            netLog.info("PQC identity ready (bundleLen=\(id.publicBundle.count))")
        } catch {
            netLog.error("PQC unavailable: \(error.localizedDescription)")
            pqcIdentity = nil
            pqcPublicBundleB64 = ""
        }

        isReady = true
        ensureMeUserExists()
        // Apply any auto-toggle timers that fell due while the app was not running
        // (mirrors Android's cold-start applyDueAutoToggles in the ViewModel init).
        Database.shared.applyDueAutoToggles(now: Date())
        _ = await ensureUserExists()
    }

    /// Ensure there's a "Me" entry in the users table representing the device owner.
    /// id matches `userid` so the rest of the UI can identify it and so incoming
    /// LocationValues stored for our own id stitch together correctly.
    private func ensureMeUserExists() {
        if Database.shared.user(id: userid) == nil {
            let me = User(
                id: userid,
                name: "Me",
                photo: nil,
                locationName: "Unnamed Location",
                sendingEnabled: false,
                requestStatus: .mutualConnection,
                lastLocationChangeTime: Date(),
                encryptionKey: nil,
                pqcEncryptionKey: nil
            )
            Database.shared.upsertUser(me)
        }
    }

    // MARK: - Endpoints

    func registerPqc() async -> Bool {
        guard !pqcPublicBundleB64.isEmpty else { return false }
        let body = encodeJSON([
            "userid": .uint64(UInt64(bitPattern: userid)),
            "key": .string(pqcPublicBundleB64),
        ])
        let ok = await postBool("/api/pqc/register", body: body)
        netLog.info("registerPqc ok=\(ok) bundleLen=\(self.pqcIdentity?.publicBundle.count ?? -1)")
        return ok
    }

    func ensureUserExists() async -> Bool {
        // PQC-only: register/self-heal the post-quantum bundle. Without PQC there is nothing to
        // register and the app cannot share until the native lib is present.
        guard pqcAvailable else { return false }
        if let serverBundle = await getPqcKeyRaw(forUserid: userid) {
            if serverBundle.base64EncodedString() != pqcPublicBundleB64 {
                netLog.notice("Server PQC bundle mismatch for self; re-registering")
                return await registerPqc()
            }
            return true
        }
        return await registerPqc()
    }

    /// Post-quantum capability of a peer, used to gate connecting/sharing.
    enum PeerCrypto {
        case pqc          // peer has a PQC bundle — sharing works
        case needsUpdate  // peer has only a classic key — outdated app, must update
        case unknown      // not registered, or the lookup failed (offline)
        case keyMismatch  // the relay's bundle doesn't match the invite link's fingerprint
    }

    /// Outcome of the connect-time key check. `verifiedBundleB64` is set only when an
    /// invite fingerprint was supplied and matched, and is meant to go straight onto the
    /// `User` row being created — pinning the key that was checked, so `resolvedPqcBundle`
    /// prefers it and a later lookup can't swap in one the fingerprint never covered.
    struct PeerKeyCheck {
        let status: PeerCrypto
        let verifiedBundleB64: String?
    }

    /// Checks a peer's PQC capability "when connecting", over the relay socket. A PQC
    /// bundle → `.pqc`; only a classic key → `.needsUpdate` (show the update prompt);
    /// neither, or the lookup failed → `.unknown`.
    ///
    /// `expectedFingerprint` is the `k=` value of the invite link this came from, when
    /// there was one. The relay's bundle has to hash to it, or the result is
    /// `.keyMismatch` — this is what stops the relay handing out a key it controls
    /// instead of the sender's.
    func peerCryptoStatus(forUserid id: Int64, expectedFingerprint: String? = nil) async -> PeerKeyCheck {
        guard let res = await RelayKeyLookup.getKey(userId: id) else {
            return PeerKeyCheck(status: .unknown, verifiedBundleB64: nil)
        }
        switch res.status {
        case .pqc:
            guard let expected = expectedFingerprint else {
                return PeerKeyCheck(status: .pqc, verifiedBundleB64: nil)
            }
            guard let bundle = res.bundle, !bundle.isEmpty else {
                return PeerKeyCheck(status: .unknown, verifiedBundleB64: nil)
            }
            guard InviteFingerprint.matches(userId: id, publicBundle: bundle, expected: expected) else {
                netLog.warning("Invite fingerprint mismatch for peer")
                return PeerKeyCheck(status: .keyMismatch, verifiedBundleB64: nil)
            }
            return PeerKeyCheck(status: .pqc, verifiedBundleB64: bundle.base64EncodedString())
        case .classic:
            return PeerKeyCheck(status: .needsUpdate, verifiedBundleB64: nil)
        case .noKey:
            return PeerKeyCheck(status: .unknown, verifiedBundleB64: nil)
        }
    }

    /// The invite link to share: the https bounce page, which many messaging apps will
    /// linkify where a bare `findfamily://` URI is left as plain text. Both values ride in
    /// the fragment, which browsers never send, so the server sees only that some share
    /// page was opened. `k` is a 22-character hash of our public bundle, not the bundle
    /// itself (~4 kB base64) — the recipient fetches the key from the relay and checks it
    /// against this. Omitted when PQC is unavailable, leaving the id-only link.
    func inviteLink() -> String {
        let base = "https://maproj.org/ff/share#id=\(Base26.encode(userid))"
        guard let bundle = pqcIdentity?.publicBundle else { return base }
        return base + "&k=" + InviteFingerprint.encode(userId: userid, publicBundle: bundle)
    }

    /// Computes the quantum-safe verification "security code" (safety number) for a connection:
    /// a fingerprint of both this device's and [user]'s PQC bundles, identical on both peers.
    /// Returns nil if PQC is unavailable locally or the peer has no PQC bundle. The heavy
    /// SHA-256 ×4000 runs off the main actor.
    func securityCode(for user: User) async -> String? {
        guard pqcAvailable, let myBundle = pqcIdentity?.publicBundle,
              let peerBundle = await resolvedPqcBundle(for: user) else { return nil }
        return await Task.detached(priority: .userInitiated) {
            PQCSecurityCode.compute(myBundle: myBundle, theirBundle: peerBundle)
        }.value
    }

    /// Raw PQC bundle Data fetch (base64 decoded), for registration self-heal check.
    func getPqcKeyRaw(forUserid id: Int64) async -> Data? {
        guard pqcAvailable else { return nil }
        let body = Data(#"{"userid": \#(UInt64(bitPattern: id))}"#.utf8)
        do {
            let (data, http) = try await client.postJSON(path: "/api/pqc/getkey", jsonBody: body)
            networkIsDown = false
            guard http.statusCode == 200 else { return nil }
            guard let b64 = String(data: data, encoding: .utf8)?
                .trimmingCharacters(in: .whitespacesAndNewlines)
                .trimmingCharacters(in: CharacterSet(charactersIn: "\"")),
                  let bundleData = Data(base64Encoded: b64),
                  !bundleData.isEmpty
                else { return nil }
            return bundleData
        } catch {
            checkNetworkDown(error)
            return nil
        }
    }

    /// Fetches peer PQC bundle, caches to DB, returns Data.
    func getPqcBundle(forUserid id: Int64) async -> Data? {
        guard pqcAvailable else { return nil }
        // GETKEY on the live relay socket when it is up (no extra connection); otherwise
        // the HTTP lookup as before.
        var fetched: Data? = nil
        if let live = await RelaySocket.shared.getKey(userId: id), live.status == .pqc,
           let bundle = live.bundle, !bundle.isEmpty {
            fetched = bundle
        }
        if fetched == nil { fetched = await getPqcKeyRaw(forUserid: id) }
        if let data = fetched {
            // Overwrite rather than fill-only-if-empty, matching Android: this is only
            // reached when there was no cached bundle to prefer, and a stale value here
            // would keep us encrypting to a key the peer has already replaced. Written on
            // its own so the other columns (sharingAutoToggleAt etc.) aren't clobbered.
            if Database.shared.user(id: id) != nil {
                Database.shared.setPqcEncryptionKey(id: id, pqcEncryptionKey: data.base64EncodedString())
            }
            return data
        }
        return nil
    }

    // MARK: - Publish Location (post-quantum only)

    func publishLocation(_ location: LocationValue, toUser user: User) async -> Bool {
        var loc = location; loc.pairId = user.outboundPairId
        guard let bundle = await resolvedPqcBundle(for: user) else {
            netLog.notice("publishLocation skipped: peer has no PQC bundle")
            return false
        }
        return await publishEncryptedPqc(location: loc, recipientID: user.id, bundle: bundle) ?? false
    }

    private func resolvedPqcBundle(for user: User) async -> Data? {
        guard pqcAvailable else { return nil }
        if let b64 = user.pqcEncryptionKey, let data = Data(base64Encoded: b64), !data.isEmpty {
            return data
        }
        // Opportunistic fetch from server.
        if let data = await getPqcBundle(forUserid: user.id) {
            return data
        }
        return nil
    }

    func publishLocation(_ location: LocationValue, toLink link: TemporaryLink) async -> Bool {
        guard pqcAvailable, let b64 = link.pqcPublicKey, let bundle = Data(base64Encoded: b64), !bundle.isEmpty else {
            return false
        }
        return await publishEncryptedPqc(location: location, recipientID: link.id, bundle: bundle) ?? false
    }

    private func publishEncryptedPqc(location: LocationValue, recipientID: Int64, bundle: Data) async -> Bool? {
        guard pqcAvailable else { return nil }
        do {
            let compatible = location.toCompatible(senderPlatform: Self.platformTag, pairId: location.pairId)
            // Run ML-KEM encapsulation + AES-GCM off the main actor.
            let sealed: Data = try await Task.detached(priority: .userInitiated) {
                let json = try JSONEncoder().encode(compatible)
                return try PQCKeyManager.shared.encryptTo(bundle: bundle, plaintext: json)
            }.value
            // Relay socket first (PUB); HTTP when the socket is down or not fresh.
            if await RelaySocket.shared.publish(recipient: recipientID, isUwb: false, sealed: sealed) {
                netLog.debug("publishEncryptedPqc via ws (encLen=\(sealed.count))")
                return true
            }
            let body = encodeJSON([
                "recipientUserID": .uint64(UInt64(bitPattern: recipientID)),
                "encryptedLocation": .string(sealed.base64EncodedString()),
            ])
            let ok = await postBool("/api/location/publish_pqc", body: body)
            netLog.debug("publishEncryptedPqc via http ok=\(ok) (encLen=\(sealed.count))")
            return ok
        } catch {
            netLog.error("publishEncryptedPqc failed: \(error.localizedDescription)")
            return nil
        }
    }

    // MARK: - Receive (post-quantum only)

    /// Drains the post-quantum queue. The classic RSA queue is deliberately not read:
    /// this app publishes and receives post-quantum only, so anything sitting in the
    /// classic queue was sent by a peer that hasn't picked up our PQC key yet.
    func receiveLocations() async -> [LocationValue]? {
        return await receiveLocationsPqc()
    }

    private func receiveLocationsPqc() async -> [LocationValue]? {
        guard pqcAvailable else { return [] }
        let body = Data(#"{"userid": \#(UInt64(bitPattern: userid))}"#.utf8)
        do {
            let (data, http) = try await client.postJSON(path: "/api/location/receive_pqc", jsonBody: body)
            networkIsDown = false
            if http.statusCode == 204 || data.isEmpty { return [] }
            guard http.statusCode == 200 else {
                netLog.warning("receiveLocationsPqc: HTTP \(http.statusCode)")
                return nil
            }
            let arr = try JSONDecoder().decode([String].self, from: data)
            var out: [LocationValue] = []
            for b64 in arr {
                guard let sealed = Data(base64Encoded: b64) else {
                    netLog.debug("receiveLocationsPqc: skipped non-base64 entry")
                    continue
                }
                // Already taken from the relay socket (a requeued un-ACKed frame).
                if RelayDedup.shared.contains(sealed) { continue }
                RelayDedup.shared.insert(sealed)
                if let loc = await decodeLocation(sealed: sealed) { out.append(loc) }
            }
            netLog.debug("receiveLocationsPqc decoded \(out.count) location(s)")
            return out
        } catch {
            checkNetworkDown(error)
            return nil
        }
    }

    /// Decrypts one sealed location off the main actor (HTTP drain or relay-socket push) and
    /// records the sender's platform tag. Nil on decrypt/parse failure.
    func decodeLocation(sealed: Data) async -> LocationValue? {
        do {
            let comp: LocationValueCompatible = try await Task.detached(priority: .userInitiated) {
                let plain = try PQCKeyManager.shared.decrypt(sealed: sealed)
                return try JSONDecoder().decode(LocationValueCompatible.self, from: plain)
            }.value
            let loc = comp.toLocationValue()
            if loc.userid != userid,
               let platform = comp.senderPlatform,
               let u = Database.shared.user(id: loc.userid),
               u.platform != platform {
                Database.shared.setPlatform(id: loc.userid, platform: platform)
            }
            return loc
        } catch {
            netLog.warning("decodeLocation decrypt/parse failure: \(error.localizedDescription)")
            return nil
        }
    }

    /// Decrypts one sealed UWB envelope off the main actor (HTTP drain or relay-socket push).
    func decodeUwb(sealed: Data) async -> UwbEnvelope? {
        do {
            return try await Task.detached(priority: .userInitiated) {
                let plain = try PQCKeyManager.shared.decrypt(sealed: sealed)
                return try JSONDecoder().decode(UwbEnvelope.self, from: plain)
            }.value
        } catch {
            netLog.warning("decodeUwb decrypt/parse failure: \(error.localizedDescription)")
            return nil
        }
    }

    // MARK: - UWB session-setup channel (post-quantum only)

    /// Publishes [envelope] to [recipientID] via the peer's PQC bundle. Returns false if the peer
    /// has no PQC bundle (they are on an outdated app).
    func publishUwbMessage(_ envelope: UwbEnvelope, to recipientID: Int64) async -> Bool {
        guard pqcAvailable else { return false }
        var pqcBundle: Data? = nil
        if let user = Database.shared.user(id: recipientID),
           let b64 = user.pqcEncryptionKey,
           let data = Data(base64Encoded: b64), !data.isEmpty {
            pqcBundle = data
        } else if let data = await getPqcBundle(forUserid: recipientID) {
            pqcBundle = data
        }
        guard let bundle = pqcBundle else {
            netLog.notice("publishUwbMessage skipped: peer has no PQC bundle")
            return false
        }
        return await publishUwbMessagePqc(envelope, to: recipientID, bundle: bundle) ?? false
    }

    private func publishUwbMessagePqc(_ envelope: UwbEnvelope, to recipientID: Int64, bundle: Data) async -> Bool? {
        guard pqcAvailable else { return nil }
        do {
            let sealed: Data = try await Task.detached(priority: .userInitiated) {
                let json = try JSONEncoder().encode(envelope)
                return try PQCKeyManager.shared.encryptTo(bundle: bundle, plaintext: json)
            }.value
            if await RelaySocket.shared.publish(recipient: recipientID, isUwb: true, sealed: sealed) {
                netLog.debug("publishUwbMessagePqc sent via ws")
                return true
            }
            let body = encodeJSON([
                "recipientUserID": .uint64(UInt64(bitPattern: recipientID)),
                "encryptedLocation": .string(sealed.base64EncodedString()),
            ])
            let ok = await postBool("/api/uwb/publish_pqc", body: body)
            netLog.debug("publishUwbMessagePqc sent via http ok=\(ok)")
            return ok
        } catch {
            netLog.error("publishUwbMessagePqc encrypt failed: \(error.localizedDescription)")
            return nil
        }
    }

    /// Drains incoming UWB envelopes from the PQC queue (post-quantum only).
    func receiveUwbMessages() async -> [UwbEnvelope]? {
        return await receiveUwbMessagesPqc()
    }

    private func receiveUwbMessagesPqc() async -> [UwbEnvelope]? {
        guard pqcAvailable else { return [] }
        let body = Data(#"{"userid": \#(UInt64(bitPattern: userid))}"#.utf8)
        do {
            let (data, http) = try await client.postJSON(path: "/api/uwb/receive_pqc", jsonBody: body)
            networkIsDown = false
            if http.statusCode == 204 || data.isEmpty { return [] }
            guard http.statusCode == 200 else { return nil }
            let arr = try JSONDecoder().decode([String].self, from: data)
            var out: [UwbEnvelope] = []
            for b64 in arr {
                guard let sealed = Data(base64Encoded: b64) else { continue }
                if RelayDedup.shared.contains(sealed) { continue }
                RelayDedup.shared.insert(sealed)
                if let env = await decodeUwb(sealed: sealed) { out.append(env) }
            }
            return out
        } catch {
            checkNetworkDown(error)
            return nil
        }
    }

    // MARK: - Helpers

    private func postBool(_ path: String, body: Data) async -> Bool {
        do {
            let (_, http) = try await client.postJSON(path: path, jsonBody: body)
            networkIsDown = false
            // Server returns 200 *or* 204 No Content on success for register/publish.
            return (200..<300).contains(http.statusCode)
        } catch {
            checkNetworkDown(error)
            return false
        }
    }

    private func checkNetworkDown(_ error: Error) {
        if !networkIsDown {
            netLog.warning("Network error: \(error.localizedDescription)")
        }
        networkIsDown = true
    }
}

// MARK: - Minimal JSON encoder that preserves UInt64 unquoted

/// We need numeric values for `userid` etc. to remain unquoted JSON numbers, even when they
/// exceed `Int64.max` (since the Android side encodes them as `ULong`). JSONEncoder handles
/// `UInt64` as a number for values that fit, so this is a simple wrapper that keeps the
/// per-key types explicit.
private enum JSONValue {
    case string(String)
    case uint64(UInt64)
    case int64(Int64)
    case double(Double)
    case bool(Bool)
}

private func encodeJSON(_ dict: [String: JSONValue]) -> Data {
    var parts: [String] = []
    // Preserve insertion order by iterating over keys array — Swift dictionary literals
    // don't preserve order, but the server is fine with any ordering.
    for (k, v) in dict {
        parts.append("\(quote(k)):\(serialize(v))")
    }
    return Data("{\(parts.joined(separator: ","))}".utf8)
}

private func serialize(_ value: JSONValue) -> String {
    switch value {
    case .string(let s): return quote(s)
    case .uint64(let n): return String(n)
    case .int64(let n): return String(n)
    case .double(let d): return String(d)
    case .bool(let b): return b ? "true" : "false"
    }
}

private func quote(_ s: String) -> String {
    var out = "\""
    for ch in s.unicodeScalars {
        switch ch {
        case "\"": out += "\\\""
        case "\\": out += "\\\\"
        case "\n": out += "\\n"
        case "\r": out += "\\r"
        case "\t": out += "\\t"
        default:
            if ch.value < 0x20 {
                out += String(format: "\\u%04x", ch.value)
            } else {
                out.unicodeScalars.append(ch)
            }
        }
    }
    out += "\""
    return out
}
