import Foundation
import BackgroundTasks
import Combine
import CoreLocation
import Network
import NetworkExtension
import OSLog
import UIKit
import FindFamilyLocationCore

private let serviceLog = Logger(subsystem: "cc.findfamily.ios.swift", category: "LocationService")

/// Thin iOS CoreLocation, `BGTaskScheduler`, and `NWPathMonitor` adapter wrapping the pure
/// `LocationEngine` state machine (`FindFamilyLocationCore`).
///
/// Owns a single `CLLocationManager`, reconciles it declaratively against `CoreLocationPlan`,
/// keeps zero retain cycles, and tears down every radio, geofence, background session, and
/// scheduled refresh task immediately when sharing stops.
@MainActor
final class LocationService: NSObject, ObservableObject {
    static let shared = LocationService()

    static let bgRefreshTaskIdentifier = "cc.findfamily.app.1.location-refresh"

    private let manager = CLLocationManager()
    private var engine: LocationEngine

    // Reconciled CoreLocation runtime state (diffed against CoreLocationPlan).
    private var appliedPlan: CoreLocationPlan = .off
    private var armedGeofence: StationaryGeofence?
    private var backgroundSession: CLBackgroundActivitySession?
    private var serviceSession: CLServiceSession?
    private var liveUpdatesTask: Task<Void, Never>?
    private var liveUpdatesToken = 0
    private var burstTimeoutTask: Task<Void, Never>?

    // Event-driven heartbeat & serialized tick execution.
    private var heartbeatTask: Task<Void, Never>?
    private var tickInFlight = false
    private var tickQueued = false
    private var queuedForcePublish = false
    private var outboxFlushInFlight = false
    private var lastValidBattery: Float?

    // System & database observers.
    private var combineWatchers = Set<AnyCancellable>()
    private var notificationObservers: [NSObjectProtocol] = []
    private var lastWaypointSignature: [String] = []
    private var pathMonitor: NWPathMonitor?
    private let pathQueue = DispatchQueue(label: "cc.findfamily.location.netpath", qos: .utility)
    private var lastPathUsesWifi = false
    private var wifiFetchGeneration = 0
    private var bgTaskRegistered = false
    private var bgRefreshScheduled = false

    /// True while location sharing & tracking heartbeat are active.
    var isTrackingActive: Bool { engine.isSharing && heartbeatTask != nil }

    private override init() {
        self.engine = LocationEngine(outbox: LocationPublishPipeline.shared.loadPersistedOutbox())
        super.init()
        manager.delegate = self
        manager.activityType = .other
        manager.pausesLocationUpdatesAutomatically = false
        manager.showsBackgroundLocationIndicator = false
        manager.allowsBackgroundLocationUpdates = false
    }

    deinit {
        liveUpdatesTask?.cancel()
        burstTimeoutTask?.cancel()
        heartbeatTask?.cancel()
        pathMonitor?.cancel()
        for obs in notificationObservers {
            NotificationCenter.default.removeObserver(obs)
        }
    }

    // MARK: - Registration & Lifecycle

    /// Must be called synchronously during `application(_:didFinishLaunchingWithOptions:)`.
    func registerBackgroundTasks() {
        guard !bgTaskRegistered else { return }
        bgTaskRegistered = true
        BGTaskScheduler.shared.register(
            forTaskWithIdentifier: Self.bgRefreshTaskIdentifier,
            using: nil
        ) { [weak self] task in
            guard let refreshTask = task as? BGAppRefreshTask else {
                task.setTaskCompleted(success: false)
                return
            }
            Task { @MainActor [weak self] in
                await self?.handleBackgroundAppRefresh(refreshTask)
            }
        }
    }

    /// Starts observing sharing roster, saved-place CRUD (`#1007`), power/battery/app lifecycle,
    /// and `NWPathMonitor` connectivity changes. Idempotent.
    func beginMonitoring() {
        if combineWatchers.isEmpty {
            Database.shared.usersSubject
                .dropFirst()
                .receive(on: DispatchQueue.main)
                .sink { [weak self] _ in
                    Task { @MainActor [weak self] in self?.reconcileSharingState() }
                }
                .store(in: &combineWatchers)

            Database.shared.temporaryLinksSubject
                .dropFirst()
                .receive(on: DispatchQueue.main)
                .sink { [weak self] _ in
                    Task { @MainActor [weak self] in self?.reconcileSharingState() }
                }
                .store(in: &combineWatchers)

            // Silent waypoint CRUD reconciliation (#1007): any create/rename/move/resize/delete
            // immediately reconciles every user's place label and lastWaypointId.
            lastWaypointSignature = Self.waypointSignature(Database.shared.waypointsSubject.value)
            Database.shared.waypointsSubject
                .dropFirst()
                .receive(on: DispatchQueue.main)
                .sink { [weak self] waypoints in
                    Task { @MainActor [weak self] in
                        guard let self else { return }
                        let sig = Self.waypointSignature(waypoints)
                        guard sig != self.lastWaypointSignature else { return }
                        self.lastWaypointSignature = sig
                        await LocationEnricher.shared.reconcileAllUsers()
                    }
                }
                .store(in: &combineWatchers)
        }

        if notificationObservers.isEmpty {
            let center = NotificationCenter.default
            notificationObservers.append(center.addObserver(
                forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main
            ) { [weak self] _ in
                Task { @MainActor [weak self] in self?.reconcileSharingState(forceForeground: true) }
            })
            notificationObservers.append(center.addObserver(
                forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main
            ) { [weak self] _ in
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    self.reconcileSharingState(forceForeground: false)
                    if let interval = self.appliedPlan.bgAppRefreshIntervalSeconds {
                        self.scheduleBackgroundAppRefresh(after: interval, forceResubmit: true)
                    }
                }
            })
            notificationObservers.append(center.addObserver(
                forName: Notification.Name.NSProcessInfoPowerStateDidChange, object: nil, queue: .main
            ) { [weak self] _ in
                Task { @MainActor [weak self] in self?.reconcileSharingState() }
            })
            notificationObservers.append(center.addObserver(
                forName: UIDevice.batteryStateDidChangeNotification, object: nil, queue: .main
            ) { [weak self] _ in
                Task { @MainActor [weak self] in self?.reconcileSharingState() }
            })
            notificationObservers.append(center.addObserver(
                forName: UIDevice.batteryLevelDidChangeNotification, object: nil, queue: .main
            ) { [weak self] _ in
                Task { @MainActor [weak self] in
                    guard let self, self.engine.isSharing else { return }
                    self.scheduleTick()
                }
            })
        }

        if pathMonitor == nil {
            let monitor = NWPathMonitor()
            monitor.pathUpdateHandler = { [weak self] path in
                let reachable = path.status == .satisfied
                let usesWifi = path.usesInterfaceType(.wifi)
                Task { @MainActor [weak self] in
                    self?.handleConnectivityChange(isReachable: reachable, usesWifi: usesWifi)
                }
            }
            monitor.start(queue: pathQueue)
            pathMonitor = monitor
        }
    }

    /// Requests the next authorization step cleanly (`notDetermined -> whenInUse -> always`).
    func authorize() {
        switch manager.authorizationStatus {
        case .notDetermined:
            manager.requestWhenInUseAuthorization()
        case .authorizedWhenInUse:
            manager.requestAlwaysAuthorization()
        default:
            break
        }
    }

    /// Whether we currently share location with anyone (accepted peer with sharing enabled or
    /// pending auto-toggle timer, or unexpired temporary link).
    func isSharingWithAnyone() -> Bool {
        pruneExpiredTemporaryLinks()
        let now = Date()
        let me = Networking.shared.userid
        let users = Database.shared.usersSubject.value
        if users.contains(where: {
            $0.id != me
                && $0.requestStatus != .awaitingRequest
                && ($0.sendingEnabled || $0.sharingAutoToggleAt != nil || $0.sharingAutoToggleWaypointId != nil)
        }) {
            return true
        }
        return Database.shared.temporaryLinksSubject.value.contains(where: { $0.deleteAt > now })
    }

    /// Re-evaluates sharing, authorization, foreground/background, and power state. Safe and
    /// re-entrant on launch, background wake, toggle changes, and authorization callbacks.
    func reconcileSharingState(forceForeground: Bool? = nil) {
        let sharing = isSharingWithAnyone()
        if sharing {
            authorize()
        }
        let isForeground = forceForeground ?? (UIApplication.shared.applicationState != .background)
        let effects = engine.reconfigure(
            isSharing: sharing,
            authorization: Self.mapAuthorization(manager.authorizationStatus),
            isForeground: isForeground,
            lowPowerMode: ProcessInfo.processInfo.isLowPowerModeEnabled,
            isCharging: Self.isDeviceCharging(),
            nowMonotonic: Self.monotonicNow()
        )
        applyEffects(effects)

        if sharing {
            if lastPathUsesWifi {
                refreshWifiAnchorBssid(usesWifi: true)
            }
            startHeartbeatIfNeeded()
            RelaySocket.shared.wake()
            scheduleTick()
        } else {
            stopEverythingForSharingDisabled()
        }
    }

    /// Triggers an on-demand bounded high-accuracy location burst (e.g. live refresh request).
    func requestFreshLocationBurst() {
        let effects = engine.requestOnDemandBurst(nowMonotonic: Self.monotonicNow(), reason: .onDemand)
        applyEffects(effects)
    }

    /// Called by `RelaySocket` when the WebSocket becomes subscribed so queued offline updates
    /// flush immediately over the freshly connected socket.
    func onRelaySubscribed() {
        guard engine.isSharing else { return }
        let effects = engine.onConnectivityChanged(isReachable: true, now: Date())
        applyEffects(effects)
    }

    // MARK: - CoreLocation Plan Reconciliation

    private func applyEffects(_ effects: LocationEngineEffects) {
        reconcileCoreLocation(against: effects.plan)

        if effects.startBurstCapture {
            serviceLog.info("Starting bounded location burst (reason=\(effects.startedBurstReason?.rawValue ?? "unknown"))")
            manager.requestLocation()
            armBurstTimeout()
        }
        if effects.burstCompleted {
            burstTimeoutTask?.cancel()
            burstTimeoutTask = nil
        }
        if effects.shouldPublishFix {
            scheduleTick(forcePublish: effects.forcePublish)
        }
        if effects.flushOutbox {
            flushOutboxIfNeeded()
        }
    }

    private func reconcileCoreLocation(against plan: CoreLocationPlan) {
        let previous = appliedPlan
        appliedPlan = plan

        if plan.mode == .off {
            teardownCoreLocation()
            return
        }

        // 1. Guarded background location opt-in (only with Always auth + Info.plist background mode).
        let allowBg = plan.allowsBackgroundUpdates && Self.hasBackgroundLocationMode
        if manager.allowsBackgroundLocationUpdates != allowBg {
            manager.allowsBackgroundLocationUpdates = allowBg
        }

        // 2. Accuracy & distance filter.
        let desiredAcc = Self.mapAccuracy(plan.desiredAccuracy)
        let desiredFilter = plan.distanceFilterMeters ?? kCLDistanceFilterNone
        if manager.desiredAccuracy != desiredAcc {
            manager.desiredAccuracy = desiredAcc
        }
        if manager.distanceFilter != desiredFilter {
            manager.distanceFilter = desiredFilter
        }

        // 3. Continuous CLLocationManager updates.
        if plan.continuousUpdates && !previous.continuousUpdates {
            manager.startUpdatingLocation()
        } else if !plan.continuousUpdates && previous.continuousUpdates {
            manager.stopUpdatingLocation()
        }

        // 4. Significant location change monitoring (survives suspension/termination).
        if plan.significantLocationChanges && !previous.significantLocationChanges {
            manager.startMonitoringSignificantLocationChanges()
        } else if !plan.significantLocationChanges && previous.significantLocationChanges {
            manager.stopMonitoringSignificantLocationChanges()
        }

        // 5. iOS 17+/18+ CLBackgroundActivitySession + CLServiceSession (.always), plus
        //    CLLocationUpdate.liveUpdates(.default) only when actively moving/bursting so
        //    stationary background mode never holds an active GPS stream open.
        if plan.backgroundActivitySession {
            ensureBackgroundActivitySession()
        } else {
            invalidateBackgroundActivitySession()
        }
        if plan.liveUpdatesStream {
            startLiveUpdatesStreamIfNeeded()
        } else {
            stopLiveUpdatesStream()
        }

        // 6. Stationary exit geofence bubble (CLCircularRegion).
        reconcileStationaryGeofence(plan.stationaryGeofence)

        // 7. Periodic BGAppRefreshTask heartbeat backstop.
        if let interval = plan.bgAppRefreshIntervalSeconds {
            scheduleBackgroundAppRefresh(after: interval)
        } else {
            cancelBackgroundAppRefresh()
        }

        if previous.mode != plan.mode {
            serviceLog.info("Location tracking mode: \(previous.mode.rawValue) -> \(plan.mode.rawValue)")
        }
    }

    private func ensureBackgroundActivitySession() {
        if backgroundSession == nil {
            backgroundSession = CLBackgroundActivitySession()
        }
        if serviceSession == nil {
            serviceSession = CLServiceSession(authorization: .always)
        }
    }

    private func invalidateBackgroundActivitySession() {
        backgroundSession?.invalidate()
        backgroundSession = nil
        serviceSession?.invalidate()
        serviceSession = nil
    }

    private func startLiveUpdatesStreamIfNeeded() {
        guard liveUpdatesTask == nil else { return }
        liveUpdatesToken += 1
        let token = liveUpdatesToken
        liveUpdatesTask = Task { [weak self] in
            defer {
                Task { @MainActor [weak self] in
                    guard let self, self.liveUpdatesToken == token else { return }
                    self.liveUpdatesTask = nil
                }
            }
            do {
                let stream = CLLocationUpdate.liveUpdates(.default)
                for try await update in stream {
                    guard !Task.isCancelled else { break }
                    guard let self else { break }
                    if let loc = update.location {
                        self.ingestPlatformLocation(loc)
                    }
                    let hintEffects = self.engine.onCoreLocationStationaryHint(
                        update.stationary,
                        nowMonotonic: Self.monotonicNow()
                    )
                    self.applyEffects(hintEffects)
                    if update.authorizationDenied || update.authorizationDeniedGlobally || update.authorizationRestricted {
                        serviceLog.notice("CLLocationUpdate reported authorization denied/restricted")
                    }
                }
            } catch {
                if !Task.isCancelled {
                    serviceLog.error("CLLocationUpdate stream ended: \(error.localizedDescription)")
                }
            }
        }
    }

    private func stopLiveUpdatesStream() {
        liveUpdatesToken += 1
        liveUpdatesTask?.cancel()
        liveUpdatesTask = nil
    }

    private func reconcileStationaryGeofence(_ desired: StationaryGeofence?) {
        guard let desired else {
            clearStationaryGeofence()
            return
        }
        guard CLLocationManager.isMonitoringAvailable(for: CLCircularRegion.self) else { return }
        guard desired.requiresUpdate(from: armedGeofence) else { return }

        clearStationaryGeofence()
        let clampedRadius = min(desired.radiusMeters, manager.maximumRegionMonitoringDistance)
        let region = CLCircularRegion(
            center: CLLocationCoordinate2D(latitude: desired.latitude, longitude: desired.longitude),
            radius: max(StationaryGeofence.minRadiusMeters, clampedRadius),
            identifier: desired.identifier
        )
        region.notifyOnExit = true
        region.notifyOnEntry = false
        manager.startMonitoring(for: region)
        armedGeofence = desired
        serviceLog.info("Armed stationary exit geofence (radius=\(Int(region.radius))m)")
    }

    private func clearStationaryGeofence() {
        for region in manager.monitoredRegions where region.identifier == StationaryGeofence.defaultIdentifier {
            manager.stopMonitoring(for: region)
        }
        armedGeofence = nil
    }

    private func teardownCoreLocation() {
        burstTimeoutTask?.cancel()
        burstTimeoutTask = nil
        stopLiveUpdatesStream()
        invalidateBackgroundActivitySession()
        manager.stopUpdatingLocation()
        manager.stopMonitoringSignificantLocationChanges()
        for region in manager.monitoredRegions {
            manager.stopMonitoring(for: region)
        }
        armedGeofence = nil
        manager.stopMonitoringVisits()
        manager.allowsBackgroundLocationUpdates = false
        cancelBackgroundAppRefresh()
    }

    private func stopEverythingForSharingDisabled() {
        heartbeatTask?.cancel()
        heartbeatTask = nil
        tickQueued = false
        queuedForcePublish = false
        teardownCoreLocation()
        LocationPublishPipeline.shared.clearPersistedOutbox()
        RelaySocket.shared.trackingStopped()
        serviceLog.info("Stopped all location tracking (not sharing with anyone)")
    }

    // MARK: - Burst Timeout, Heartbeat & Outbox Flush

    private func armBurstTimeout() {
        burstTimeoutTask?.cancel()
        let timeoutNs = UInt64(ForcedFixPolicy.burstTimeoutSeconds * 1_000_000_000)
        burstTimeoutTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: timeoutNs)
            guard !Task.isCancelled else { return }
            self?.scheduleTick()
        }
    }

    private func startHeartbeatIfNeeded() {
        guard heartbeatTask == nil else { return }
        let intervalNs = UInt64(PublishCadencePolicy.heartbeatIntervalSeconds * 1_000_000_000)
        heartbeatTask = Task { [weak self] in
            while !Task.isCancelled {
                guard let self else { break }
                await self.runHeartbeatTick(forcePublish: false)
                try? await Task.sleep(nanoseconds: intervalNs)
            }
        }
    }

    private func scheduleTick(forcePublish: Bool = false) {
        if tickInFlight {
            tickQueued = true
            if forcePublish { queuedForcePublish = true }
            return
        }
        Task { @MainActor [weak self] in
            await self?.runHeartbeatTick(forcePublish: forcePublish)
        }
    }

    private func runHeartbeatTick(forcePublish: Bool) async {
        guard Networking.shared.isReady, engine.isSharing else { return }
        if tickInFlight {
            tickQueued = true
            if forcePublish { queuedForcePublish = true }
            return
        }
        tickInFlight = true
        defer {
            tickInFlight = false
            if tickQueued {
                let nextForce = queuedForcePublish
                tickQueued = false
                queuedForcePublish = false
                scheduleTick(forcePublish: nextForce)
            }
        }

        let now = Date()
        let nowMonotonic = Self.monotonicNow()
        let battery = currentBatteryPercent()

        let (activeUsers, activeLinks) = await LocationPublishPipeline.shared.runHousekeeping(
            heldFix: engine.heldFix,
            now: now
        )
        let activeUserIds = Set(activeUsers.map(\.id))
        let activeLinkIds = Set(activeLinks.map(\.id))
        let targetIds = activeUserIds.union(activeLinkIds)

        engine.pruneOutbox(activeUserIds: activeUserIds, activeLinkIds: activeLinkIds, now: now)
        LocationPublishPipeline.shared.savePersistedOutbox(engine.outbox)

        // If auto-toggles or link expiries ended sharing with everyone, tear down immediately.
        if !isSharingWithAnyone() {
            reconcileSharingState()
            return
        }

        let effects = engine.onHeartbeatTick(
            battery: battery,
            targetIds: targetIds,
            now: now,
            nowMonotonic: nowMonotonic
        )
        reconcileCoreLocation(against: effects.plan)
        if effects.startBurstCapture {
            serviceLog.info("Heartbeat started forced-fix burst (reason=\(effects.startedBurstReason?.rawValue ?? "unknown"))")
            manager.requestLocation()
            armBurstTimeout()
        }
        if effects.burstCompleted {
            burstTimeoutTask?.cancel()
            burstTimeoutTask = nil
        }

        if let fix = engine.heldFix {
            if effects.shouldPublishFix || forcePublish {
                let reportedAt = engine.nextReportedAt(wallNow: now)
                let outcome = await LocationPublishPipeline.shared.persistEnrichAndPublish(
                    fix: fix,
                    battery: battery,
                    reportedAt: reportedAt,
                    targets: activeUsers,
                    links: activeLinks,
                    now: now
                )
                engine.recordPublishOutcome(
                    fixMonotonicSeconds: fix.monotonicSeconds,
                    battery: battery,
                    targetIds: targetIds,
                    succeededTargets: outcome.succeeded,
                    failedUploads: outcome.failed,
                    now: now,
                    nowMonotonic: nowMonotonic
                )
                LocationPublishPipeline.shared.savePersistedOutbox(engine.outbox)
            } else {
                await LocationPublishPipeline.shared.maybeEnrichSelfOnIdleTick(
                    fix: fix,
                    battery: battery,
                    now: now
                )
            }
        }

        if effects.flushOutbox {
            await flushOutboxNow()
        }
    }

    private func flushOutboxIfNeeded() {
        guard !outboxFlushInFlight else { return }
        Task { @MainActor [weak self] in
            await self?.flushOutboxNow()
        }
    }

    private func flushOutboxNow() async {
        guard !outboxFlushInFlight, engine.isSharing, engine.isNetworkReachable else { return }
        let now = Date()
        let due = engine.outbox.dueItems(nowEpochSeconds: now.timeIntervalSince1970)
        guard !due.isEmpty else { return }

        outboxFlushInFlight = true
        defer { outboxFlushInFlight = false }

        for item in due {
            guard engine.isSharing, !Task.isCancelled else { break }
            let ok = await LocationPublishPipeline.shared.retryOutboxItem(item, now: Date())
            engine.recordOutboxRetryOutcome(key: item.key, succeeded: ok, now: Date())
        }
        LocationPublishPipeline.shared.savePersistedOutbox(engine.outbox)
    }

    private func handleConnectivityChange(isReachable: Bool, usesWifi: Bool) {
        lastPathUsesWifi = usesWifi
        refreshWifiAnchorBssid(usesWifi: usesWifi)
        let effects = engine.onConnectivityChanged(isReachable: isReachable, now: Date())
        if isReachable && engine.isSharing {
            RelaySocket.shared.wake(reconnectIfBackingOff: true)
        }
        applyEffects(effects)
    }

    private func refreshWifiAnchorBssid(usesWifi: Bool) {
        wifiFetchGeneration += 1
        let generation = wifiFetchGeneration
        guard usesWifi else {
            engine.setConnectedWifiBssid(nil, at: Self.monotonicNow())
            return
        }
        Task { @MainActor [weak self] in
            let network = await NEHotspotNetwork.fetchCurrent()
            guard let self, self.wifiFetchGeneration == generation else { return }
            self.engine.setConnectedWifiBssid(network?.bssid, at: Self.monotonicNow())
        }
    }

    // MARK: - BGAppRefreshTask

    private func scheduleBackgroundAppRefresh(after interval: TimeInterval, forceResubmit: Bool = false) {
        guard bgTaskRegistered, (forceResubmit || !bgRefreshScheduled) else { return }
        let request = BGAppRefreshTaskRequest(identifier: Self.bgRefreshTaskIdentifier)
        request.earliestBeginDate = Date(timeIntervalSinceNow: interval)
        do {
            try BGTaskScheduler.shared.submit(request)
            bgRefreshScheduled = true
        } catch {
            serviceLog.debug("BGAppRefreshTask submit skipped: \(error.localizedDescription)")
        }
    }

    private func cancelBackgroundAppRefresh() {
        guard bgRefreshScheduled else { return }
        BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: Self.bgRefreshTaskIdentifier)
        bgRefreshScheduled = false
    }

    private func handleBackgroundAppRefresh(_ task: BGAppRefreshTask) async {
        bgRefreshScheduled = false
        guard engine.isSharing else {
            task.setTaskCompleted(success: true)
            return
        }
        scheduleBackgroundAppRefresh(after: LocationPolicy.bgAppRefreshIntervalSeconds)

        let work = Task { @MainActor [weak self] in
            guard let self else { return }
            let subscribed = await RelaySocket.shared.ensureSubscribed(timeout: 5)
            let burstEffects = self.engine.requestOnDemandBurst(
                nowMonotonic: Self.monotonicNow(),
                reason: .activeCheckCeiling
            )
            self.applyEffects(burstEffects)
            await self.runHeartbeatTick(forcePublish: false)
            await self.flushOutboxNow()
            if subscribed {
                await RelaySocket.shared.drainPendingInbound(timeout: 3)
            }
            if UIApplication.shared.applicationState == .background {
                if !self.isTrackingActive || self.appliedPlan.mode == .stationaryBackground {
                    await RelaySocket.shared.flushAndClose(timeout: 2)
                } else {
                    _ = await RelaySocket.shared.flushPendingWrites(timeout: 2)
                }
            }
        }
        task.expirationHandler = { [weak self] in
            work.cancel()
            Task { @MainActor [weak self] in
                guard let self else { return }
                if UIApplication.shared.applicationState == .background &&
                    (!self.isTrackingActive || self.appliedPlan.mode == .stationaryBackground) {
                    RelaySocket.shared.stop()
                }
            }
        }
        await work.value
        task.setTaskCompleted(success: !work.isCancelled)
    }

    // MARK: - Fix Ingestion

    private func ingestPlatformLocation(_ loc: CLLocation) {
        RelaySocket.shared.wake()
        let now = Date()
        let nowMonotonic = Self.monotonicNow()
        let age = max(0, now.timeIntervalSince(loc.timestamp))
        let fixMonotonic = nowMonotonic - age

        let acc: Double? = (loc.horizontalAccuracy.isFinite && loc.horizontalAccuracy >= 0)
            ? loc.horizontalAccuracy
            : nil
        let speed: Double? = (loc.speed.isFinite && loc.speed >= 0) ? loc.speed : nil
        let speedAcc: Double? = (loc.speedAccuracy.isFinite && loc.speedAccuracy >= 0)
            ? loc.speedAccuracy
            : nil

        let rawSample = FixSample(
            latitude: loc.coordinate.latitude,
            longitude: loc.coordinate.longitude,
            accuracyMeters: acc,
            speedMetersPerSecond: speed,
            speedAccuracyMetersPerSecond: speedAcc,
            monotonicSeconds: fixMonotonic
        )
        let candidate = FixCandidate(
            latitude: loc.coordinate.latitude,
            longitude: loc.coordinate.longitude,
            accuracyMeters: loc.horizontalAccuracy,
            speedMetersPerSecond: speed,
            speedAccuracyMetersPerSecond: speedAcc,
            measuredAt: loc.timestamp,
            monotonicSeconds: fixMonotonic
        )

        let effects = engine.onLocationFix(
            candidate,
            rawSample: rawSample,
            now: now,
            nowMonotonic: nowMonotonic
        )
        applyEffects(effects)
    }

    // MARK: - Helpers

    private func currentBatteryPercent() -> Float {
        let raw = UIDevice.current.batteryLevel
        if raw >= 0 && raw.isFinite {
            lastValidBattery = min(100, raw * 100)
        }
        return lastValidBattery ?? 100
    }

    private func pruneExpiredTemporaryLinks() {
        let now = Date()
        for link in Database.shared.temporaryLinksSubject.value where link.deleteAt <= now {
            Database.shared.deleteTemporaryLink(link)
        }
    }

    private static var hasBackgroundLocationMode: Bool {
        let modes = Bundle.main.object(forInfoDictionaryKey: "UIBackgroundModes") as? [String] ?? []
        return modes.contains("location")
    }

    private static func isDeviceCharging() -> Bool {
        let state = UIDevice.current.batteryState
        return state == .charging || state == .full
    }

    private static func monotonicNow() -> TimeInterval {
        ProcessInfo.processInfo.systemUptime
    }

    private static func mapAuthorization(_ status: CLAuthorizationStatus) -> AuthorizationLevel {
        switch status {
        case .authorizedAlways: return .always
        case .authorizedWhenInUse: return .whenInUse
        case .notDetermined: return .notDetermined
        case .denied, .restricted: return .deniedOrRestricted
        @unknown default: return .deniedOrRestricted
        }
    }

    private static func mapAccuracy(_ level: AccuracyLevel) -> CLLocationAccuracy {
        switch level {
        case .best: return kCLLocationAccuracyBest
        case .nearestTenMeters: return kCLLocationAccuracyNearestTenMeters
        case .hundredMeters: return kCLLocationAccuracyHundredMeters
        case .kilometer: return kCLLocationAccuracyKilometer
        }
    }

    private static func waypointSignature(_ waypoints: [Waypoint]) -> [String] {
        waypoints.map { "\($0.id):\($0.name):\($0.range):\($0.coord.lat):\($0.coord.lon)" }
    }
}

// MARK: - CLLocationManagerDelegate

extension LocationService: CLLocationManagerDelegate {
    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        Task { @MainActor [weak self] in
            self?.reconcileSharingState()
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard !locations.isEmpty else { return }
        Task { @MainActor [weak self] in
            guard let self else { return }
            for loc in locations {
                self.ingestPlatformLocation(loc)
            }
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didExitRegion region: CLRegion) {
        guard region.identifier == StationaryGeofence.defaultIdentifier else { return }
        Task { @MainActor [weak self] in
            guard let self else { return }
            serviceLog.info("Stationary exit geofence fired; waking high-accuracy burst")
            RelaySocket.shared.wake()
            let effects = self.engine.onStationaryGeofenceExit(nowMonotonic: Self.monotonicNow())
            self.applyEffects(effects)
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        let code = (error as? CLError)?.code
        if code == .locationUnknown { return }
        serviceLog.warning("CLLocationManager error: \(error.localizedDescription)")
    }
}
