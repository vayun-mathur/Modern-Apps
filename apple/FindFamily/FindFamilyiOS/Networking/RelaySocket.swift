import Foundation
import CryptoKit
import OSLog
import UIKit

private let relayLog = Logger(subsystem: "cc.findfamily.ios.swift", category: "Relay")

/// The WebSocket-only relay transport (`wss://api.maproj.org/api/ws`), mirroring the Android
/// client (`Networking.kt` + `NetworkingLive.kt`) plus the server's reliable-delivery mode:
///
///     client→server SUB_RELIABLE : [0x0D][u8 version=1][u64 userid][PQC bundle…]
///     server→client SUB_ACK      : [0x10][u8 version][u16 idleTimeoutSecs][u16 inflightMax]
///     server→client MSG_SEQ      : [0x0E][flags][u64 seq][ciphertext…]
///     client→server ACK          : [0x0F][u64 seq]               (cumulative)
///     client→server PUB          : [0x02][flags][u64 recipient][ciphertext…]
///     client→server GETKEY       : [0x04][u64 target]
///     server→client KEYRESP      : [0x05][status][u64 target][bundle…]
///     legacy fallback            : SUB [0x01][u64 userid][bundle…] / MSG [0x03][flags][ciphertext…]
///
/// All integers big-endian; flags bit0 = UWB envelope (else location).
///
/// Reliability contract (server side in location_share_server `findfamily.rs`): every
/// MSG_SEQ stays on the server until we ACK it, and is requeued if the socket dies first.
/// So each frame is ACKed only after it has been decrypted and stored, and a frame can
/// arrive twice (ACK lost in a disconnect); `RelayDedup` drops repeats by ciphertext hash.
///
/// There are deliberately zero HTTP endpoints and zero HTTP fallbacks: registration rides
/// `SUB_RELIABLE`/`SUB`, key lookups ride `GETKEY`, outbound location/UWB traffic rides `PUB`
/// (reusing the live socket or a bounded one-shot WebSocket when woken in the background),
/// and inbound backlog drains automatically upon subscribe.
@MainActor
final class RelaySocket {
    static let shared = RelaySocket()

    nonisolated static let url: URL? = URL(string: "wss://api.maproj.org/api/ws")

    nonisolated static let opSub: UInt8 = 0x01
    nonisolated static let opPub: UInt8 = 0x02
    nonisolated static let opMsg: UInt8 = 0x03
    nonisolated static let opGetKeyRequest: UInt8 = 0x04
    nonisolated static let opGetKeyResponse: UInt8 = 0x05
    nonisolated static let opSubReliable: UInt8 = 0x0D
    nonisolated static let opMsgSeq: UInt8 = 0x0E
    nonisolated static let opAck: UInt8 = 0x0F
    nonisolated static let opSubAck: UInt8 = 0x10
    nonisolated static let reliableVersion: UInt8 = 1
    nonisolated static let flagUwb: UInt8 = 0x01

    /// No SUB_ACK within this window means an older server that ignores 0x0D: fall back
    /// to a plain SUB (no ACKs) on the same socket.
    private nonisolated static let subAckTimeout: TimeInterval = 10
    /// Matches the Android client's GETKEY timeout.
    private nonisolated static let keyTimeout: TimeInterval = 5
    /// Bounded timeout for one-shot background publishes/drains and subscribe waits.
    private nonisolated static let operationTimeout: TimeInterval = 5
    /// Matches Android's reconnect backoff (1 s → 15 s).
    private nonisolated static let backoffInitial: TimeInterval = 1
    private nonisolated static let backoffMax: TimeInterval = 15
    /// Ping cadence until SUB_ACK says otherwise: the server's 75 s idle timeout / 3.
    private nonisolated static let defaultPingInterval: TimeInterval = 25

    private let session: URLSession

    private var loopTask: Task<Void, Never>?
    private var loopID = 0
    private var wantRunning = false
    private var backoffSleepTask: Task<Void, Never>?
    private var resetBackoffOnWake = false
    private var lastBackoffInterruptAt = Date.distantPast

    /// The connected socket, if any.
    private var task: URLSessionWebSocketTask?
    /// True once the server accepted our subscription (SUB_ACK, or the legacy fallback SUB).
    private(set) var isSubscribed = false
    /// True when the server confirmed reliable mode (MSG_SEQ + ACK).
    private var reliable = false
    private var legacyFallbackSent = false
    private var pingInterval: TimeInterval = RelaySocket.defaultPingInterval
    /// Last time anything (frame or pong) arrived on the current socket.
    private var lastInboundAt = Date.distantPast
    /// Last time a MSG / MSG_SEQ payload arrived on the current socket (for background drain settle).
    private var lastMsgReceivedAt = Date.distantPast
    /// Number of inbound payload deliveries currently decrypting/persisting/ACKing.
    private var activeDeliveries = 0
    /// Keepalive for the current socket; started once subscribed, so it uses the interval
    /// the server advertised in SUB_ACK from the first ping.
    private var pingTask: Task<Void, Never>?

    private var lifecycleObservers: [NSObjectProtocol] = []

    /// Callers waiting for the live socket to finish subscribing.
    private var subscribeWaiters: [(token: UUID, continuation: AsyncStream<Bool>.Continuation)] = []

    /// Outstanding GETKEYs on the live socket, keyed by target userid. Multiple concurrent
    /// callers for the same target share one in-flight request (matching Android).
    private var pendingKeys: [Int64: [(token: UUID, continuation: AsyncStream<RelayKeyLookup.KeyResult?>.Continuation)]] = [:]

    private init() {
        let cfg = URLSessionConfiguration.default
        // Surface "offline" as a failed connect (handled by backoff) instead of parking
        // the handshake until connectivity returns.
        cfg.waitsForConnectivity = false
        // Pongs every pingInterval keep traffic flowing well inside this.
        cfg.timeoutIntervalForRequest = 120
        cfg.tlsMinimumSupportedProtocolVersion = .TLSv12
        self.session = URLSession(configuration: cfg)
    }

    deinit {
        loopTask?.cancel()
        pingTask?.cancel()
        backoffSleepTask?.cancel()
        for observer in lifecycleObservers {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    // MARK: - Lifecycle

    /// Called once after `Networking.start()`: connect now if the app is in the
    /// foreground, connect whenever it becomes active, and close cleanly when it goes to
    /// the background without location tracking (iOS would suspend it anyway; a clean
    /// close lets the server requeue at once instead of after its idle timeout).
    func beginLifecycle() {
        guard lifecycleObservers.isEmpty else { return }
        let center = NotificationCenter.default
        lifecycleObservers.append(center.addObserver(
            forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main
        ) { _ in
            Task { @MainActor in RelaySocket.shared.wake(reconnectIfBackingOff: true) }
        })
        lifecycleObservers.append(center.addObserver(
            forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main
        ) { _ in
            Task { @MainActor in
                if !LocationService.shared.isTrackingActive { RelaySocket.shared.stop() }
            }
        })
        if UIApplication.shared.applicationState != .background {
            wake(reconnectIfBackingOff: true)
        }
    }

    /// Any sign of life: app became active, tracking started, a location update, connectivity
    /// restored, or heartbeat tick. Cheap when already connected. Starts the socket if needed
    /// and forces a reconnect if the current one has gone quiet (typical after suspension).
    func wake(reconnectIfBackingOff: Bool = false) {
        guard Networking.shared.isReady, Networking.shared.pqcAvailable else { return }
        let now = Date()
        if let task, isSubscribed, now.timeIntervalSince(lastInboundAt) > pingInterval * 2 {
            relayLog.notice("socket quiet for \(Int(now.timeIntervalSince(self.lastInboundAt)))s on wake; reconnecting")
            task.cancel(with: .goingAway, reason: nil)
        }
        if reconnectIfBackingOff,
           backoffSleepTask != nil,
           now.timeIntervalSince(lastBackoffInterruptAt) >= 1.0 {
            lastBackoffInterruptAt = now
            resetBackoffOnWake = true
            backoffSleepTask?.cancel()
            backoffSleepTask = nil
        }
        start()
    }

    /// Location tracking stopped (not sharing with anyone). Keep the socket unless the app
    /// is in the background, so the map stays live on screen. Checks `.background` rather
    /// than `!= .active`: at a cold start the sharing gate runs while the app is still
    /// `.inactive`, possibly after `didBecomeActive` already fired.
    func trackingStopped() {
        guard UIApplication.shared.applicationState == .background else { return }
        stop()
    }

    func start() {
        guard Networking.shared.isReady, Networking.shared.pqcAvailable else { return }
        wantRunning = true
        guard loopTask == nil else { return }
        loopID += 1
        let id = loopID
        loopTask = Task { [weak self] in
            await self?.runLoop()
            if self?.loopID == id { self?.loopTask = nil }
        }
    }

    /// Closes the socket cleanly (the server then requeues anything we did not ACK).
    func stop() {
        wantRunning = false
        loopID += 1
        loopTask?.cancel()
        loopTask = nil
        backoffSleepTask?.cancel()
        backoffSleepTask = nil
        if let task {
            teardown(task, closeCode: .normalClosure)
        }
        finishSubscribeWaiters(subscribed: false)
    }

    /// Ensures the live socket is connected and subscribed (with our PQC bundle registered),
    /// waiting up to `timeout` seconds. Interrupts backoff sleep so wakes reconnect promptly.
    func ensureSubscribed(timeout: TimeInterval = RelaySocket.operationTimeout) async -> Bool {
        guard Networking.shared.isReady, Networking.shared.pqcAvailable else { return false }
        if let current = task, isSubscribed {
            if Date().timeIntervalSince(lastInboundAt) < pingInterval + 10 {
                return true
            }
            if await Self.ping(current, timeout: min(3, timeout)) {
                if self.task === current { lastInboundAt = Date() }
                return true
            }
            if self.task === current {
                current.cancel(with: .goingAway, reason: nil)
            }
        }
        wake(reconnectIfBackingOff: true)
        return await waitUntilSubscribed(timeout: timeout)
    }

    /// Waits for `markSubscribed` up to `timeout` seconds (does not start the loop itself).
    private func waitUntilSubscribed(timeout: TimeInterval) async -> Bool {
        if isSubscribed, task != nil { return true }
        let token = UUID()
        let (stream, continuation) = AsyncStream<Bool>.makeStream()
        subscribeWaiters.append((token, continuation))
        defer {
            subscribeWaiters.removeAll { $0.token == token }
            continuation.finish()
        }
        return await withTaskGroup(of: Bool.self) { group in
            group.addTask {
                for await ok in stream { return ok }
                return false
            }
            group.addTask {
                try? await Task.sleep(nanoseconds: UInt64(timeout * 1_000_000_000))
                return false
            }
            let first = await group.next() ?? false
            group.cancelAll()
            return first
        }
    }

    /// Sends a WebSocket Ping and waits for the Pong on the current socket, proving that
    /// every `PUB` and `ACK` frame written ahead of it has been processed by the server.
    func flushPendingWrites(timeout: TimeInterval = 2) async -> Bool {
        guard let current = task, isSubscribed else { return false }
        let ok = await Self.ping(current, timeout: timeout)
        if ok, self.task === current {
            lastInboundAt = Date()
        }
        return ok
    }

    /// Waits briefly after subscribe/wake so queued `MSG_SEQ` backlog frames finish arriving,
    /// decrypting, persisting, and ACKing before iOS suspends the process.
    func drainPendingInbound(timeout: TimeInterval = 3) async {
        guard let current = task, isSubscribed else { return }
        let deadline = Date().addingTimeInterval(timeout)
        // Round-trip ping gives the server time to emit the initial backlog burst and confirms
        // any prior outbound frames were received.
        _ = await Self.ping(current, timeout: min(2, timeout))
        let quietWindow: TimeInterval = 0.4
        var sawDeliveries = false
        while !Task.isCancelled, self.task === current, isSubscribed, Date() < deadline {
            if activeDeliveries > 0 {
                sawDeliveries = true
            } else if Date().timeIntervalSince(lastMsgReceivedAt) >= quietWindow {
                break
            }
            try? await Task.sleep(nanoseconds: 100_000_000)
        }
        // If we processed frames (and thus wrote ACKs), one quick ping/pong ensures the server
        // received our ACKs before any subsequent close or suspension.
        let remaining = deadline.timeIntervalSinceNow
        if sawDeliveries, remaining > 0.2, self.task === current, isSubscribed {
            _ = await Self.ping(current, timeout: min(1.5, remaining))
        }
    }

    /// Confirms pending outbound `PUB`/`ACK` frames reached the server, then closes cleanly.
    /// Used at the end of a background refresh wake so iOS doesn't freeze an open socket.
    func flushAndClose(timeout: TimeInterval = 2) async {
        _ = await flushPendingWrites(timeout: timeout)
        stop()
    }

    // MARK: - Connection loop

    private func runLoop() async {
        var backoff = Self.backoffInitial
        while wantRunning && !Task.isCancelled {
            let subscribed = await runOneConnection()
            if !wantRunning || Task.isCancelled { break }
            if subscribed { backoff = Self.backoffInitial }
            let sleepSeconds = backoff
            backoff = min(backoff * 2, Self.backoffMax)
            let sleepTask = Task<Void, Never> {
                _ = try? await Task.sleep(nanoseconds: UInt64(sleepSeconds * 1_000_000_000))
            }
            backoffSleepTask = sleepTask
            await sleepTask.value
            if backoffSleepTask == sleepTask { backoffSleepTask = nil }
            if resetBackoffOnWake {
                resetBackoffOnWake = false
                backoff = Self.backoffInitial
            }
        }
    }

    /// One socket from connect to death. Returns whether it got subscribed.
    private func runOneConnection() async -> Bool {
        guard let url = Self.url, url.scheme == "wss" else { return false }
        let task = session.webSocketTask(with: url)
        self.task = task
        isSubscribed = false
        reliable = false
        legacyFallbackSent = false
        pingInterval = Self.defaultPingInterval
        lastInboundAt = Date()
        task.resume()

        var everSubscribed = false
        defer { teardown(task) }

        let subFrame = Self.buildSubscribeFrame(
            reliable: true,
            userId: Networking.shared.userid,
            pqcPublicBundle: Networking.shared.pqcPublicBundle
        )
        guard (try? await task.send(.data(subFrame))) != nil else {
            return false
        }
        let fallback = Task { [weak self] in
            guard let self else { return }
            await self.legacyFallbackIfNoSubAck(task)
        }
        defer { fallback.cancel() }

        do {
            while true {
                let message = try await task.receive()
                lastInboundAt = Date()
                guard case .data(let frame) = message else { continue }
                await handle(frame, on: task)
                if isSubscribed { everSubscribed = true }
            }
        } catch {
            relayLog.notice("relay socket ended: \(error.localizedDescription)")
        }
        return everSubscribed || isSubscribed
    }

    /// Clears per-socket state, but only if `task` is still the current socket (a stop()
    /// followed by start() may already have replaced it).
    private func teardown(_ task: URLSessionWebSocketTask, closeCode: URLSessionWebSocketTask.CloseCode = .goingAway) {
        guard self.task === task else { return }
        task.cancel(with: closeCode, reason: nil)
        self.task = nil
        pingTask?.cancel()
        pingTask = nil
        isSubscribed = false
        reliable = false
        for (_, waiters) in pendingKeys {
            for waiter in waiters { waiter.continuation.finish() }
        }
        pendingKeys.removeAll()
    }

    /// Pings every `pingInterval` (the server closes reliable sockets after 3 silent
    /// intervals) and, like Android's supervisor, treats 3 intervals without any inbound
    /// frame or pong as a half-open socket and forces a reconnect.
    private func pingLoop(_ task: URLSessionWebSocketTask) async {
        while !Task.isCancelled {
            try? await Task.sleep(nanoseconds: UInt64(pingInterval * 1_000_000_000))
            if Task.isCancelled || self.task !== task { return }
            task.sendPing { error in
                guard error == nil else { return }
                Task { @MainActor in
                    if RelaySocket.shared.task === task { RelaySocket.shared.lastInboundAt = Date() }
                }
            }
            let idle = Date().timeIntervalSince(lastInboundAt)
            if idle > pingInterval * 3 {
                relayLog.notice("no inbound for \(Int(idle))s; socket half-open, reconnecting")
                task.cancel(with: .goingAway, reason: nil)
                return
            }
        }
    }

    private func legacyFallbackIfNoSubAck(_ task: URLSessionWebSocketTask) async {
        try? await Task.sleep(nanoseconds: UInt64(Self.subAckTimeout * 1_000_000_000))
        guard !Task.isCancelled, self.task === task, !isSubscribed else { return }
        relayLog.notice("no SUB_ACK; server predates reliable mode, falling back to plain SUB")
        legacyFallbackSent = true
        let subFrame = Self.buildSubscribeFrame(
            reliable: false,
            userId: Networking.shared.userid,
            pqcPublicBundle: Networking.shared.pqcPublicBundle
        )
        guard (try? await task.send(.data(subFrame))) != nil else { return }
        if self.task === task { markSubscribed(reliable: false, on: task) }
    }

    private func markSubscribed(reliable: Bool, on task: URLSessionWebSocketTask) {
        self.reliable = reliable
        isSubscribed = true
        lastInboundAt = Date()
        pingTask?.cancel()
        pingTask = Task { [weak self] in
            guard let self else { return }
            await self.pingLoop(task)
        }
        finishSubscribeWaiters(subscribed: true)
        relayLog.info("relay subscribed reliable=\(reliable) ping=\(Int(self.pingInterval))s")
        LocationService.shared.onRelaySubscribed()
    }

    private func finishSubscribeWaiters(subscribed: Bool) {
        let waiters = subscribeWaiters
        subscribeWaiters.removeAll()
        for waiter in waiters {
            waiter.continuation.yield(subscribed)
            waiter.continuation.finish()
        }
    }

    // MARK: - Binary Wire Framing (big-endian, matching Android & location_share_server)

    /// Builds `SUB_RELIABLE` (`[0x0D][0x01][u64 userid][PQC bundle…]`) or legacy `SUB`
    /// (`[0x01][u64 userid][PQC bundle…]`) — SUB doubles as PQC key registration.
    static func buildSubscribeFrame(reliable: Bool, userId: Int64, pqcPublicBundle: Data?) -> Data {
        var frame = Data([reliable ? opSubReliable : opSub])
        if reliable { frame.append(reliableVersion) }
        appendU64(&frame, UInt64(bitPattern: userId))
        if let bundle = pqcPublicBundle, !bundle.isEmpty { frame.append(bundle) }
        return frame
    }

    /// Builds `PUB`: `[0x02][flags][u64 recipient BE][ciphertext…]`.
    static func buildPublishFrame(recipient: Int64, isUwb: Bool, sealed: Data) -> Data {
        var frame = Data([opPub, isUwb ? flagUwb : 0])
        appendU64(&frame, UInt64(bitPattern: recipient))
        frame.append(sealed)
        return frame
    }

    /// Builds cumulative `ACK`: `[0x0F][u64 seq BE]`.
    static func buildAckFrame(seq: UInt64) -> Data {
        var frame = Data([opAck])
        appendU64(&frame, seq)
        return frame
    }

    /// Parses `SUB_ACK`: `[0x10][version][u16 idleTimeoutSecs BE][u16 inflightMax BE]`.
    static func parseSubAck(_ frame: Data) -> (version: UInt8, idleTimeoutSecs: UInt16, inflightMax: UInt16)? {
        let bytes = [UInt8](frame)
        guard bytes.count >= 6, bytes[0] == opSubAck else { return nil }
        return (bytes[1], readU16(bytes, 2), readU16(bytes, 4))
    }

    /// Parses `MSG_SEQ`: `[0x0E][flags][u64 seq BE][ciphertext…]`.
    static func parseMsgSeq(_ frame: Data) -> (isUwb: Bool, seq: UInt64, payload: Data)? {
        let bytes = [UInt8](frame)
        guard bytes.count >= 10, bytes[0] == opMsgSeq else { return nil }
        return (bytes[1] & flagUwb != 0, readU64(bytes, 2), Data(bytes[10...]))
    }

    /// Parses legacy `MSG`: `[0x03][flags][ciphertext…]`.
    static func parseMsg(_ frame: Data) -> (isUwb: Bool, payload: Data)? {
        let bytes = [UInt8](frame)
        guard bytes.count >= 2, bytes[0] == opMsg else { return nil }
        return (bytes[1] & flagUwb != 0, Data(bytes[2...]))
    }

    private func handle(_ frame: Data, on task: URLSessionWebSocketTask) async {
        guard let op = frame.first else { return }
        switch op {
        case Self.opSubAck:
            guard let subAck = Self.parseSubAck(frame), !legacyFallbackSent else { return }
            let idle = TimeInterval(subAck.idleTimeoutSecs)
            if idle > 0 { pingInterval = min(max(idle / 3, 5), 60) }
            markSubscribed(reliable: true, on: task)
        case Self.opMsgSeq:
            guard let msg = Self.parseMsgSeq(frame) else { return }
            lastMsgReceivedAt = Date()
            activeDeliveries += 1
            defer { activeDeliveries = max(0, activeDeliveries - 1) }
            await deliver(msg.payload, isUwb: msg.isUwb)
            // ACK only after the payload is processed and stored: an ACK is the server's
            // licence to forget the frame.
            if self.task === task {
                try? await task.send(.data(Self.buildAckFrame(seq: msg.seq)))
            }
        case Self.opMsg:
            guard let msg = Self.parseMsg(frame) else { return }
            lastMsgReceivedAt = Date()
            activeDeliveries += 1
            defer { activeDeliveries = max(0, activeDeliveries - 1) }
            await deliver(msg.payload, isUwb: msg.isUwb)
        case Self.opGetKeyResponse:
            guard let reply = RelayKeyLookup.parseAny(frame) else { return }
            if let waiters = pendingKeys.removeValue(forKey: reply.target) {
                for waiter in waiters {
                    waiter.continuation.yield(reply.result)
                    waiter.continuation.finish()
                }
            }
        default:
            break
        }
    }

    /// Decrypts and hands one pushed payload to `LocationInboundPipeline`.
    /// A repeat (redelivered after a lost ACK) is skipped but still ACKed by the caller.
    private func deliver(_ sealed: Data, isUwb: Bool) async {
        guard let digest = RelayDedup.shared.beginProcessing(sealed) else { return }
        defer { RelayDedup.shared.finishProcessing(digest, commit: true) }
        if isUwb {
            if let env = await Networking.shared.decodeUwb(sealed: sealed) {
                LocationInboundPipeline.shared.handleIncomingUwb([env])
            }
        } else if let loc = await Networking.shared.decodeLocation(sealed: sealed) {
            await LocationInboundPipeline.shared.handleIncomingLocations([loc])
        }
        // Committed in defer even when decryption failed: a byte-identical retry fails the same way.
    }

    // MARK: - Requests (WebSocket-only: live reuse + bounded one-shot background fallback)

    /// Registers our PQC bundle over WebSocket via `SUB_RELIABLE` (which doubles as
    /// registration on the server). Reuses the live socket when running, or executes a
    /// bounded one-shot `SUB_RELIABLE` + backlog drain + clean close when background-only.
    func registerPqcBundle(timeout: TimeInterval = RelaySocket.operationTimeout) async -> Bool {
        guard Networking.shared.isReady,
              let bundle = Networking.shared.pqcPublicBundle,
              !bundle.isEmpty else { return false }

        if let current = task, isSubscribed {
            let frame = Self.buildSubscribeFrame(
                reliable: reliable,
                userId: Networking.shared.userid,
                pqcPublicBundle: bundle
            )
            if (try? await current.send(.data(frame))) != nil,
               await Self.ping(current, timeout: timeout) {
                if self.task === current { lastInboundAt = Date() }
                return true
            }
            if self.task === current {
                current.cancel(with: .goingAway, reason: nil)
            }
        }

        if wantRunning {
            if await ensureSubscribed(timeout: timeout) {
                return true
            }
        }

        return await withBackgroundAssertion(name: "FindFamilyRelayRegister") {
            await self.oneShotRegisterAndDrain(timeout: timeout)
        }
    }

    /// Sends an already-sealed payload as `PUB` over `wss://api.maproj.org/api/ws`.
    /// 1. Uses the live subscribed socket immediately when fresh.
    /// 2. Probes a quiet live socket with Ping/Pong before trusting it (since `PUB` has no app ACK).
    /// 3. Awaits an in-flight live subscription when the loop is running.
    /// 4. Falls back to a bounded one-shot WebSocket (`PUB` + Ping/Pong receipt confirmation +
    ///    clean `.normalClosure`, with no `SUB` so it never disturbs any subscription).
    func publish(recipient: Int64, isUwb: Bool, sealed: Data) async -> Bool {
        let frame = Self.buildPublishFrame(recipient: recipient, isUwb: isUwb, sealed: sealed)

        // 1 & 2. Reuse live subscribed socket when healthy.
        if let current = task, isSubscribed {
            let isFresh = Date().timeIntervalSince(lastInboundAt) < pingInterval + 10
            var healthy = isFresh
            if !healthy {
                healthy = await Self.ping(current, timeout: 3)
                if healthy, self.task === current { lastInboundAt = Date() }
            }
            if healthy, self.task === current {
                do {
                    try await current.send(.data(frame))
                    return true
                } catch {
                    if self.task === current {
                        current.cancel(with: .goingAway, reason: nil)
                    }
                }
            } else if self.task === current {
                current.cancel(with: .goingAway, reason: nil)
            }
        }

        // 3. If the live socket loop is active (foreground or background tracking), wait briefly
        //    for it to finish connecting & subscribing so we reuse the persistent socket.
        if wantRunning, await ensureSubscribed(timeout: Self.operationTimeout), let current = task, isSubscribed {
            do {
                try await current.send(.data(frame))
                return true
            } catch {
                if self.task === current {
                    current.cancel(with: .goingAway, reason: nil)
                }
            }
        }

        // 4. Bounded one-shot WebSocket publish (e.g. background-only wake or while live loop
        //    is in backoff). Sends NO SUB so it never supersedes a live socket, and confirms
        //    server processing via Ping/Pong before closing cleanly.
        return await withBackgroundAssertion(name: "FindFamilyRelayPublish") {
            await Self.sendOneShotPublish(frame: frame, timeout: Self.operationTimeout)
        }
    }

    /// GETKEY over the live socket. Nil when there is no subscribed socket or no reply within
    /// the timeout. Concurrent lookups for the same `userId` coalesce onto one in-flight frame.
    func getKey(userId: Int64) async -> RelayKeyLookup.KeyResult? {
        guard let task, isSubscribed else { return nil }
        let token = UUID()
        let (stream, continuation) = AsyncStream<RelayKeyLookup.KeyResult?>.makeStream()
        let isFirstForTarget = pendingKeys[userId] == nil
        pendingKeys[userId, default: []].append((token, continuation))
        defer {
            if var list = pendingKeys[userId] {
                list.removeAll { $0.token == token }
                if list.isEmpty {
                    pendingKeys.removeValue(forKey: userId)
                } else {
                    pendingKeys[userId] = list
                }
            }
            continuation.finish()
        }
        if isFirstForTarget {
            let request = RelayKeyLookup.buildRequestFrame(userId: userId)
            guard (try? await task.send(.data(request))) != nil else { return nil }
        }
        let timeout = Self.keyTimeout
        return await withTaskGroup(of: RelayKeyLookup.KeyResult?.self) { group in
            group.addTask {
                for await result in stream { return result }
                return nil
            }
            group.addTask {
                try? await Task.sleep(nanoseconds: UInt64(timeout * 1_000_000_000))
                return nil
            }
            let first = await group.next() ?? nil
            group.cancelAll()
            return first
        }
    }

    // MARK: - One-shot WebSocket helpers (background wakes, zero HTTP)

    /// Opens a short-lived WebSocket without `SUB`, sends one `PUB` frame, confirms the server
    /// processed it via Ping/Pong (server processes client frames strictly FIFO), and closes
    /// cleanly within `timeout` seconds.
    private static func sendOneShotPublish(frame: Data, timeout: TimeInterval) async -> Bool {
        guard let url = Self.url, url.scheme == "wss" else { return false }
        let cfg = URLSessionConfiguration.ephemeral
        cfg.waitsForConnectivity = false
        cfg.timeoutIntervalForRequest = max(timeout, 10)
        cfg.tlsMinimumSupportedProtocolVersion = .TLSv12
        let ephemeralSession = URLSession(configuration: cfg)
        let wsTask = ephemeralSession.webSocketTask(with: url)
        wsTask.resume()

        // Keep URLSessionWebSocketTask's read pump active so control-frame Pongs arrive promptly.
        let readPump = Task {
            while !Task.isCancelled {
                guard (try? await wsTask.receive()) != nil else { break }
            }
        }
        defer {
            readPump.cancel()
            wsTask.cancel(with: .normalClosure, reason: nil)
            ephemeralSession.invalidateAndCancel()
        }

        return await withTaskGroup(of: Bool.self) { group in
            group.addTask {
                do {
                    try await wsTask.send(.data(frame))
                } catch {
                    return false
                }
                return await Self.ping(wsTask, timeout: timeout)
            }
            group.addTask {
                try? await Task.sleep(nanoseconds: UInt64(timeout * 1_000_000_000))
                if !Task.isCancelled {
                    wsTask.cancel(with: .goingAway, reason: nil)
                }
                return false
            }
            let first = await group.next() ?? false
            group.cancelAll()
            return first
        }
    }

    /// Opens a short-lived WebSocket, sends `SUB_RELIABLE` with our PQC bundle (registering it),
    /// drains any immediately queued `MSG_SEQ`/`MSG` frames (decrypting, persisting, and ACKing
    /// each one), confirms ACKs via Ping/Pong, and closes cleanly within `timeout` seconds.
    private func oneShotRegisterAndDrain(timeout: TimeInterval) async -> Bool {
        guard let url = Self.url, url.scheme == "wss" else { return false }
        let cfg = URLSessionConfiguration.ephemeral
        cfg.waitsForConnectivity = false
        cfg.timeoutIntervalForRequest = max(timeout, 10)
        cfg.tlsMinimumSupportedProtocolVersion = .TLSv12
        let ephemeralSession = URLSession(configuration: cfg)
        let wsTask = ephemeralSession.webSocketTask(with: url)
        wsTask.resume()
        defer {
            wsTask.cancel(with: .normalClosure, reason: nil)
            ephemeralSession.invalidateAndCancel()
        }

        let subFrame = Self.buildSubscribeFrame(
            reliable: true,
            userId: Networking.shared.userid,
            pqcPublicBundle: Networking.shared.pqcPublicBundle
        )

        let timeoutTask = Task {
            try? await Task.sleep(nanoseconds: UInt64(timeout * 1_000_000_000))
            if !Task.isCancelled {
                wsTask.cancel(with: .goingAway, reason: nil)
            }
        }
        defer { timeoutTask.cancel() }

        guard (try? await wsTask.send(.data(subFrame))) != nil else { return false }

        var gotSubAck = false
        var quietTask: Task<Void, Never>?
        let armQuietClose: (Bool) -> Void = { flushAcks in
            quietTask?.cancel()
            quietTask = Task<Void, Never> {
                _ = try? await Task.sleep(nanoseconds: 400_000_000)
                guard !Task.isCancelled else { return }
                if flushAcks {
                    _ = await Self.ping(wsTask, timeout: 1)
                }
                if !Task.isCancelled {
                    wsTask.cancel(with: .normalClosure, reason: nil)
                }
            }
        }
        defer { quietTask?.cancel() }

        while !Task.isCancelled {
            guard let message = try? await wsTask.receive() else { break }
            guard case .data(let frame) = message, let op = frame.first else { continue }
            switch op {
            case Self.opSubAck:
                if Self.parseSubAck(frame) != nil {
                    gotSubAck = true
                    armQuietClose(false)
                }
            case Self.opMsgSeq:
                if let msg = Self.parseMsgSeq(frame) {
                    quietTask?.cancel()
                    await deliver(msg.payload, isUwb: msg.isUwb)
                    try? await wsTask.send(.data(Self.buildAckFrame(seq: msg.seq)))
                    armQuietClose(true)
                }
            case Self.opMsg:
                if let msg = Self.parseMsg(frame) {
                    quietTask?.cancel()
                    await deliver(msg.payload, isUwb: msg.isUwb)
                    armQuietClose(false)
                }
            default:
                break
            }
        }

        return gotSubAck
    }

    /// Sends a WebSocket Ping and returns true iff Pong arrives within `timeout`.
    private static func ping(_ task: URLSessionWebSocketTask, timeout: TimeInterval) async -> Bool {
        let (stream, continuation) = AsyncStream<Bool>.makeStream()
        task.sendPing { error in
            continuation.yield(error == nil)
            continuation.finish()
        }
        return await withTaskGroup(of: Bool.self) { group in
            group.addTask {
                for await ok in stream { return ok }
                return false
            }
            group.addTask {
                try? await Task.sleep(nanoseconds: UInt64(timeout * 1_000_000_000))
                return false
            }
            let first = await group.next() ?? false
            group.cancelAll()
            continuation.finish()
            return first
        }
    }

    /// Holds a short UIKit background execution assertion while a one-shot background
    /// WebSocket operation runs so iOS doesn't suspend mid-handshake.
    private func withBackgroundAssertion<T>(
        name: String,
        operation: @escaping @MainActor () async -> T
    ) async -> T {
        guard UIApplication.shared.applicationState == .background else {
            return await operation()
        }
        var bgID: UIBackgroundTaskIdentifier = .invalid
        let endOnce: @MainActor () -> Void = {
            if bgID != .invalid {
                let id = bgID
                bgID = .invalid
                UIApplication.shared.endBackgroundTask(id)
            }
        }
        bgID = UIApplication.shared.beginBackgroundTask(withName: name) {
            Task { @MainActor in endOnce() }
        }
        defer { endOnce() }
        return await operation()
    }

    // MARK: - Byte helpers (big-endian)

    private static func appendU64(_ data: inout Data, _ value: UInt64) {
        withUnsafeBytes(of: value.bigEndian) { data.append(contentsOf: $0) }
    }

    private static func readU64(_ bytes: [UInt8], _ offset: Int) -> UInt64 {
        var value: UInt64 = 0
        for i in 0..<8 { value = (value << 8) | UInt64(bytes[offset + i]) }
        return value
    }

    private static func readU16(_ bytes: [UInt8], _ offset: Int) -> UInt16 {
        (UInt16(bytes[offset]) << 8) | UInt16(bytes[offset + 1])
    }
}

/// Recently processed relay payloads, by ciphertext hash, so a frame redelivered after a
/// lost ACK is not stored or notified twice. Exact: every PQC seal has a fresh ML-KEM
/// encapsulation and random IV, so equal bytes == same message.
/// Persisted so a kill between "stored" and "ACKed" does not duplicate on relaunch.
@MainActor
final class RelayDedup {
    static let shared = RelayDedup()

    private static let defaultsKey = "relaySeenPayloads_v1"
    private static let capacity = 512

    private var order: [String]
    private var seen: Set<String>
    private var inFlight: Set<String> = []

    private init() {
        order = UserDefaults.standard.stringArray(forKey: Self.defaultsKey) ?? []
        seen = Set(order)
    }

    static func digest(_ payload: Data) -> String {
        Data(Array(SHA256.hash(data: payload)).prefix(16)).base64EncodedString()
    }

    func contains(_ payload: Data) -> Bool {
        let d = Self.digest(payload)
        return seen.contains(d) || inFlight.contains(d)
    }

    /// Marks `payload` as in-flight if not already seen or in-flight. Returns its digest
    /// to pass to `finishProcessing(_:commit:)`, or nil if it is a duplicate.
    func beginProcessing(_ payload: Data) -> String? {
        let d = Self.digest(payload)
        guard !seen.contains(d), !inFlight.contains(d) else { return nil }
        inFlight.insert(d)
        return d
    }

    func finishProcessing(_ d: String, commit: Bool) {
        inFlight.remove(d)
        if commit { insertDigest(d) }
    }

    func insertDigest(_ d: String) {
        guard seen.insert(d).inserted else { return }
        order.append(d)
        if order.count > Self.capacity {
            let overflow = order.count - Self.capacity
            for old in order.prefix(overflow) { seen.remove(old) }
            order.removeFirst(overflow)
        }
        UserDefaults.standard.set(order, forKey: Self.defaultsKey)
    }

    func insert(_ payload: Data) {
        insertDigest(Self.digest(payload))
    }
}
