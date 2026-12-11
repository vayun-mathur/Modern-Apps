import Foundation
import Security
import CryptoKit
import OSLog

private let keychainLog = Logger(subsystem: "cc.findfamily.ios.swift", category: "Keychain")

// MARK: - Keychain wrapper

enum Keychain {
    private static let service = "cc.findfamily.ios.swift"

    static func setData(_ data: Data, key: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
        ]
        let attributes: [String: Any] = [
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]
        let updateStatus = SecItemUpdate(query as CFDictionary, attributes as CFDictionary)
        if updateStatus == errSecSuccess {
            return
        }
        if updateStatus != errSecItemNotFound {
            keychainLog.error("Keychain update failed for key \(key, privacy: .public) (OSStatus \(updateStatus))")
            SecItemDelete(query as CFDictionary)
        }
        var addQuery = query
        addQuery[kSecValueData as String] = data
        addQuery[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        let addStatus = SecItemAdd(addQuery as CFDictionary, nil)
        if addStatus != errSecSuccess {
            keychainLog.error("Keychain add failed for key \(key, privacy: .public) (OSStatus \(addStatus))")
        }
    }

    enum ReadResult {
        case found(Data)
        case notFound
        case error(OSStatus)
    }

    static func readData(key: String) -> ReadResult {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var result: AnyObject?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecSuccess, let data = result as? Data {
            return .found(data)
        }
        if status == errSecItemNotFound {
            return .notFound
        }
        return .error(status)
    }

    static func getData(key: String) -> Data? {
        if case .found(let data) = readData(key: key) { return data }
        return nil
    }

    static func delete(key: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
        ]
        SecItemDelete(query as CFDictionary)
    }

    static func setString(_ s: String, key: String) {
        setData(Data(s.utf8), key: key)
    }

    static func getString(key: String) -> String? {
        getData(key: key).flatMap { String(data: $0, encoding: .utf8) }
    }

    static func setInt64(_ v: Int64, key: String) {
        var x = v
        setData(Data(bytes: &x, count: 8), key: key)
    }

    enum Int64ReadResult {
        case found(Int64)
        case notFound
        case error(OSStatus)
    }

    static func readInt64(key: String) -> Int64ReadResult {
        switch readData(key: key) {
        case .found(let data):
            guard data.count == 8 else { return .notFound }
            return .found(data.withUnsafeBytes { $0.loadUnaligned(as: Int64.self) })
        case .notFound:
            return .notFound
        case .error(let status):
            return .error(status)
        }
    }

    static func getInt64(key: String) -> Int64? {
        if case .found(let value) = readInt64(key: key) { return value }
        return nil
    }
}

// MARK: - Security code formatting (safety numbers)

/// Formats an iterated hash into a 6-group, 5-digit safety number, and runs the shared
/// canonical-order iterated-SHA256 computation. Identical to Kotlin `SecurityCode`.
/// Used by the post-quantum safety number (`PQCSecurityCode`).
enum SecurityCodeFormat {
    static let iterations = 4000

    /// SHA-256(a) and SHA-256(b) are combined in canonical (sorted) order, then hashed
    /// `iterations` times, then formatted. Both peers compute the same code regardless of role.
    static func compute(_ aDigestInput: Data, _ bDigestInput: Data) -> String {
        let a = sha256(aDigestInput)
        let b = sha256(bDigestInput)
        var h = a.lexicographicallyPrecedes(b) ? a + b : b + a
        for _ in 0..<iterations { h = sha256(h) }
        return format(h)
    }

    static func sha256(_ d: Data) -> Data { Data(SHA256.hash(data: d)) }

    /// 6 groups of 5 bytes → big-endian UInt64 → `% 100000`, zero-padded, space-separated.
    static func format(_ h: Data) -> String {
        var sb = ""
        var idx = 0
        for group in 0..<6 {
            guard idx + 5 <= h.count else { break }
            var v: UInt64 = 0
            for j in 0..<5 { v = (v << 8) | UInt64(h[h.startIndex + idx + j]) }
            if group > 0 { sb.append(" ") }
            sb.append(String(format: "%05llu", v % 100000))
            idx += 5
        }
        return sb
    }
}

// MARK: - Base26

/// Encodes a Long id using uppercase A..Z digits. Mirrors `encodeBase26` in the Modern-Apps library.
enum Base26 {
    private static let digits = Array("ABCDEFGHIJKLMNOPQRSTUVWXYZ")

    static func encode(_ value: Int64) -> String {
        if value == 0 { return "A" }
        let n = UInt64(bitPattern: value)
        var result = ""
        var v = n
        repeat {
            result.append(digits[Int(v % 26)])
            v /= 26
        } while v > 0
        return String(result.reversed())
    }

    static func decode(_ s: String) -> Int64? {
        guard !s.isEmpty else { return nil }
        var v: UInt64 = 0
        for ch in s.uppercased() {
            guard let idx = digits.firstIndex(of: ch) else { return nil }
            let (shifted, mulOverflow) = v.multipliedReportingOverflow(by: 26)
            guard !mulOverflow else { return nil }
            let (next, addOverflow) = shifted.addingReportingOverflow(UInt64(idx))
            guard !addOverflow else { return nil }
            v = next
        }
        return Int64(bitPattern: v)
    }
}

extension Int64 {
    /// Convenience: `myId.base26`.
    var base26: String { Base26.encode(self) }
}

// MARK: - Invite fingerprint

/// Short fingerprint of a public bundle, small enough to ride in an invite link.
/// Byte-identical to Kotlin `InviteFingerprint`.
///
/// A PQC bundle is ~3.1 kB, so the key itself cannot travel in a URL. An invite carries
/// this truncated digest instead; the recipient still fetches the full bundle from the
/// relay and checks that it hashes to what the link said, which removes the relay's
/// ability to substitute a key of its own. The user id is hashed in so a fingerprint
/// lifted from one invite cannot be presented as another user's.
///
/// Cross-platform test vectors, asserted on the Android side in `InviteFingerprintTest`
/// (`matches_the_cross_platform_test_vector`). With `publicBundle` = 3184 bytes where
/// byte *i* is `i % 256`:
///
///     userId  12345  ->  "iXVzYL2J4imtjXPgh-dmtw"
///     userId     -2  ->  "rjnCvl7blekCiZv2q9QJOA"
///
/// A link minted on one platform has to verify on the other, so changing the domain
/// string, the id width, or `length` here breaks live invites in both directions.
enum InviteFingerprint {
    /// Truncated digest length. 16 bytes encodes to 22 unpadded base64url characters.
    static let length = 16

    private static let domain = "ff-invite-v1"

    /// `SHA-256(domain || u64be(userId) || publicBundle)`, truncated to `length`.
    static func compute(userId: Int64, publicBundle: Data) -> Data {
        var input = Data(domain.utf8)
        // Big-endian over the *bit pattern*, so a negative id hashes to the same bytes
        // the Kotlin side produces for the matching ULong.
        withUnsafeBytes(of: UInt64(bitPattern: userId).bigEndian) { input.append(contentsOf: $0) }
        input.append(publicBundle)
        return Data(SecurityCodeFormat.sha256(input).prefix(length))
    }

    /// The `k=` value of a share link: unpadded base64url.
    static func encode(userId: Int64, publicBundle: Data) -> String {
        base64urlEncode(compute(userId: userId, publicBundle: publicBundle))
    }

    /// Whether `publicBundle` is the one `expected` (unpadded base64url) names. A
    /// malformed or truncated value fails rather than being skipped, so a mangled link
    /// counts as unverified instead of silently trusting whatever the relay returned.
    static func matches(userId: Int64, publicBundle: Data, expected: String) -> Bool {
        guard let want = base64urlDecode(expected), want.count == length else { return false }
        return want == compute(userId: userId, publicBundle: publicBundle)
    }

    static func base64urlEncode(_ data: Data) -> String {
        data.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }

    static func base64urlDecode(_ s: String) -> Data? {
        var b64 = s
            .replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        // Data(base64Encoded:) rejects unpadded input, and links carry it unpadded.
        let remainder = b64.count % 4
        if remainder != 0 { b64 += String(repeating: "=", count: 4 - remainder) }
        return Data(base64Encoded: b64)
    }
}
