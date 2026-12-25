import Foundation
import NearbyInteraction
import OSLog
import FindFamilyLocationCore

private let inboundLog = Logger(subsystem: "cc.findfamily.ios.swift", category: "LocationInbound")

/// Inbound peer location and UWB envelope pipeline (mirrors Android `LocationInboundPipeline`).
///
/// Enforces:
/// - Unknown-sender discovery (`AWAITING_REQUEST` with `sendingEnabled: false`, never persisting
///   coordinates before acceptance).
/// - Source allowlist (`LIVE`, `SHUTDOWN`, `BATTERY_LOW`, `NETWORK_SIGHTING`; spec section 4).
/// - Pair-ID sender authentication (`PairAuth`: pin on first use, drop mismatch/missing).
/// - WGS84 bounds + 100 m accuracy gate (`FixPolicy.isAcceptableFix`).
/// - Receiver-clock future-skew clamping (`+5 min`; spec section 4).
/// - Per-sender monotonic high-water sequencing (`IngestSequencing.foldBatch`).
/// - Serialized place enrichment & notifications via `LocationEnricher`.
@MainActor
final class LocationInboundPipeline {
    static let shared = LocationInboundPipeline()

    private static let knownSources: Set<String> = [
        "LIVE", "SHUTDOWN", "BATTERY_LOW", "NETWORK_SIGHTING",
    ]

    private init() {}

    /// Authenticates, validates, clamps, sequences, persists, and enriches incoming peer fixes.
    func handleIncomingLocations(_ incoming: [LocationValue]) async {
        guard !incoming.isEmpty else { return }
        let myId = Networking.shared.userid
        let now = Date()
        let users = Database.shared.usersSubject.value
        let knownIds = Set(users.map(\.id) + [myId])
        let eligibleIds = Set(
            users.filter {
                $0.id != myId
                    && ($0.requestStatus == .mutualConnection || $0.requestStatus == .awaitingResponse)
            }.map(\.id)
        )

        // 1. Register unknown senders as AWAITING_REQUEST with sharing off.
        let newSenderIds = Set(incoming.map(\.userid)).subtracting(knownIds)
        for id in newSenderIds {
            let stranger = User(
                id: id,
                name: "Someone",
                photo: nil,
                locationName: WaypointMembershipPolicy.unknownLocation,
                sendingEnabled: false,
                requestStatus: .awaitingRequest,
                lastLocationChangeTime: now,
                encryptionKey: nil
            )
            Database.shared.upsertUser(stranger)
            NotificationsUtil.send(
                title: Strings.notifSharingRequestTitle,
                body: Strings.notifSharingRequestBody(Base26.encode(id)),
                category: "SHARING_REQUEST"
            )
        }

        // 2. Authenticate, validate source + WGS84/accuracy, and clamp future clock skew.
        var usersById = Dictionary(uniqueKeysWithValues: Database.shared.usersSubject.value.map { ($0.id, $0) })
        let validated: [LocationValue] = incoming.compactMap { raw in
            guard eligibleIds.contains(raw.userid) else { return nil }
            guard Self.knownSources.contains(raw.source) else {
                inboundLog.notice("Dropped fix with unrecognised source '\(raw.source)'")
                return nil
            }
            guard FixPolicy.isAcceptableFix(
                lat: raw.coord.lat,
                lon: raw.coord.lon,
                accuracyMeters: Double(raw.acc)
            ) else {
                inboundLog.debug("Dropped fix outside WGS84 or 100 m accuracy gate (acc=\(raw.acc))")
                return nil
            }
            if let sender = usersById[raw.userid] {
                switch PairAuth.checkInbound(expected: sender.inboundPairId, incoming: raw.pairId) {
                case .acceptPin:
                    if let pid = raw.pairId {
                        Database.shared.setInboundPairId(id: raw.userid, pairId: pid)
                        var updated = sender
                        updated.inboundPairId = pid
                        usersById[raw.userid] = updated
                    }
                case .acceptMatch, .acceptLegacy:
                    break
                case .dropMismatch, .dropMissing:
                    inboundLog.notice("Dropped unauthenticated fix failing PairAuth")
                    return nil
                }
            }
            var clamped = raw
            clamped.timestamp = FixPolicy.clampFutureTimestamp(clamped.timestamp, receiverNow: now)
            if let ra = clamped.reportedAt {
                clamped.reportedAt = FixPolicy.clampFutureTimestamp(ra, receiverNow: now)
            }
            return clamped
        }
        guard !validated.isEmpty else { return }

        // 3. Per-sender monotonic sequencing against stored latest fixes.
        let previousLatest = Database.shared.latestLocationsSubject.value
        let previousHighWater = previousLatest.mapValues { $0.fixStamp() }
        let accepted = IngestSequencing.foldBatch(
            items: validated,
            userId: { $0.userid },
            stamp: { $0.fixStamp() },
            previousHighWater: previousHighWater
        )
        guard !accepted.isEmpty else { return }

        // 4. Persist immediately and enrich asynchronously via serialized LocationEnricher.
        Database.shared.insertLocationValues(accepted)
        await LocationEnricher.shared.enrichBatch(
            selfId: myId,
            acceptedFixes: accepted,
            previousLatestByUser: previousLatest
        )
    }

    /// Routes decrypted UWB envelopes to `UwbInbox` (or declines unsupported requests).
    func handleIncomingUwb(_ envelopes: [UwbEnvelope]) {
        guard !envelopes.isEmpty else { return }
        let supportsUwb = NISession.deviceCapabilities.supportsPreciseDistanceMeasurement
        let myId = Networking.shared.userid
        for env in envelopes {
            let senderId = Int64(bitPattern: env.sender)
            guard senderId != myId else { continue }
            if env.kind == UwbEnvelopeKind.request && !supportsUwb {
                let decline = UwbEnvelope(
                    sessionId: env.sessionId,
                    sender: UInt64(bitPattern: myId),
                    senderPlatform: Networking.platformTag,
                    kind: UwbEnvelopeKind.cancel,
                    payload: nil,
                    reason: UwbCancelReason.unsupported
                )
                Task { _ = await Networking.shared.publishUwbMessage(decline, to: senderId) }
                continue
            }
            UwbInbox.shared.emit(env)
            if env.kind == UwbEnvelopeKind.request {
                let senderName = Database.shared.user(id: senderId)?.name ?? "Someone"
                NotificationsUtil.send(
                    title: "Precision Finding request",
                    body: "\(senderName) wants to find you with Precision Finding. Tap to begin.",
                    category: "UWB_REQUEST"
                )
            }
        }
    }
}
