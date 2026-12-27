import Foundation

/// Declarative side-effects produced by `LocationEngine` for the thin iOS `LocationService` shell.
public struct LocationEngineEffects: Sendable, Equatable {
    /// Target CoreLocation / geofence / BGTaskScheduler configuration to reconcile against.
    public let plan: CoreLocationPlan
    /// Whether the shell should persist/enrich/publish the current `heldFix` now.
    public let shouldPublishFix: Bool
    /// True when the publish bypasses cadence deduplication (e.g. burst completion or ceiling).
    public let forcePublish: Bool
    /// True when the shell should issue an immediate one-shot `requestLocation()` for a new burst.
    public let startBurstCapture: Bool
    /// True when an active burst window just finished (either target accuracy or timeout).
    public let burstCompleted: Bool
    /// True when the shell should flush due entries in `UploadOutbox`.
    public let flushOutbox: Bool
    /// Reason a forced/on-demand burst was started on this transition, if any.
    public let startedBurstReason: ForcedFixReason?

    public init(
        plan: CoreLocationPlan,
        shouldPublishFix: Bool = false,
        forcePublish: Bool = false,
        startBurstCapture: Bool = false,
        burstCompleted: Bool = false,
        flushOutbox: Bool = false,
        startedBurstReason: ForcedFixReason? = nil
    ) {
        self.plan = plan
        self.shouldPublishFix = shouldPublishFix
        self.forcePublish = forcePublish
        self.startBurstCapture = startBurstCapture
        self.burstCompleted = burstCompleted
        self.flushOutbox = flushOutbox
        self.startedBurstReason = startedBurstReason
    }
}

/// Pure, deterministic state machine orchestrating FindFamily iOS location tracking.
///
/// Coordinates:
/// - `FixPolicy` (validation, staleness guard, best-fix selection, burst capture),
/// - `WifiAnchorPolicy` (stationary Wi-Fi BSSID anchor indoor drift suppression + mobile-AP escape),
/// - `MovementDetector` (moving/stationary detection across coarse & sharp fixes),
/// - `LocationPolicy` (adaptive CoreLocation plan + stationary exit geofence bubble),
/// - `ForcedFixPolicy` (5/10/15-min staleness probes + 15-min active-check ceiling),
/// - `PublishCadencePolicy` (idle stationary deduplication, 10 s moving throttle, 5 min keepalive),
/// - `UploadOutbox` (coalesced offline queue + bounded exponential backoff).
public struct LocationEngine: Sendable {
    public private(set) var isSharing: Bool = false
    public private(set) var authorization: AuthorizationLevel = .notDetermined
    public private(set) var isForeground: Bool = false
    public private(set) var hasActiveViewers: Bool = false
    public private(set) var lowPowerMode: Bool = false
    public private(set) var isCharging: Bool = false
    public private(set) var isNetworkReachable: Bool = true

    public private(set) var heldFix: FixCandidate?
    public private(set) var motion = MovementDetector()
    public private(set) var wifiAnchor = WifiAnchorPolicy()
    public private(set) var burstWindow: BurstCaptureWindow?
    public private(set) var lastPublished: PublishedSnapshot?
    public private(set) var lastForcedFixAttemptMonotonic: TimeInterval?
    public private(set) var outbox: UploadOutbox

    /// Monotonic timestamp (epoch ms) of the last `reportedAt` minted by this device,
    /// guaranteeing non-regressing `reportedAt` even across NTP wall-clock steps.
    public private(set) var lastReportedAtEpochMillis: Int64 = 0

    public init(outbox: UploadOutbox = UploadOutbox()) {
        self.outbox = outbox
    }

    /// Current CoreLocation plan derived purely from engine state.
    public var currentPlan: CoreLocationPlan {
        LocationPolicy.plan(
            LocationPolicyInput(
                isSharing: isSharing,
                authorization: authorization,
                isForeground: isForeground,
                hasActiveViewers: hasActiveViewers,
                isMoving: motion.isMoving,
                isBurstActive: burstWindow != nil,
                lowPowerMode: lowPowerMode,
                stationaryAnchor: heldFix
            )
        )
    }

    /// Mints a monotonic `reportedAt` timestamp (matches Android `OwnFixStamps.next`).
    public mutating func nextReportedAt(wallNow: Date) -> Date {
        let wallMs = Int64((wallNow.timeIntervalSince1970 * 1000.0).rounded())
        let nextMs = max(wallMs, lastReportedAtEpochMillis + 1)
        lastReportedAtEpochMillis = nextMs
        return Date(timeIntervalSince1970: TimeInterval(nextMs) / 1000.0)
    }

    /// Updates environment/sharing/authorization flags and returns the reconciled effects.
    /// Turning `isSharing` off performs a complete teardown (zero radios, zero geofences, cleared outbox).
    public mutating func reconfigure(
        isSharing: Bool,
        authorization: AuthorizationLevel,
        isForeground: Bool,
        hasActiveViewers: Bool = false,
        lowPowerMode: Bool,
        isCharging: Bool,
        nowMonotonic: TimeInterval
    ) -> LocationEngineEffects {
        let wasSharing = self.isSharing
        let wasForeground = self.isForeground
        let prevAuth = self.authorization
        let wasActive = wasSharing && prevAuth.canTrackForeground && (wasForeground || prevAuth.canTrackBackground)

        self.isSharing = isSharing
        self.authorization = authorization
        self.isForeground = isForeground
        self.hasActiveViewers = hasActiveViewers
        self.lowPowerMode = lowPowerMode
        self.isCharging = isCharging

        if !isSharing {
            return teardown()
        }

        let nowActive = authorization.canTrackForeground && (isForeground || authorization.canTrackBackground)
        guard nowActive else {
            burstWindow = nil
            return LocationEngineEffects(plan: currentPlan)
        }

        // Starting fresh sharing, gaining authorization, or returning to foreground while sharing:
        // wake movement window (if we have no fix yet) and trigger an on-demand fresh burst.
        if !wasActive || (!wasForeground && isForeground) {
            if heldFix == nil {
                motion.markMoving(nowMonotonic: nowMonotonic)
            }
            return beginBurst(reason: .onDemand, nowMonotonic: nowMonotonic)
        }

        return LocationEngineEffects(plan: currentPlan)
    }

    /// Explicitly starts a bounded high-accuracy capture burst (live ping, refresh, geofence exit).
    public mutating func requestOnDemandBurst(
        nowMonotonic: TimeInterval,
        reason: ForcedFixReason = .onDemand
    ) -> LocationEngineEffects {
        guard isSharing, authorization.canTrackForeground else {
            return LocationEngineEffects(plan: .off)
        }
        if !isForeground && !authorization.canTrackBackground {
            return LocationEngineEffects(plan: .off)
        }
        return beginBurst(reason: reason, nowMonotonic: nowMonotonic)
    }

    /// Processes a stationary geofence exit wakeup from iOS CoreLocation.
    public mutating func onStationaryGeofenceExit(nowMonotonic: TimeInterval) -> LocationEngineEffects {
        guard isSharing, authorization.canTrackBackground else {
            return LocationEngineEffects(plan: currentPlan)
        }
        motion.markMoving(nowMonotonic: nowMonotonic)
        return beginBurst(reason: .onDemand, nowMonotonic: nowMonotonic)
    }

    /// Processes CoreLocation's hardware `CLLocationUpdate.stationary` hint.
    public mutating func onCoreLocationStationaryHint(
        _ isStationary: Bool,
        nowMonotonic: TimeInterval
    ) -> LocationEngineEffects {
        guard isSharing else { return LocationEngineEffects(plan: .off) }
        _ = motion.onCoreLocationStationaryHint(isStationary, nowMonotonic: nowMonotonic)
        return LocationEngineEffects(plan: currentPlan)
    }

    /// Updates the currently connected Wi-Fi access point BSSID (normalized by `WifiAnchorPolicy`).
    /// Passing `nil` (disconnected, cellular, or unavailable) immediately stops anchoring to any prior AP.
    public mutating func setConnectedWifiBssid(_ bssid: String?, at nowMonotonic: TimeInterval) {
        wifiAnchor.setConnectedBssid(bssid, at: nowMonotonic)
    }

    /// Single intake for every CoreLocation fix (liveUpdates, delegate, significant-change, burst).
    ///
    /// Applies `WifiAnchorPolicy` drift suppression first, then routes the effective fix (including
    /// coarse >100 m fixes when unanchored) to `MovementDetector` before applying `FixPolicy` for
    /// `heldFix` and burst capture.
    public mutating func onLocationFix(
        _ candidate: FixCandidate,
        rawSample: FixSample,
        now: Date,
        nowMonotonic: TimeInterval
    ) -> LocationEngineEffects {
        guard isSharing else { return LocationEngineEffects(plan: .off) }

        // 1. Apply stationary Wi-Fi anchor indoor drift suppression.
        let effectiveSample: FixSample
        let effectiveCandidate: FixCandidate
        let suppressedAnchor: WifiAnchor?
        switch wifiAnchor.filter(rawSample, nowMonotonic: nowMonotonic) {
        case .passThrough:
            effectiveSample = rawSample
            effectiveCandidate = candidate
            suppressedAnchor = nil
        case .suppressed(let anchor):
            effectiveSample = FixSample(
                latitude: anchor.latitude,
                longitude: anchor.longitude,
                accuracyMeters: anchor.accuracyMeters,
                speedMetersPerSecond: 0,
                speedAccuracyMetersPerSecond: 0,
                monotonicSeconds: rawSample.monotonicSeconds
            )
            effectiveCandidate = FixCandidate(
                latitude: anchor.latitude,
                longitude: anchor.longitude,
                accuracyMeters: anchor.accuracyMeters,
                speedMetersPerSecond: 0,
                speedAccuracyMetersPerSecond: 0,
                measuredAt: candidate.measuredAt,
                monotonicSeconds: candidate.monotonicSeconds
            )
            suppressedAnchor = anchor
        }

        // 2. Feed effective sample into movement detector first.
        _ = motion.onFix(effectiveSample, nowMonotonic: nowMonotonic)

        // 3. If a high-accuracy burst is active, track best fix inside the window.
        var burstCompleted = false
        var forcePublish = false
        if var window = burstWindow {
            window.record(effectiveCandidate, now: now)
            if window.reachedTargetAccuracy || window.isTimedOut(nowMonotonic: nowMonotonic) {
                burstWindow = nil
                burstCompleted = true
                if let best = window.bestFix {
                    if FixPolicy.shouldAcceptFix(candidate: best, held: heldFix, now: now)
                        || heldFix == nil
                    {
                        heldFix = best
                    } else if best.monotonicSeconds > (heldFix?.monotonicSeconds ?? -.infinity) {
                        // A burst-captured sharp fix that met target accuracy replaces held.
                        heldFix = best
                    }
                    forcePublish = true
                }
            } else {
                burstWindow = window
            }
        }

        // 4. Normal best-fix selection.
        let accepted: Bool
        if let anchor = suppressedAnchor {
            let needsAnchorUpdate: Bool
            if let held = heldFix {
                let distFromAnchor = FixPolicy.haversineMeters(
                    lat1: held.latitude,
                    lon1: held.longitude,
                    lat2: anchor.latitude,
                    lon2: anchor.longitude
                )
                let ageMonotonic = effectiveCandidate.monotonicSeconds - held.monotonicSeconds
                needsAnchorUpdate = distFromAnchor > WifiAnchorPolicy.indoorJitterBandMeters
                    || ageMonotonic > FixPolicy.fixMaxAgeSeconds
            } else {
                needsAnchorUpdate = true
            }
            if needsAnchorUpdate
                && FixPolicy.shouldAcceptFix(candidate: effectiveCandidate, held: heldFix, now: now)
            {
                heldFix = effectiveCandidate
                accepted = true
            } else {
                accepted = false
            }
        } else if FixPolicy.shouldAcceptFix(candidate: effectiveCandidate, held: heldFix, now: now) {
            heldFix = effectiveCandidate
            accepted = true
        } else {
            accepted = false
        }

        let shouldPublish = forcePublish || accepted
        return LocationEngineEffects(
            plan: currentPlan,
            shouldPublishFix: shouldPublish,
            forcePublish: forcePublish,
            startBurstCapture: false,
            burstCompleted: burstCompleted,
            flushOutbox: isNetworkReachable && !outbox.dueItems(nowEpochSeconds: now.timeIntervalSince1970).isEmpty
        )
    }

    /// Periodic heartbeat tick (every 30 s while active, or on BGAppRefreshTask wake).
    public mutating func onHeartbeatTick(
        battery: Float,
        targetIds: Set<Int64>,
        now: Date,
        nowMonotonic: TimeInterval
    ) -> LocationEngineEffects {
        guard isSharing else { return LocationEngineEffects(plan: .off) }

        // 1. Re-evaluate motion stillness.
        _ = motion.onTick(nowMonotonic: nowMonotonic)

        // 2. Complete any timed-out burst window and step back down cleanly.
        var burstCompleted = false
        var forcePublish = false
        if let window = burstWindow, window.isTimedOut(nowMonotonic: nowMonotonic) {
            burstWindow = nil
            burstCompleted = true
            if let best = window.bestFix {
                if FixPolicy.shouldAcceptFix(candidate: best, held: heldFix, now: now) || heldFix == nil {
                    heldFix = best
                }
                forcePublish = true
            } else if heldFix != nil {
                // Burst got no sharper fix (e.g. basement), still send a keepalive if ceiling triggered.
                forcePublish = true
            }
        }

        // 3. Check if a forced-fix burst is due (power-state staleness interval or 15-min ceiling).
        var startBurst = false
        var startedReason: ForcedFixReason?
        let canRunUpdates = isForeground || authorization.canTrackBackground
        if burstWindow == nil && !burstCompleted && canRunUpdates {
            let interval = ForcedFixPolicy.intervalSeconds(isCharging: isCharging, lowPowerMode: lowPowerMode)
            let reason = ForcedFixPolicy.dueReason(
                nowMonotonic: nowMonotonic,
                heldFixMonotonic: heldFix?.monotonicSeconds,
                lastAttemptMonotonic: lastForcedFixAttemptMonotonic,
                intervalSeconds: interval,
                ceilingEnabled: !targetIds.isEmpty
            )
            if let reason {
                lastForcedFixAttemptMonotonic = nowMonotonic
                burstWindow = BurstCaptureWindow(startedAtMonotonic: nowMonotonic)
                startBurst = true
                startedReason = reason
            }
        }

        // 4. Evaluate publish cadence deduplication.
        var shouldPublish = false
        if let held = heldFix {
            let check = PublishCheckInput(
                fixMonotonicSeconds: held.monotonicSeconds,
                battery: battery,
                targetIds: targetIds,
                nowMonotonic: nowMonotonic,
                last: lastPublished,
                isMoving: motion.isMoving,
                force: forcePublish
            )
            shouldPublish = PublishCadencePolicy.shouldPublish(check)
        }

        let hasDueOutbox = isNetworkReachable
            && !outbox.dueItems(nowEpochSeconds: now.timeIntervalSince1970).isEmpty

        return LocationEngineEffects(
            plan: currentPlan,
            shouldPublishFix: shouldPublish,
            forcePublish: forcePublish,
            startBurstCapture: startBurst,
            burstCompleted: burstCompleted,
            flushOutbox: hasDueOutbox,
            startedBurstReason: startedReason
        )
    }

    /// Updates network reachability from `NWPathMonitor` or `RelaySocket` subscribe events.
    public mutating func onConnectivityChanged(
        isReachable: Bool,
        now: Date
    ) -> LocationEngineEffects {
        let wasReachable = isNetworkReachable
        isNetworkReachable = isReachable
        if isReachable && (!wasReachable || !outbox.isEmpty) {
            outbox.onConnectivityRestored(nowEpochSeconds: now.timeIntervalSince1970)
        }
        let flush = isSharing && isReachable && !outbox.dueItems(nowEpochSeconds: now.timeIntervalSince1970).isEmpty
        return LocationEngineEffects(plan: currentPlan, flushOutbox: flush)
    }

    /// Records the outcome of a publish pass: updates `lastPublished` and coalesces failed targets into `outbox`.
    public mutating func recordPublishOutcome(
        fixMonotonicSeconds: TimeInterval,
        battery: Float,
        targetIds: Set<Int64>,
        succeededTargets: [UploadTargetKey],
        failedUploads: [PendingUpload],
        now: Date,
        nowMonotonic: TimeInterval
    ) {
        let nowEpoch = now.timeIntervalSince1970
        for key in succeededTargets {
            outbox.markSucceeded(key)
        }
        for failed in failedUploads {
            outbox.enqueue(failed, nowEpochSeconds: nowEpoch)
        }
        lastPublished = PublishedSnapshot(
            fixMonotonicSeconds: fixMonotonicSeconds,
            battery: battery,
            targetIds: targetIds,
            publishedAtMonotonic: nowMonotonic
        )
    }

    /// Records the outcome of retrying one queued outbox item.
    public mutating func recordOutboxRetryOutcome(
        key: UploadTargetKey,
        succeeded: Bool,
        now: Date
    ) {
        if succeeded {
            outbox.markSucceeded(key)
        } else {
            outbox.markFailed(key, nowEpochSeconds: now.timeIntervalSince1970)
        }
    }

    /// Prunes outbox entries for removed/disabled recipients or expired entries.
    public mutating func pruneOutbox(
        activeUserIds: Set<Int64>,
        activeLinkIds: Set<Int64>,
        now: Date
    ) {
        outbox.prune(
            activeUserIds: activeUserIds,
            activeLinkIds: activeLinkIds,
            nowEpochSeconds: now.timeIntervalSince1970
        )
    }

    /// Full teardown when sharing is disabled: stops all radios, clears geofences, bursts, and outbox.
    public mutating func teardown() -> LocationEngineEffects {
        isSharing = false
        burstWindow = nil
        lastPublished = nil
        lastForcedFixAttemptMonotonic = nil
        heldFix = nil
        motion.reset()
        wifiAnchor.reset()
        outbox.clear()
        return LocationEngineEffects(plan: .off)
    }

    private mutating func beginBurst(
        reason: ForcedFixReason,
        nowMonotonic: TimeInterval
    ) -> LocationEngineEffects {
        if burstWindow != nil {
            return LocationEngineEffects(plan: currentPlan)
        }
        lastForcedFixAttemptMonotonic = nowMonotonic
        burstWindow = BurstCaptureWindow(startedAtMonotonic: nowMonotonic)
        return LocationEngineEffects(
            plan: currentPlan,
            startBurstCapture: true,
            startedBurstReason: reason
        )
    }
}
