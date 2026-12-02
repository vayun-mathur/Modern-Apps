import XCTest
@testable import FindFamily

final class ShareAcceptDialogTests: XCTestCase {

    // MARK: - Share dialog

    func testShareDialogShowsOnlyMyIDAndShareInviteLinkButton() {
        let model = ShareInviteDialogModel(
            myIDString: "ABCDE",
            inviteLink: "https://ma.vayunmathur.com/ff/share#id=ABCDE&k=abc-123_"
        )
        XCTAssertEqual(model.presentedFields, [.myID, .shareInviteLinkButton])
        XCTAssertEqual(model.myIDString, "ABCDE")
        XCTAssertFalse(model.showsContactInfo)
    }

    func testShareDialogInviteLinkShapeIsUnchanged() {
        // Same link shape as before the strip: https bounce page, id and
        // fingerprint in the fragment. Android builds the identical shape.
        let link = "https://ma.vayunmathur.com/ff/share#id=ABCDE&k=abc-123_"
        let model = ShareInviteDialogModel(myIDString: "ABCDE", inviteLink: link)
        XCTAssertEqual(model.inviteLink, link)
        XCTAssertTrue(model.inviteLink.hasPrefix("https://"))
        XCTAssertTrue(model.inviteLink.contains("#id=ABCDE"))
        XCTAssertTrue(model.inviteLink.contains("&k="))
    }

    // MARK: - Accept dialog

    func testAcceptDialogIDIsHardcodedPrefilledAndNotEditable() {
        let model = AcceptPersonDialogModel(
            contactID: 12345, existingName: "Ada", existingPhoto: nil,
            existingStatus: nil, myID: 999
        )
        XCTAssertFalse(model.isIDEditable)
        XCTAssertEqual(model.contactID, 12345)
        XCTAssertEqual(model.contactIDString, Base26.encode(12345))
        XCTAssertEqual(model.presentedFields, [.contactID, .contactName, .requestLocationButton])
        XCTAssertFalse(model.showsContactPicker)
        XCTAssertFalse(model.showsMyID)
        XCTAssertFalse(model.showsShareInviteLinkButton)
    }

    func testAcceptDialogShowsContactName() {
        let named = AcceptPersonDialogModel(
            contactID: 7, existingName: "Ada Lovelace", existingPhoto: "photo",
            existingStatus: .awaitingRequest, myID: 999
        )
        XCTAssertEqual(named.contactName, "Ada Lovelace")

        // No stored row (fresh invite link): fall back to the ID-based name
        // used for inbound requests, never an editable/contact-picked name.
        let unnamed = AcceptPersonDialogModel(
            contactID: 7, existingName: nil, existingPhoto: nil,
            existingStatus: nil, myID: 999
        )
        XCTAssertEqual(unnamed.contactName, "ID \(Base26.encode(7))")
    }

    func testRequestButtonIssuesLocationRequest() {
        let model = AcceptPersonDialogModel(
            contactID: 42, existingName: "Grace", existingPhoto: nil,
            existingStatus: nil, myID: 999
        )
        XCTAssertTrue(model.requestEnabled)
        XCTAssertEqual(model.resultingStatus, .awaitingResponse)

        let user = model.makeUser(verifiedBundleB64: "bundle", now: Date(timeIntervalSince1970: 0))
        XCTAssertEqual(user.id, 42)
        XCTAssertEqual(user.name, "Grace")
        XCTAssertEqual(user.requestStatus, .awaitingResponse)
        XCTAssertTrue(user.sendingEnabled)
        XCTAssertEqual(user.pqcEncryptionKey, "bundle")
    }

    func testRequestButtonAcceptsInboundRequestAsMutual() {
        let model = AcceptPersonDialogModel(
            contactID: 42, existingName: "Grace", existingPhoto: nil,
            existingStatus: .awaitingRequest, myID: 999
        )
        XCTAssertTrue(model.requestEnabled)
        XCTAssertEqual(model.resultingStatus, .mutualConnection)
        XCTAssertEqual(
            model.makeUser(verifiedBundleB64: nil, now: Date()).requestStatus,
            .mutualConnection
        )
    }

    func testRequestButtonDisabledForSelfAndExistingConnections() {
        XCTAssertFalse(AcceptPersonDialogModel(
            contactID: 999, existingName: "Me", existingPhoto: nil,
            existingStatus: nil, myID: 999
        ).requestEnabled)
        XCTAssertFalse(AcceptPersonDialogModel(
            contactID: 42, existingName: "Grace", existingPhoto: nil,
            existingStatus: .mutualConnection, myID: 999
        ).requestEnabled)
        XCTAssertFalse(AcceptPersonDialogModel(
            contactID: 42, existingName: "Grace", existingPhoto: nil,
            existingStatus: .awaitingResponse, myID: 999
        ).requestEnabled)
    }
}
