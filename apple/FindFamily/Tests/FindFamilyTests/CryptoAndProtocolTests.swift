import XCTest
import CryptoKit
@testable import FindFamily

final class CryptoAndProtocolTests: XCTestCase {

    func testLinkKeyFromSeedMatchesCrossPlatformKAT() throws {
        // Matches KAT_SEED in library/e2ee-p2p/src/main/rust/src/tests.rs
        let katSeed = Data(0..<32)
        let bundle = try PQCCrypto.linkPublicFromSeed(katSeed)
        let split = try XCTUnwrap(PQCBundle.splitPublic(bundle))
        XCTAssertTrue(split.dsaPub.isEmpty)
        let ek = try XCTUnwrap(PQCDer.rawPublic(split.kemPub, rawLength: MLKEM768.ekLength))
        let ekHex = SHA256.hash(data: Data(ek)).map { String(format: "%02x", $0) }.joined()
        XCTAssertEqual(ekHex, "27c74a3d979e6fcbdaea5a6b87968d38f60ab4f75cfeef7d521859c54865e6b3")

        let dz = PQCCrypto.expandLinkSeed(Array(katSeed))
        let kem = try MLKEM768.keyGen(seed: dz)
        let dkHex = SHA256.hash(data: Data(kem.dk)).map { String(format: "%02x", $0) }.joined()
        XCTAssertEqual(dkHex, "1e4c02fb2d2c6dcd292a6291d13feee8bc1307073409c460e6bdbfc64c93f03e")
    }

    func testPQCEncryptDecryptRoundTrip() throws {
        let (pubBundle, privBundle) = try PQCCrypto.generateIdentity()
        let plaintext = Data("hello findfamily".utf8)
        let sealed = try PQCCrypto.encryptTo(bundle: pubBundle, plaintext: plaintext)
        let opened = try PQCCrypto.decryptWithPrivateBundle(privateBundle: privBundle, sealed: sealed)
        XCTAssertEqual(opened, plaintext)
    }

    func testMLKEMRejectsInvalidModulusAndShortMessage() throws {
        let dz = PQCCrypto.expandLinkSeed(Array(0..<32))
        let kem = try MLKEM768.keyGen(seed: dz)
        var badEk = kem.ek
        badEk[0] = 0xFF
        badEk[1] = 0x0F // 0x0FFF >= 3329
        XCTAssertThrowsError(try MLKEM768.encapsulate(ek: badEk, message: [UInt8](repeating: 1, count: 32)))
        XCTAssertThrowsError(try MLKEM768.encapsulate(ek: kem.ek, message: [1, 2, 3]))
    }

    func testBase26EmptyAndRoundTrip() {
        XCTAssertNil(Base26.decode(""))
        XCTAssertNil(Base26.decode("123"))
        for id: Int64 in [0, 1, 42, 12345, Int64.max, -2] {
            XCTAssertEqual(Base26.decode(Base26.encode(id)), id)
        }
    }

    func testInviteFingerprintCrossPlatformVectors() {
        let bundle = Data((0..<3184).map { UInt8($0 % 256) })
        XCTAssertEqual(InviteFingerprint.encode(userId: 12345, publicBundle: bundle), "iXVzYL2J4imtjXPgh-dmtw")
        XCTAssertEqual(InviteFingerprint.encode(userId: -2, publicBundle: bundle), "rjnCvl7blekCiZv2q9QJOA")
        XCTAssertTrue(InviteFingerprint.matches(userId: 12345, publicBundle: bundle, expected: "iXVzYL2J4imtjXPgh-dmtw"))
        XCTAssertFalse(InviteFingerprint.matches(userId: 12345, publicBundle: bundle, expected: "bad!"))
    }

    func testTimestringDoesNotCountUpPastExpiry() {
        let expired = Date().addingTimeInterval(-300)
        XCTAssertEqual(TimeFormatting.timestring(expired, future: true), Strings.timeVerySoon)
    }

    func testHaversineAntipodalIsFinite() {
        let d = haversine(Coord(0, 0), Coord(0, 180))
        XCTAssertTrue(d.isFinite)
    }
}
