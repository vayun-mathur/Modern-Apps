import Foundation
import OSLog

private let pqcLog = Logger(subsystem: "cc.findfamily.ios.swift", category: "PQCKeyManager")

// MARK: - PQC Key Manager (iOS mirror of Android PqcIdentity.loadOrCreate)
//
// Reuses the *exact same* cryptographic core as Office's Android e2ee-p2p module:
//   - ML-KEM-768 for encryption (key encapsulation + AES-256-GCM)
//   - ML-DSA-65 for signatures (reserved for future roster changes, but part of bundle)
//   - Keys as DER, byte-compatible with Bouncy Castle encoding (fixed SPKI/PKCS#8 prefixes)
//   - Bundle format [4B kemLen BE][kemPubDer][dsaPubDer] as in `Pqc.kt:bundle`
//   - KDF SHA256(BE32(1) || rawSS) as in lib.rs `concat_kdf_sha256`
//
// Storage: 4 separate Keychain entries (to stay under 4KB generic-password limit per item):
//   ff_pqcKemPub, ff_pqcKemPriv, ff_pqcDsaPub, ff_pqcDsaPriv
// This mirrors `PqcIdentity.kt` which stores `${prefix}KemPub/Priv`, `DsaPub/Priv` via E2eeKeyStore.
//
// This class is deliberately independent of Office — prefix `ff_pqc` ensures FindFamily PQC keys
// don't collide with any future Office iOS implementation that might use `office` prefix.

final class PQCKeyManager: @unchecked Sendable {
    static let shared = PQCKeyManager()

    // Keychain account names — use ff_pqc prefix matching Android's "ff_pqc" prefix.
    private enum KC {
        static let kemPub = "ff_pqcKemPub"
        static let kemPriv = "ff_pqcKemPriv"
        static let dsaPub = "ff_pqcDsaPub"
        static let dsaPriv = "ff_pqcDsaPriv"
        static let publicBundle = "ff_pqcPublicBundle" // cached bundle for fast register
    }

    private var _kemPub: Data?
    private var _kemPriv: Data?
    private var _dsaPub: Data?
    private var _dsaPriv: Data?
    private var _publicBundle: Data?
    private var _privateBundle: Data?

    private var isLoaded = false
    private let loadQueue = DispatchQueue(label: "cc.findfamily.pqc.keymanager")

    private init() {}

    // MARK: - Load / Create (mirrors PqcIdentity.loadOrCreate)

    /// Returns the device PQC identity, generating + persisting on first use.
    /// Throws if Keychain is inaccessible (e.g. before first unlock) or generation fails.
    func identity() throws -> PQCIdentity {
        return try loadQueue.sync {
            if isLoaded, let pubB = _publicBundle, let privB = _privateBundle,
               let kemPriv = _kemPriv, let kemPub = _kemPub {
                return PQCIdentity(publicBundle: pubB, privateBundle: privB,
                                   kemPublic: kemPub, kemPrivate: kemPriv,
                                   dsaPublic: _dsaPub, dsaPrivate: _dsaPriv)
            }

            // Read all 4 entries, distinguishing "not found" from transient Keychain errors
            // (e.g. errSecInteractionNotAllowed during prewarm) so a locked Keychain never
            // triggers regenerating and overwriting the user's real identity.
            func readRequired(_ key: String) throws -> Data? {
                switch Keychain.readData(key: key) {
                case .found(let data): return data
                case .notFound: return nil
                case .error(let status):
                    throw NSError(domain: "pqc_keymanager", code: Int(status), userInfo: [
                        NSLocalizedDescriptionKey: "Keychain read failed for \(key) (OSStatus \(status))",
                    ])
                }
            }

            let storedKemPub = try readRequired(KC.kemPub)
            let storedKemPriv = try readRequired(KC.kemPriv)
            let storedDsaPub = try readRequired(KC.dsaPub)
            let storedDsaPriv = try readRequired(KC.dsaPriv)

            // Restore only when all 4 keys are present with valid DER lengths.
            let expectedKemPubLen = PQCDer.kemPubPrefix.count + MLKEM768.ekLength
            let expectedDsaPubLen = PQCDer.dsaPubPrefix.count + MLDSA65.publicKeyLength
            if let kemPub = storedKemPub,
               let kemPriv = storedKemPriv,
               let dsaPub = storedDsaPub,
               let dsaPriv = storedDsaPriv,
               kemPub.count == expectedKemPubLen,
               kemPriv.count >= MLKEM768.dkLength,
               dsaPub.count == expectedDsaPubLen,
               dsaPriv.count >= MLDSA65.privateKeyLength {
                let pubBundle = PQCBundle.buildPublic(kemPub: kemPub, dsaPub: dsaPub)
                let privBundle = PQCBundle.buildPrivate(kemPriv: kemPriv, dsaPriv: dsaPriv)
                _kemPub = kemPub
                _kemPriv = kemPriv
                _dsaPub = dsaPub
                _dsaPriv = dsaPriv
                _publicBundle = pubBundle
                _privateBundle = privBundle
                isLoaded = true
                Keychain.setData(pubBundle, key: KC.publicBundle) // cache
                pqcLog.info("Restored PQC identity from Keychain (pubBundle=\(pubBundle.count)B)")
                return PQCIdentity(publicBundle: pubBundle, privateBundle: privBundle,
                                   kemPublic: kemPub, kemPrivate: kemPriv,
                                   dsaPublic: dsaPub, dsaPrivate: dsaPriv)
            }

            // Generate a fresh consistent 4-key set and persist all 4 together so an incomplete
            // or corrupt leftover key can never be paired with a newly generated partner key.
            let (pubBundle, privBundle) = try PQCCrypto.generateIdentity()
            guard let (kemPriv, dsaPriv) = PQCBundle.splitPrivate(privBundle),
                  let (kemPub, dsaPub) = PQCBundle.splitPublic(pubBundle) else {
                throw NSError(domain: "pqc_keymanager", code: -1, userInfo: [NSLocalizedDescriptionKey: "generated bundles invalid"])
            }

            Keychain.setData(kemPub, key: KC.kemPub)
            Keychain.setData(kemPriv, key: KC.kemPriv)
            Keychain.setData(dsaPub, key: KC.dsaPub)
            Keychain.setData(dsaPriv, key: KC.dsaPriv)

            _kemPub = kemPub
            _kemPriv = kemPriv
            _dsaPub = dsaPub
            _dsaPriv = dsaPriv
            _publicBundle = pubBundle
            _privateBundle = privBundle
            isLoaded = true
            Keychain.setData(pubBundle, key: KC.publicBundle)

            pqcLog.info("Generated fresh PQC identity (pubBundle=\(pubBundle.count)B)")

            return PQCIdentity(publicBundle: pubBundle, privateBundle: privBundle,
                               kemPublic: kemPub, kemPrivate: kemPriv,
                               dsaPublic: dsaPub, dsaPrivate: dsaPriv)
        }
    }

    /// Attempts to load identity without generating. Returns nil if not present or native unavailable.
    func existingIdentity() -> PQCIdentity? {
        try? identity()
    }

    /// Indicates whether PQC is available on this build (native lib linked and identity loadable).
    var isAvailable: Bool {
        (try? identity()) != nil
    }

    /// Returns the public bundle base64 for registration (like Android `Base64.encode(publicBundle)`).
    func publicBundleB64() throws -> String {
        try identity().publicBundle.base64EncodedString()
    }

    // MARK: - Share links (TemporaryLink)

    /// Generate a fresh share-link key. The link is ML-KEM only and derived from a 32-byte
    /// seed; the seed (base64url, unpadded) is what goes in the URL fragment, and the public
    /// bundle is what locations get encrypted to.
    func generateLinkKey() throws -> (seedB64Url: String, publicB64: String) {
        let (seed, pubBundle) = try PQCCrypto.generateLinkKey()
        let seedB64Url = seed.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
        return (seedB64Url, pubBundle.base64EncodedString())
    }

    // MARK: - Encrypt / Decrypt helpers (mirror Pqc.encryptTo / decrypt)

    func encryptTo(bundle: Data, plaintext: Data) throws -> Data {
        try PQCCrypto.encryptTo(bundle: bundle, plaintext: plaintext)
    }

    func decrypt(sealed: Data) throws -> Data {
        // Decrypt using our KEM private DER (from identity).
        let id = try identity()
        return try PQCCrypto.decrypt(kemPrivateDer: id.kemPrivate, sealed: sealed)
    }

    func decryptWithPrivateBundle(privateBundle: Data, sealed: Data) throws -> Data {
        try PQCCrypto.decryptWithPrivateBundle(privateBundle: privateBundle, sealed: sealed)
    }
}

// MARK: - In-memory identity value type

struct PQCIdentity: Sendable {
    let publicBundle: Data
    let privateBundle: Data
    let kemPublic: Data
    let kemPrivate: Data
    let dsaPublic: Data?
    let dsaPrivate: Data?

    func securityCode(with peerBundle: Data) -> String {
        PQCSecurityCode.compute(myBundle: publicBundle, theirBundle: peerBundle)
    }
}
