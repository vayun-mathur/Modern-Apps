import SwiftUI
import OSLog

private let dialogLog = Logger(subsystem: "cc.findfamily.ios.swift", category: "Dialogs")

// MARK: - ShareInviteDialog

/// Sharing dialog. Location is shared only by sending an invite link, so
/// this shows only the owner's own FindFamily ID and the share-invite-link
/// button. No contact info, no copyable ID code, and no ID entry field.
struct ShareInviteDialog: View {
    @Binding var isPresented: Bool

    private var model: ShareInviteDialogModel {
        ShareInviteDialogModel(
            myIDString: Base26.encode(Networking.shared.userid),
            inviteLink: Networking.shared.inviteLink()
        )
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    // The only way to add someone: copy the invite link and
                    // send it however you like. No manual FFID sharing.
                    Button {
                        Platform.copy(model.inviteLink)
                        isPresented = false
                    } label: {
                        HStack {
                            Image(systemName: "doc.on.doc")
                                .accessibilityHidden(true)
                            Text(Strings.copyLink)
                            Spacer()
                        }
                        .contentShape(Rectangle())
                    }
                }
            }
            .navigationTitle(Strings.shareInviteTitle)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(Strings.cancelButton) { isPresented = false }
                }
            }
        }
    }
}

// MARK: - AcceptPersonDialog

/// Accept dialog for an invite link or inbound location-sharing request.
/// Shows only the contact's hardcoded (non-editable, pre-filled) ID, the
/// contact's name, and the request-location button.
struct AcceptPersonDialog: View {
    /// Hardcoded ID pre-filled from the invite link or inbound request.
    let presetID: Int64
    /// The `k=` fingerprint from the invite link that prefilled `presetID`, if any.
    let fingerprint: String?
    @Binding var isPresented: Bool

    @State private var pickedName: String?
    @State private var pickedPhoto: String?
    @State private var showNeedsUpdate = false
    @State private var showKeyMismatch = false
    @State private var showVerifyUnavailable = false
    @State private var working = false
    @State private var submitTask: Task<Void, Never>?

    private var model: AcceptPersonDialogModel {
        let existing = Database.shared.user(id: presetID)
        return AcceptPersonDialogModel(
            contactID: presetID,
            existingName: existing?.name,
            existingPhoto: existing?.photo,
            existingStatus: existing?.requestStatus,
            myID: Networking.shared.userid
        )
    }

    var body: some View {
        NavigationStack {
            Form {
                Section(Strings.addPersonName) {
                    Text(pickedName ?? model.contactName)
                    Button(Strings.pickName) {
                        Platform.presentContactPicker { name, photo in
                            pickedName = name
                            pickedPhoto = photo
                        }
                    }
                }
                Section {
                    Button(Strings.addPersonSubmit) { submit() }
                        .disabled(!model.requestEnabled || working)
                        .frame(maxWidth: .infinity)
                }
            }
            .navigationTitle("Add Person")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(Strings.cancelButton) { isPresented = false }
                }
            }
            .alert(Strings.outdatedPeerTitle, isPresented: $showNeedsUpdate) {
                Button(Strings.okButton, role: .cancel) {}
            } message: {
                Text(Strings.outdatedPeerMessage)
            }
            .alert(Strings.keyMismatchTitle, isPresented: $showKeyMismatch) {
                Button(Strings.okButton, role: .cancel) {}
            } message: {
                Text(Strings.keyMismatchMessage)
            }
            .alert(Strings.keyMismatchTitle, isPresented: $showVerifyUnavailable) {
                Button(Strings.okButton, role: .cancel) {}
            } message: {
                Text("Could not reach the server to verify this invite link's encryption key. Check your connection and try again.")
            }
            .onDisappear {
                submitTask?.cancel()
                submitTask = nil
            }
        }
    }

    private func submit() {
        guard !working else { return }
        working = true
        let current = model
        submitTask?.cancel()
        submitTask = Task { @MainActor in
            defer {
                working = false
                submitTask = nil
            }
            let check = await Networking.shared.peerCryptoStatus(
                forUserid: current.contactID,
                expectedFingerprint: fingerprint
            )
            guard !Task.isCancelled else { return }
            if check.status == .needsUpdate {
                showNeedsUpdate = true
                return
            }
            if check.status == .keyMismatch {
                showKeyMismatch = true
                return
            }
            // Fail closed when an invite link carried a fingerprint and verification could
            // not complete (offline/timeout); adding unpinned would drop the fingerprint check.
            if fingerprint != nil && check.verifiedBundleB64 == nil {
                showVerifyUnavailable = true
                return
            }
            var user = current.makeUser(
                verifiedBundleB64: check.verifiedBundleB64, now: Date(),
                name: pickedName, photo: pickedPhoto)
            if let existing = Database.shared.user(id: current.contactID) {
                user.locationName = existing.locationName
                user.platform = existing.platform
                user.lastWaypointId = existing.lastWaypointId
                if user.pqcEncryptionKey == nil {
                    user.pqcEncryptionKey = existing.pqcEncryptionKey
                }
            }
            Database.shared.upsertUser(user)
            isPresented = false
        }
    }
}

// MARK: - SecurityCodeView

/// Displays the post-quantum safety number for a connection so both users can compare it
/// out-of-band (mirrors Android's SecurityCodeDialog). The code is computed off the main
/// actor since it runs SHA-256 ×4000. If the peer's key isn't available yet, an explanatory
/// state is shown.
struct SecurityCodeView: View {
    let user: User
    @Binding var isPresented: Bool

    @State private var code: String?
    @State private var loading = true

    var body: some View {
        NavigationStack {
            VStack(spacing: 24) {
                Text(Strings.securityCodeCompare(user.name))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)

                if loading {
                    ProgressView().padding(.top, 8)
                    Text(Strings.securityCodeComputing).font(.caption).foregroundStyle(.secondary)
                } else if let code = code {
                    Text(code)
                        .font(.title2.monospaced())
                        .multilineTextAlignment(.center)
                        .padding()
                        .frame(maxWidth: .infinity)
                        .background(RoundedRectangle(cornerRadius: 12).fill(Color(.secondarySystemBackground)))
                        .accessibilityLabel("Security code: \(code)")
                } else {
                    Text(Strings.securityCodeUnavailable(user.name))
                        .font(.callout)
                        .foregroundStyle(.red)
                        .multilineTextAlignment(.center)
                }
                Spacer()
            }
            .frame(maxWidth: 480)
            .frame(maxWidth: .infinity)
            .padding()
            .navigationTitle(Strings.securityCodeTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(Strings.doneButton) { isPresented = false }
                }
            }
            .task {
                let result = await Networking.shared.securityCode(for: user)
                guard !Task.isCancelled else { return }
                code = result
                loading = false
            }
        }
    }
}

struct AddLinkDialog: View {
    @Binding var isPresented: Bool

    @State private var name: String = ""
    @State private var expirySeconds: TimeInterval = 60 * 60   // 1h default
    @State private var working = false
    @State private var errorMessage: String?
    @State private var submitTask: Task<Void, Never>?

    private let expiryOptions: [(label: String, seconds: TimeInterval)] = [
        ("15 minutes", 15 * 60),
        ("30 minutes", 30 * 60),
        ("1 hour", 60 * 60),
        ("2 hours", 2 * 60 * 60),
        ("4 hours", 4 * 60 * 60),
        ("6 hours", 6 * 60 * 60),
        ("12 hours", 12 * 60 * 60),
        ("1 day", 24 * 60 * 60),
        ("2 days", 2 * 24 * 60 * 60),
        ("1 week", 7 * 24 * 60 * 60),
    ]

    var body: some View {
        NavigationStack {
            Form {
                Section(Strings.addLinkLabelField) {
                    TextField("Label", text: $name)
                }
                Section(Strings.addLinkExpiryField) {
                    Picker("Expiry", selection: $expirySeconds) {
                        ForEach(expiryOptions, id: \.seconds) { opt in
                            Text(opt.label).tag(opt.seconds)
                        }
                    }
                }
                Section {
                    Button(Strings.addLinkSubmit) { submit() }
                        .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty || working)
                        .frame(maxWidth: .infinity)
                }
            }
            .navigationTitle(Strings.addLinkTitle)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(Strings.cancelButton) { isPresented = false }
                }
            }
            .alert("Could Not Create Link", isPresented: Binding(
                get: { errorMessage != nil },
                set: { if !$0 { errorMessage = nil } }
            )) {
                Button(Strings.okButton, role: .cancel) { errorMessage = nil }
            } message: {
                Text(errorMessage ?? "")
            }
            .onDisappear {
                submitTask?.cancel()
                submitTask = nil
            }
        }
    }

    private func submit() {
        guard !working else { return }
        working = true
        let trimmedName = name.trimmingCharacters(in: .whitespaces)
        let expiry = expirySeconds
        submitTask?.cancel()
        submitTask = Task { @MainActor in
            defer {
                working = false
                submitTask = nil
            }
            do {
                // Links are post-quantum only: generate an ML-KEM link key off the main actor.
                let linkKey = try await Task.detached(priority: .userInitiated) {
                    try PQCKeyManager.shared.generateLinkKey()
                }.value
                guard !Task.isCancelled else { return }
                let link = TemporaryLink(
                    // A link id is the server-side recipient id (what `/view/<id>` resolves to)
                    // and shares the random 64-bit namespace of userids. Room-style autoincrement
                    // made every device's first link id 1, so every `/view/1` collided on one
                    // server queue. Use a random positive Int64 instead (mirrors Android
                    // newTemporaryLinkId()); this routes through the explicit-id INSERT OR REPLACE.
                    id: Int64.random(in: 1...Int64.max),
                    name: trimmedName,
                    key: "",
                    publicKey: "",
                    deleteAt: Date().addingTimeInterval(expiry),
                    pqcPublicKey: linkKey.publicB64,
                    pqcKey: nil,
                    pqcSeed: linkKey.seedB64Url
                )
                _ = Database.shared.upsertTemporaryLink(link)
                isPresented = false
            } catch {
                if !Task.isCancelled {
                    dialogLog.error("PQC link key generation failed: \(error.localizedDescription)")
                    errorMessage = error.localizedDescription
                }
            }
        }
    }
}
