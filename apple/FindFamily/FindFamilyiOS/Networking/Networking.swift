import Foundation
import OSLog

private let netLog = Logger(subsystem: "cc.findfamily.ios.swift", category: "Networking")

// MARK: - Networking singleton

/// Mirrors `Networking.kt` from Modern-Apps — **WebSocket only**.
///
/// Owns identity (`userid`, PQC key pair), key lookup/registration, and the encrypted
/// location & UWB publish/decode flows. Every server interaction (register on `SUB_RELIABLE`/`SUB`,
/// peer key lookup via `GETKEY`, location/UWB publish via `PUB`, and inbound backlog/live delivery
/// via `MSG_SEQ`+`ACK`/`MSG`) rides `wss://api.maproj.org/api/ws` through `RelaySocket` and
/// `RelayKeyLookup`. There are deliberately zero HTTP API requests and zero HTTP fallbacks.
///
/// PQC support mirrors Office/FindFamily Android's `PqcIdentity.loadOrCreate` system:
///   - Device PQC identity uses `PQCKeyManager` (`ff_pqcKemPub/Priv`, `ff_pqcDsaPub/Priv`
///     in Keychain), with bundle format `[4B kemLen][kemPub][dsaPub]` and sealed layout
///     `[4B encapLen][encap][aes]` (`aes = [12B iv][ct||tag]`), KDF `SHA256(BE32(1)||Z)`.
///   - This app is **post-quantum only**: there is no classic RSA identity or queue.
@MainActor
final class Networking: ObservableObject {
    static let shared = Networking()

    /// Base for generated browser share links (`\(shareBase)/<base26-id>#s=<seed>`).
    /// User-shared URL, not an app API call.
    static let shareBase = "https://api.maproj.org/view"

    private(set) var userid: Int64 = 0
    // PQC identity — mirrors Office/FF Android ff_pqc prefix. FindFamily is post-quantum only.
    private var pqcIdentity: PQCIdentity?
    var pqcAvailable: Bool { pqcIdentity != nil }
    /// Our public PQC bundle, sent with every relay-socket SUB_RELIABLE/SUB (which doubles as registration).
    var pqcPublicBundle: Data? { pqcIdentity?.publicBundle }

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
            netLog.info("PQC identity ready (bundleLen=\(id.publicBundle.count))")
        } catch {
            netLog.error("PQC unavailable: \(error.localizedDescription)")
            pqcIdentity = nil
        }

        isReady = true
        ensureMeUserExists()
        // Apply any auto-toggle timers that fell due while the app was not running
        // (mirrors Android's cold-start applyDueAutoToggles in the ViewModel init).
        Database.shared.applyDueAutoToggles(now: Date())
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

    // MARK: - Registration & Key Lookup (WebSocket only)

    /// Registers our PQC public bundle on the relay via `SUB_RELIABLE`/`SUB`.
    func registerPqc() async -> Bool {
        guard pqcAvailable, let bundle = pqcIdentity?.publicBundle, !bundle.isEmpty else { return false }
        let ok = await RelaySocket.shared.registerPqcBundle()
        netLog.info("registerPqc via ws ok=\(ok) bundleLen=\(bundle.count)")
        return ok
    }

    /// Verifies our PQC bundle on the relay via `GETKEY` and re-registers via `SUB_RELIABLE`
    /// if absent or mismatched.
    func ensureUserExists() async -> Bool {
        guard pqcAvailable, let myBundle = pqcIdentity?.publicBundle, !myBundle.isEmpty else { return false }
        if let serverBundle = await getPqcKeyRaw(forUserid: userid) {
            if serverBundle != myBundle {
                netLog.notice("Server PQC bundle mismatch for self; re-registering over ws")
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

    /// Checks a peer's PQC capability "when connecting", over the relay WebSocket. A PQC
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
    /// a fingerprint of both this device's and `user`'s PQC bundles, identical on both peers.
    /// Returns nil if PQC is unavailable locally or the peer has no PQC bundle. The heavy
    /// SHA-256 ×4000 runs off the main actor.
    func securityCode(for user: User) async -> String? {
        guard pqcAvailable, let myBundle = pqcIdentity?.publicBundle,
              let peerBundle = await resolvedPqcBundle(for: user) else { return nil }
        return await Task.detached(priority: .userInitiated) {
            PQCSecurityCode.compute(myBundle: myBundle, theirBundle: peerBundle)
        }.value
    }

    /// Raw PQC bundle fetch over WebSocket (`GETKEY` on live socket, else ephemeral WS).
    func getPqcKeyRaw(forUserid id: Int64) async -> Data? {
        guard pqcAvailable else { return nil }
        guard let res = await RelayKeyLookup.getKey(userId: id),
              res.status == .pqc,
              let bundle = res.bundle,
              !bundle.isEmpty else {
            return nil
        }
        return bundle
    }

    /// Fetches peer PQC bundle over WebSocket, caches to DB, and returns raw bundle Data.
    func getPqcBundle(forUserid id: Int64) async -> Data? {
        guard let data = await getPqcKeyRaw(forUserid: id) else { return nil }
        // Overwrite rather than fill-only-if-empty, matching Android: this is only
        // reached when there was no cached bundle to prefer, and a stale value here
        // would keep us encrypting to a key the peer has already replaced. Written on
        // its own so the other columns (sharingAutoToggleAt etc.) aren't clobbered.
        if Database.shared.user(id: id) != nil {
            Database.shared.setPqcEncryptionKey(id: id, pqcEncryptionKey: data.base64EncodedString())
        }
        return data
    }

    // MARK: - Publish Location (post-quantum, WebSocket only)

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
        // Opportunistic fetch from server over WebSocket.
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
            let ok = await RelaySocket.shared.publish(recipient: recipientID, isUwb: false, sealed: sealed)
            netLog.debug("publishEncryptedPqc via ws ok=\(ok) (encLen=\(sealed.count))")
            return ok
        } catch {
            netLog.error("publishEncryptedPqc failed: \(error.localizedDescription)")
            return nil
        }
    }

    // MARK: - Inbound Decryption (called by RelaySocket)

    /// Decrypts one sealed location off the main actor and records the sender's platform tag.
    /// Nil on decrypt/parse failure.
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

    /// Decrypts one sealed UWB envelope off the main actor.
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

    // MARK: - UWB session-setup channel (post-quantum, WebSocket only)

    /// Publishes `envelope` to `recipientID` via the peer's PQC bundle over WebSocket.
    /// Returns false if the peer has no PQC bundle (they are on an outdated app) or the
    /// relay is unreachable.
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
            let ok = await RelaySocket.shared.publish(recipient: recipientID, isUwb: true, sealed: sealed)
            netLog.debug("publishUwbMessagePqc via ws ok=\(ok)")
            return ok
        } catch {
            netLog.error("publishUwbMessagePqc encrypt failed: \(error.localizedDescription)")
            return nil
        }
    }
}
