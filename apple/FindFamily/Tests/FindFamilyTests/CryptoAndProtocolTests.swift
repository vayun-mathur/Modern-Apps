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

    // MARK: - Relay WebSocket Binary Wire Protocol

    @MainActor
    func testRelaySubscribeFramesMatchAndroidAndServer() {
        let uid: Int64 = 0x0102_0304_0506_0708
        let bundle = Data([0xAA, 0xBB, 0xCC])

        let subReliable = RelaySocket.buildSubscribeFrame(reliable: true, userId: uid, pqcPublicBundle: bundle)
        XCTAssertEqual(
            [UInt8](subReliable),
            [0x0D, 0x01, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0xAA, 0xBB, 0xCC]
        )

        let subLegacy = RelaySocket.buildSubscribeFrame(reliable: false, userId: -2, pqcPublicBundle: nil)
        XCTAssertEqual(
            [UInt8](subLegacy),
            [0x01, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFE]
        )
    }

    @MainActor
    func testRelayPublishAckAndServerFrameParsing() {
        let payload = Data([0xDE, 0xAD, 0xBE, 0xEF])

        let pubLoc = RelaySocket.buildPublishFrame(recipient: 42, isUwb: false, sealed: payload)
        XCTAssertEqual(
            [UInt8](pubLoc),
            [0x02, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x2A, 0xDE, 0xAD, 0xBE, 0xEF]
        )

        let pubUwb = RelaySocket.buildPublishFrame(recipient: -1, isUwb: true, sealed: payload)
        XCTAssertEqual(
            [UInt8](pubUwb),
            [0x02, 0x01, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xDE, 0xAD, 0xBE, 0xEF]
        )

        let ack = RelaySocket.buildAckFrame(seq: 0x0000_0000_0000_0102)
        XCTAssertEqual([UInt8](ack), [0x0F, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x01, 0x02])

        let subAckFrame = Data([0x10, 0x01, 0x00, 0x4B, 0x00, 0x40]) // v1, idle=75s, inflight=64
        let parsedSubAck = RelaySocket.parseSubAck(subAckFrame)
        XCTAssertEqual(parsedSubAck?.version, 1)
        XCTAssertEqual(parsedSubAck?.idleTimeoutSecs, 75)
        XCTAssertEqual(parsedSubAck?.inflightMax, 64)

        let msgSeqFrame = Data([0x0E, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x07, 0xCA, 0xFE])
        let parsedMsgSeq = RelaySocket.parseMsgSeq(msgSeqFrame)
        XCTAssertEqual(parsedMsgSeq?.isUwb, true)
        XCTAssertEqual(parsedMsgSeq?.seq, 7)
        XCTAssertEqual(parsedMsgSeq?.payload, Data([0xCA, 0xFE]))

        let msgFrame = Data([0x03, 0x00, 0x01, 0x02])
        let parsedMsg = RelaySocket.parseMsg(msgFrame)
        XCTAssertEqual(parsedMsg?.isUwb, false)
        XCTAssertEqual(parsedMsg?.payload, Data([0x01, 0x02]))
    }

    func testRelayGetKeyRequestAndResponseParsing() {
        let req = RelayKeyLookup.buildRequestFrame(userId: 0x0102_0304_0506_0708)
        XCTAssertEqual([UInt8](req), [0x04, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08])

        let pqcResp = Data([0x05, 0x02, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFE, 0x11, 0x22])
        let parsed = RelayKeyLookup.parseAny(pqcResp)
        XCTAssertEqual(parsed?.target, -2)
        XCTAssertEqual(parsed?.result.status, .pqc)
        XCTAssertEqual(parsed?.result.bundle, Data([0x11, 0x22]))

        let classicResp = Data([0x05, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x2A])
        let parsedClassic = RelayKeyLookup.parse(classicResp, target: 42)
        XCTAssertEqual(parsedClassic?.status, .classic)
        XCTAssertNil(parsedClassic?.bundle)
        XCTAssertNil(RelayKeyLookup.parse(classicResp, target: 99))
    }
}
