import SwiftUI
import MapKit
import Combine

/// Top-level screen. Mirrors Modern-Apps `MainPage.kt`: a top bar, a map, a bottom panel,
/// and a floating add menu. Selection state (user or waypoint) drives the panels.
@MainActor
final class MainViewModel: ObservableObject {
    @Published var users: [User] = []
    @Published var waypoints: [Waypoint] = []
    @Published var temporaryLinks: [TemporaryLink] = []
    @Published var latestLocations: [Int64: LocationValue] = [:]

    private var bag = Set<AnyCancellable>()

    init() {
        Database.shared.usersSubject
            .receive(on: DispatchQueue.main)
            .sink { [weak self] in self?.users = $0 }
            .store(in: &bag)
        Database.shared.waypointsSubject
            .receive(on: DispatchQueue.main)
            .sink { [weak self] in self?.waypoints = $0 }
            .store(in: &bag)
        Database.shared.temporaryLinksSubject
            .receive(on: DispatchQueue.main)
            .sink { [weak self] in self?.temporaryLinks = $0 }
            .store(in: &bag)
        Database.shared.latestLocationsSubject
            .receive(on: DispatchQueue.main)
            .sink { [weak self] in self?.latestLocations = $0 }
            .store(in: &bag)
    }
}

struct MainView: View {
    @StateObject private var vm = MainViewModel()
    @ObservedObject private var deepLink = DeepLinkRouter.shared
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    // Selection state
    @State private var selectedUserId: Int64?
    @State private var selectedWaypointId: Int64?  // 0 means a new waypoint being created
    @State private var isShowingPresent = true
    @State private var historicalPosition: Coord?

    // Waypoint editor state
    @State private var waypointName = ""
    @State private var waypointRange = "100"
    @State private var waypointCoord = Coord.zero

    // Dialogs
    @State private var showShareInviteDialog = false
    @State private var showAcceptPersonDialog = false
    @State private var addPersonId: Int64?
    /// Fingerprint from the invite link that set `addPersonId`, when it came from one.
    @State private var addPersonFingerprint: String?
    @State private var showAddLinkDialog = false
    @State private var showMissingFeaturesDialog = false
    @State private var showSecurityCode = false

    @State private var mapCenter = MKCoordinateRegion(
        center: CLLocationCoordinate2D(latitude: 37.7749, longitude: -122.4194),
        latitudinalMeters: 4000, longitudinalMeters: 4000
    )
    @State private var animateToCoord: Coord?

    var body: some View {
        NavigationStack {
            Group {
                if horizontalSizeClass == .regular {
                    HStack(spacing: 0) {
                        panelContent(isSidebar: true)
                            .frame(width: 360)
                        Divider()
                        mapPane
                    }
                } else {
                    VStack(spacing: 0) {
                        mapPane
                        panelContent(isSidebar: false)
                    }
                }
            }
            .navigationTitle(Text(headerTitle))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { topBarToolbar }
            .sheet(isPresented: $showShareInviteDialog) {
                ShareInviteDialog(isPresented: $showShareInviteDialog)
            }
            .sheet(isPresented: $showAcceptPersonDialog, onDismiss: {
                addPersonId = nil
                addPersonFingerprint = nil
            }) {
                if let presetID = addPersonId {
                    AcceptPersonDialog(
                        presetID: presetID,
                        fingerprint: addPersonFingerprint,
                        isPresented: $showAcceptPersonDialog
                    )
                }
            }
            .sheet(isPresented: $showAddLinkDialog) {
                AddLinkDialog(isPresented: $showAddLinkDialog)
            }
            .sheet(isPresented: $showSecurityCode) {
                if let uid = selectedUserId, let user = vm.users.first(where: { $0.id == uid }) {
                    SecurityCodeView(user: user, isPresented: $showSecurityCode)
                }
            }
            .alert(Strings.missingFeaturesTitle, isPresented: $showMissingFeaturesDialog) {
                Button(Strings.okButton, role: .cancel) {}
            } message: { Text(Strings.missingFeaturesExplanation) }
            .navigationDestination(for: User.self) { peer in
                RangingView(peer: peer)
            }
        }
        .onChange(of: selectedUserId) { _, new in
            historicalPosition = nil
            if let id = new, let coord = vm.latestLocations[id]?.coord {
                animateToCoord = coord
            }
        }
        .onChange(of: historicalPosition) { _, new in
            if !isShowingPresent, let coord = new { animateToCoord = coord }
        }
        .onChange(of: selectedWaypointId) { _, new in
            if let id = new, id != 0,
               let wp = vm.waypoints.first(where: { $0.id == id }) {
                animateToCoord = wp.coord
            }
        }
        // A tapped findfamily://add/<id> invite prefills the accept dialog. @Published
        // replays its current value on subscribe, so this catches cold-start links too.
        .onReceive(deepLink.$pendingAddInvite.compactMap { $0 }) { invite in
            addPersonId = invite.id
            addPersonFingerprint = invite.fingerprint
            showAcceptPersonDialog = true
            deepLink.pendingAddInvite = nil
        }
    }

    // MARK: - Map pane

    private var mapPane: some View {
        ZStack(alignment: .bottomTrailing) {
            MapContainer(
                users: vm.users,
                latestLocations: vm.latestLocations,
                waypoints: vm.waypoints,
                selectedUserId: selectedUserId,
                selectedWaypoint: selectedWaypointPreview,
                historicalPosition: isShowingPresent ? nil : historicalPosition,
                onUserTap: { id in
                    selectedUserId = id
                    selectedWaypointId = nil
                    isShowingPresent = true
                },
                onMapTap: {
                    if selectedWaypointId == 0 {
                        // Don't deselect during waypoint creation.
                    } else {
                        selectedUserId = nil
                        selectedWaypointId = nil
                    }
                },
                onCenterChanged: { coord in
                    mapCenter.center = coord.clLocationCoordinate
                    if selectedWaypointId == 0 {
                        waypointCoord = coord
                    }
                },
                animateToCoord: animateToCoord
            )
            if let uid = selectedUserId {
                HistoryBar(
                    userid: uid,
                    isShowingPresent: $isShowingPresent,
                    historicalPosition: $historicalPosition
                )
                .frame(width: 116, height: 360, alignment: .bottomTrailing)
                .padding(8)
            }
            addFAB
                .padding(.trailing, 16)
                .padding(.bottom, 16)
        }
    }

    // MARK: - Top bar

    @ToolbarContentBuilder
    private var topBarToolbar: some ToolbarContent {
        ToolbarItem(placement: .topBarLeading) {
            if selectedUserId != nil || selectedWaypointId != nil {
                Button {
                    selectedUserId = nil
                    selectedWaypointId = nil
                } label: { Image(systemName: "chevron.backward") }
                .accessibilityLabel("Back")
            }
        }
        ToolbarItemGroup(placement: .topBarTrailing) {
            if selectedUserId == nil && (selectedWaypointId == nil || selectedWaypointId == 0) {
                BackupButtons()
            } else if let uid = selectedUserId, uid != Networking.shared.userid,
                      let user = vm.users.first(where: { $0.id == uid }) {
                Button {
                    showSecurityCode = true
                } label: { Image(systemName: "checkmark.shield") }
                .accessibilityLabel(Strings.securityCodeTitle)
                .accessibilityHint("Compare encryption security code")
                Button(role: .destructive) {
                    Database.shared.deleteUser(user)
                    selectedUserId = nil
                } label: { Image(systemName: "trash") }
                .accessibilityLabel("Delete \(user.name)")
            } else if let wid = selectedWaypointId, wid != 0,
                      let wp = vm.waypoints.first(where: { $0.id == wid }) {
                Button(role: .destructive) {
                    Database.shared.deleteWaypoint(wp)
                    LocationEnricher.shared.reconcileAllUsersAsync(deletedWaypointName: wp.name)
                    selectedWaypointId = nil
                } label: { Image(systemName: "trash") }
                .accessibilityLabel("Delete \(wp.name)")
            }
        }
    }

    private var headerTitle: String {
        if selectedUserId == nil && selectedWaypointId == nil { return Strings.appName }
        return ""
    }

    private var canSaveWaypoint: Bool {
        guard let rng = Double(waypointRange), rng.isFinite, rng > 0 else { return false }
        return !waypointName.isBlank
    }

    // MARK: - FAB

    @ViewBuilder
    private var addFAB: some View {
        if selectedUserId == nil && selectedWaypointId == nil {
            AddMenu(
                onShareInvite: {
                    showShareInviteDialog = true
                },
                onAddWaypoint: {
                    selectedWaypointId = 0
                    waypointName = ""
                    waypointRange = "100"
                    waypointCoord = Coord(
                        lat: mapCenter.center.latitude,
                        lon: mapCenter.center.longitude
                    )
                },
                onAddLink: {
                    showAddLinkDialog = true
                }
            )
        } else if let wid = selectedWaypointId {
            Button {
                guard let rng = Double(waypointRange), rng.isFinite, rng > 0, !waypointName.isBlank else { return }
                let existing = vm.waypoints.first(where: { $0.id == wid }) ?? Waypoint.newWaypoint
                var w = existing
                w.id = wid
                w.name = waypointName.trimmingCharacters(in: .whitespacesAndNewlines)
                w.range = rng
                w.coord = waypointCoord
                _ = Database.shared.upsertWaypoint(w)
                selectedWaypointId = nil
            } label: {
                Image(systemName: "checkmark")
                    .font(.title2)
                    .frame(width: 56, height: 56)
                    .background(Color.accentColor.opacity(canSaveWaypoint ? 1.0 : 0.4))
                    .foregroundStyle(.white)
                    .clipShape(Circle())
                    .shadow(radius: 4)
            }
            .disabled(!canSaveWaypoint)
            .accessibilityLabel("Save place")
        }
    }

    // MARK: - Bottom / sidebar panel

    /// Maximum height the bottom panel will grow to before scrolling on compact screens.
    private let bottomPanelMaxHeight: CGFloat = 360

    @ViewBuilder
    private func panelContent(isSidebar: Bool) -> some View {
        Group {
            if let uid = selectedUserId, let user = vm.users.first(where: { $0.id == uid }) {
                let detail = UserDetailPanel(
                    user: user,
                    latest: vm.latestLocations[uid],
                    onChangeContact: { name, photo in
                        Database.shared.updateContact(id: user.id, name: name, photo: photo)
                    },
                    onToggleSending: { send in
                        // Manual toggle clears any pending auto-toggle (atomic, no clobber).
                        Database.shared.setSendingEnabledAndClearToggle(id: user.id, enabled: send)
                    },
                    onSetAutoToggle: { seconds in
                        let at = seconds.map { Date().addingTimeInterval($0) }
                        Database.shared.setSharingAutoToggleAt(id: user.id, at: at)
                    },
                    onSetArrivalToggle: { wpId in
                        Database.shared.setSharingAutoToggleWaypointId(id: user.id, waypointId: wpId)
                    },
                    onSaveNoShow: { date, grace, wpId in
                        _ = Database.shared.upsertNoShowAlert(NoShowAlert(
                            id: 0, watchedUserId: user.id, waypointId: wpId,
                            expectedAt: date, graceSeconds: grace, fired: false, oneShot: true))
                    }
                )
                .padding(.vertical, 12)
                if isSidebar {
                    ScrollView { detail }
                } else {
                    detail.fixedSize(horizontal: false, vertical: true)
                }
            } else if selectedWaypointId != nil {
                let editor = WaypointEditorPanel(name: $waypointName, range: $waypointRange)
                if isSidebar {
                    ScrollView { editor }
                } else {
                    editor.fixedSize(horizontal: false, vertical: true)
                }
            } else {
                ScrollView {
                    DefaultList(
                        users: vm.users,
                        latestLocations: vm.latestLocations,
                        temporaryLinks: vm.temporaryLinks,
                        waypoints: vm.waypoints,
                        onSelectUser: { id in
                            selectedUserId = id
                            isShowingPresent = true
                        },
                        onSelectWaypoint: { wp in
                            selectedWaypointId = wp.id
                            waypointName = wp.name
                            waypointRange = String(Int(wp.range))
                            waypointCoord = wp.coord
                        },
                        onTapRequest: { id in
                            // An inbound sharing request, not an invite link, so there is
                            // no fingerprint to check against.
                            addPersonId = id
                            addPersonFingerprint = nil
                            showAcceptPersonDialog = true
                        }
                    )
                }
                .frame(maxHeight: isSidebar ? .infinity : bottomPanelMaxHeight)
            }
        }
        .background(Color(.systemBackground))
    }

    private var selectedWaypointPreview: (coord: Coord, range: Double)? {
        guard let wid = selectedWaypointId else { return nil }
        let range = Double(waypointRange) ?? 0
        if wid == 0 { return (waypointCoord, range) }
        if let wp = vm.waypoints.first(where: { $0.id == wid }) {
            return (waypointCoord == .zero ? wp.coord : waypointCoord, range)
        }
        return nil
    }
}

private extension String {
    var isBlank: Bool { trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
}
