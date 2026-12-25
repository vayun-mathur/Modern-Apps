import Foundation
import Combine
import SQLite3
import OSLog

private let dbLog = Logger(subsystem: "cc.findfamily.ios.swift", category: "Database")

/// Lightweight SQLite wrapper providing CRUD + Combine publishers for each entity.
/// All access is serialized through a single dispatch queue to keep things simple and safe.
final class Database {
    static let shared = Database()

    private let queue = DispatchQueue(label: "cc.findfamily.db", qos: .userInitiated)
    private var db: OpaquePointer?

    // Publishers for live data. Each subject re-emits when the underlying table changes.
    let usersSubject = CurrentValueSubject<[User], Never>([])
    let waypointsSubject = CurrentValueSubject<[Waypoint], Never>([])
    let temporaryLinksSubject = CurrentValueSubject<[TemporaryLink], Never>([])
    let locationValuesSubject = CurrentValueSubject<[LocationValue], Never>([])
    let latestLocationsSubject = CurrentValueSubject<[Int64: LocationValue], Never>([:])
    let noShowAlertsSubject = CurrentValueSubject<[NoShowAlert], Never>([])

    private init() {
        open()
        migrate()
        // Populate subjects synchronously before Database.shared returns so cold-start
        // callers (like ensureMeUserExists) never see empty subjects and clobber saved rows.
        loadAllLocked()
    }

    deinit {
        if let db {
            sqlite3_close(db)
        }
    }

    // MARK: - Open / migrate

    private var dbURL: URL {
        do {
            let dir = try FileManager.default.url(
                for: .applicationSupportDirectory, in: .userDomainMask,
                appropriateFor: nil, create: true
            )
            return dir.appendingPathComponent("findfamily.sqlite")
        } catch {
            dbLog.error("Application Support unavailable; falling back to temp dir: \(error.localizedDescription)")
            return FileManager.default.temporaryDirectory.appendingPathComponent("findfamily.sqlite")
        }
    }

    private func open() {
        let url = dbURL
        let flags = SQLITE_OPEN_CREATE | SQLITE_OPEN_READWRITE | SQLITE_OPEN_FULLMUTEX
        if sqlite3_open_v2(url.path, &db, flags, nil) != SQLITE_OK {
            dbLog.fault("Could not open SQLite on disk; falling back to in-memory database")
            if let db {
                sqlite3_close(db)
                self.db = nil
            }
            if sqlite3_open_v2(":memory:", &db, flags, nil) != SQLITE_OK {
                dbLog.fault("Could not open fallback in-memory SQLite database")
                return
            }
        } else {
            try? FileManager.default.setAttributes(
                [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication],
                ofItemAtPath: url.path
            )
        }
        exec("PRAGMA foreign_keys = ON;")
        exec("PRAGMA journal_mode = WAL;")
        exec("PRAGMA busy_timeout = 5000;")
    }

    private func migrate() {
        exec("""
        CREATE TABLE IF NOT EXISTS users (
            id INTEGER PRIMARY KEY NOT NULL,
            name TEXT NOT NULL,
            photo TEXT,
            locationName TEXT NOT NULL,
            sendingEnabled INTEGER NOT NULL,
            requestStatus TEXT NOT NULL,
            lastLocationChangeTime INTEGER NOT NULL,
            encryptionKey TEXT
        );
        """)
        // Idempotent add-column migration. SQLite has no `ADD COLUMN IF NOT EXISTS`;
        // we check the schema first so the migration is silent on subsequent launches.
        if !columnExists(table: "users", column: "platform") {
            exec("ALTER TABLE users ADD COLUMN platform TEXT;")
        }
        if !columnExists(table: "users", column: "pqcEncryptionKey") {
            // PQC bundle cache (base64 of [4B kemLen][kemPubDer][dsaPubDer]) — same format as Office.
            exec("ALTER TABLE users ADD COLUMN pqcEncryptionKey TEXT;")
        }
        if !columnExists(table: "users", column: "lastWaypointId") {
            // Waypoint enter/exit hysteresis state (nullable). Additive migration only.
            exec("ALTER TABLE users ADD COLUMN lastWaypointId INTEGER;")
        }
        if !columnExists(table: "users", column: "sharingAutoToggleAt") {
            // Auto-toggle deadline in epoch seconds (nullable = "Never"). Additive migration only.
            exec("ALTER TABLE users ADD COLUMN sharingAutoToggleAt INTEGER;")
        }
        if !columnExists(table: "users", column: "sharingAutoToggleWaypointId") {
            exec("ALTER TABLE users ADD COLUMN sharingAutoToggleWaypointId INTEGER;")
        }
        if !columnExists(table: "users", column: "inboundPairId") {
            exec("ALTER TABLE users ADD COLUMN inboundPairId TEXT;")
        }
        if !columnExists(table: "users", column: "outboundPairId") {
            exec("ALTER TABLE users ADD COLUMN outboundPairId TEXT;")
        }
        exec("""
        CREATE TABLE IF NOT EXISTS noShowAlerts (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            watchedUserId INTEGER NOT NULL,
            waypointId INTEGER,
            expectedAt INTEGER NOT NULL,
            graceSeconds REAL NOT NULL,
            fired INTEGER NOT NULL DEFAULT 0,
            oneShot INTEGER NOT NULL DEFAULT 1
        );
        """)
        if !columnExists(table: "locationValues", column: "source") {
            exec("ALTER TABLE locationValues ADD COLUMN source TEXT NOT NULL DEFAULT 'LIVE';")
        }
        if !columnExists(table: "locationValues", column: "reportedAt") {
            exec("ALTER TABLE locationValues ADD COLUMN reportedAt INTEGER;")
        }
        exec("""
        CREATE TABLE IF NOT EXISTS waypoints (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            name TEXT NOT NULL,
            range REAL NOT NULL,
            lat REAL NOT NULL,
            lon REAL NOT NULL
        );
        """)
        exec("""
        CREATE TABLE IF NOT EXISTS locationValues (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            userid INTEGER NOT NULL,
            lat REAL NOT NULL,
            lon REAL NOT NULL,
            speed REAL NOT NULL,
            acc REAL NOT NULL,
            timestamp INTEGER NOT NULL,
            battery REAL NOT NULL
        );
        """)
        exec("CREATE INDEX IF NOT EXISTS index_LocationValue_timestamp ON locationValues (timestamp);")
        exec("CREATE INDEX IF NOT EXISTS index_LocationValue_userid_timestamp ON locationValues (userid, timestamp);")
        exec("""
        CREATE TABLE IF NOT EXISTS temporaryLinks (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            name TEXT NOT NULL,
            key TEXT NOT NULL,
            publicKey TEXT NOT NULL,
            deleteAt INTEGER NOT NULL
        );
        """)
        if !columnExists(table: "temporaryLinks", column: "pqcPublicKey") {
            exec("ALTER TABLE temporaryLinks ADD COLUMN pqcPublicKey TEXT;")
        }
        if !columnExists(table: "temporaryLinks", column: "pqcKey") {
            exec("ALTER TABLE temporaryLinks ADD COLUMN pqcKey TEXT;")
        }
        if !columnExists(table: "temporaryLinks", column: "pqcSeed") {
            exec("ALTER TABLE temporaryLinks ADD COLUMN pqcSeed TEXT;")
        }
    }

    // MARK: - Reload helpers

    func reloadAll() {
        queue.async { [weak self] in
            self?.loadAllLocked()
        }
    }

    private func loadAllLocked() {
        usersSubject.send(loadUsers())
        waypointsSubject.send(loadWaypoints())
        temporaryLinksSubject.send(loadTemporaryLinks())
        noShowAlertsSubject.send(loadNoShowAlerts())
        let locs = loadLocationValues()
        locationValuesSubject.send(locs)
        latestLocationsSubject.send(Self.computeLatest(locs))
    }

    private func reloadLocations() {
        let locs = loadLocationValues()
        locationValuesSubject.send(locs)
        latestLocationsSubject.send(Self.computeLatest(locs))
    }

    private static func computeLatest(_ locs: [LocationValue]) -> [Int64: LocationValue] {
        var out: [Int64: LocationValue] = [:]
        for l in locs {
            if let cur = out[l.userid] {
                let lKey = (l.reportedAt ?? l.timestamp, l.timestamp)
                let cKey = (cur.reportedAt ?? cur.timestamp, cur.timestamp)
                if lKey >= cKey { out[l.userid] = l }
            } else {
                out[l.userid] = l
            }
        }
        return out
    }

    // MARK: - Users

    func upsertUser(_ u: User) {
        queue.sync {
            upsertUserLocked(u)
            usersSubject.send(loadUsers())
        }
    }

    private func upsertUserLocked(_ u: User) {
        let sql = """
        INSERT OR REPLACE INTO users (id, name, photo, locationName, sendingEnabled, requestStatus, lastLocationChangeTime, encryptionKey, platform, pqcEncryptionKey, lastWaypointId, sharingAutoToggleAt, sharingAutoToggleWaypointId, inboundPairId, outboundPairId)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
        """
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return }
        defer { sqlite3_finalize(stmt) }
        sqlite3_bind_int64(stmt, 1, u.id)
        bindText(stmt, 2, u.name)
        bindOptionalText(stmt, 3, u.photo)
        bindText(stmt, 4, u.locationName)
        sqlite3_bind_int(stmt, 5, u.sendingEnabled ? 1 : 0)
        bindText(stmt, 6, u.requestStatus.rawValue)
        sqlite3_bind_int64(stmt, 7, Int64(u.lastLocationChangeTime.timeIntervalSince1970))
        bindOptionalText(stmt, 8, u.encryptionKey)
        bindOptionalText(stmt, 9, u.platform)
        bindOptionalText(stmt, 10, u.pqcEncryptionKey)
        bindOptionalInt64(stmt, 11, u.lastWaypointId)
        bindOptionalInt64(stmt, 12, u.sharingAutoToggleAt.map { Int64($0.timeIntervalSince1970) })
        bindOptionalInt64(stmt, 13, u.sharingAutoToggleWaypointId)
        bindOptionalText(stmt, 14, u.inboundPairId)
        bindOptionalText(stmt, 15, u.outboundPairId)
        sqlite3_step(stmt)
    }

    /// Atomically update a contact's label/photo without clobbering concurrent sharing or location columns.
    func updateContact(id: Int64, name: String, photo: String?) {
        queue.sync {
            let sql = "UPDATE users SET name = ?, photo = ? WHERE id = ?;"
            var stmt: OpaquePointer?
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return }
            defer { sqlite3_finalize(stmt) }
            bindText(stmt, 1, name)
            bindOptionalText(stmt, 2, photo)
            sqlite3_bind_int64(stmt, 3, id)
            sqlite3_step(stmt)
            usersSubject.send(loadUsers())
        }
    }

    // MARK: - Atomic partial updates
    //
    // These mirror Android's UserDao partial-update queries. Whole-row `upsertUser`
    // from a stale snapshot would clobber columns another path just wrote
    // (e.g. `sharingAutoToggleAt` / `sendingEnabled`), so hot paths use these instead.

    /// Atomically update location display metadata without touching sharing/toggle columns.
    func updateLocationMeta(id: Int64, locationName: String, lastWaypointId: Int64?, lastLocationChangeTime: Date) {
        queue.sync {
            let sql = "UPDATE users SET locationName = ?, lastWaypointId = ?, lastLocationChangeTime = ? WHERE id = ?;"
            var stmt: OpaquePointer?
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return }
            defer { sqlite3_finalize(stmt) }
            bindText(stmt, 1, locationName)
            bindOptionalInt64(stmt, 2, lastWaypointId)
            sqlite3_bind_int64(stmt, 3, Int64(lastLocationChangeTime.timeIntervalSince1970))
            sqlite3_bind_int64(stmt, 4, id)
            sqlite3_step(stmt)
            usersSubject.send(loadUsers())
        }
    }

    /// Atomically set the learned peer platform tag.
    func setPlatform(id: Int64, platform: String) {
        queue.sync {
            let sql = "UPDATE users SET platform = ? WHERE id = ?;"
            var stmt: OpaquePointer?
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return }
            defer { sqlite3_finalize(stmt) }
            bindText(stmt, 1, platform)
            sqlite3_bind_int64(stmt, 2, id)
            sqlite3_step(stmt)
            usersSubject.send(loadUsers())
        }
    }

    /// Atomically cache a peer's RSA public key (base64 PEM).
    func setEncryptionKey(id: Int64, encryptionKey: String) {
        queue.sync {
            let sql = "UPDATE users SET encryptionKey = ? WHERE id = ?;"
            var stmt: OpaquePointer?
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return }
            defer { sqlite3_finalize(stmt) }
            bindText(stmt, 1, encryptionKey)
            sqlite3_bind_int64(stmt, 2, id)
            sqlite3_step(stmt)
            usersSubject.send(loadUsers())
        }
    }

    /// Atomically cache a peer's PQC public bundle (base64).
    func setPqcEncryptionKey(id: Int64, pqcEncryptionKey: String) {
        queue.sync {
            let sql = "UPDATE users SET pqcEncryptionKey = ? WHERE id = ?;"
            var stmt: OpaquePointer?
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return }
            defer { sqlite3_finalize(stmt) }
            bindText(stmt, 1, pqcEncryptionKey)
            sqlite3_bind_int64(stmt, 2, id)
            sqlite3_step(stmt)
            usersSubject.send(loadUsers())
        }
    }

    /// Atomically set only the auto-toggle deadline (nil = "Never"). Avoids clobbering other columns.
    func setSharingAutoToggleAt(id: Int64, at: Date?) {
        queue.sync {
            let sql = "UPDATE users SET sharingAutoToggleAt = ? WHERE id = ?;"
            var stmt: OpaquePointer?
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return }
            defer { sqlite3_finalize(stmt) }
            bindOptionalInt64(stmt, 1, at.map { Int64($0.timeIntervalSince1970) })
            sqlite3_bind_int64(stmt, 2, id)
            sqlite3_step(stmt)
            usersSubject.send(loadUsers())
        }
    }

    /// Atomically set sharing enabled AND clear any pending auto-toggle (manual toggle path).
    func setSendingEnabledAndClearToggle(id: Int64, enabled: Bool) {
        queue.sync {
            let sql = "UPDATE users SET sendingEnabled = ?, sharingAutoToggleAt = NULL WHERE id = ?;"
            var stmt: OpaquePointer?
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return }
            defer { sqlite3_finalize(stmt) }
            sqlite3_bind_int(stmt, 1, enabled ? 1 : 0)
            sqlite3_bind_int64(stmt, 2, id)
            sqlite3_step(stmt)
            usersSubject.send(loadUsers())
        }
    }

    /// Atomically flip sharing for every row whose timer is due, clearing the timer.
    /// The WHERE clause guards against TOCTOU races: if the user manually cleared (NULL)
    /// or rescheduled to the future, the row no longer matches. Returns rows flipped.
    @discardableResult
    func applyDueAutoToggles(now: Date) -> Int {
        queue.sync {
            let nowEpoch = Int64(now.timeIntervalSince1970)
            let sql = "UPDATE users SET sendingEnabled = CASE WHEN sendingEnabled THEN 0 ELSE 1 END, sharingAutoToggleAt = NULL WHERE sharingAutoToggleAt IS NOT NULL AND sharingAutoToggleAt <= ?;"
            var stmt: OpaquePointer?
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return 0 }
            defer { sqlite3_finalize(stmt) }
            sqlite3_bind_int64(stmt, 1, nowEpoch)
            sqlite3_step(stmt)
            let changed = Int(sqlite3_changes(db))
            if changed > 0 {
                usersSubject.send(loadUsers())
            }
            return changed
        }
    }

    /// Atomically pin the inbound pair ID (trust-on-first-use).
    func setInboundPairId(id: Int64, pairId: String) {
        queue.sync {
            let sql = "UPDATE users SET inboundPairId = ? WHERE id = ?;"
            var stmt: OpaquePointer?
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return }
            defer { sqlite3_finalize(stmt) }
            bindText(stmt, 1, pairId); sqlite3_bind_int64(stmt, 2, id); sqlite3_step(stmt)
            usersSubject.send(loadUsers())
        }
    }

    /// Arrival toggle: waypoint id (nil clears) without clobbering other columns.
    func setSharingAutoToggleWaypointId(id: Int64, waypointId: Int64?) {
        queue.sync {
            let sql = "UPDATE users SET sharingAutoToggleWaypointId = ? WHERE id = ?;"
            var stmt: OpaquePointer?
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return }
            defer { sqlite3_finalize(stmt) }
            bindOptionalInt64(stmt, 1, waypointId); sqlite3_bind_int64(stmt, 2, id); sqlite3_step(stmt)
            usersSubject.send(loadUsers())
        }
    }

    /// Atomically flips `sendingEnabled` (and clears both toggle columns) for every peer
    /// whose armed arrival waypoint is in `insideWaypointIds`. Mirrors Android's atomic
    /// `applyDueArrivalToggles` DAO query.
    @discardableResult
    func applyDueArrivalToggles(insideWaypointIds: [Int64], selfId: Int64) -> Int {
        guard !insideWaypointIds.isEmpty else { return 0 }
        return queue.sync {
            let placeholders = insideWaypointIds.map { _ in "?" }.joined(separator: ",")
            let sql = """
            UPDATE users
            SET sendingEnabled = CASE WHEN sendingEnabled THEN 0 ELSE 1 END,
                sharingAutoToggleAt = NULL,
                sharingAutoToggleWaypointId = NULL
            WHERE id != ? AND sharingAutoToggleWaypointId IN (\(placeholders));
            """
            var stmt: OpaquePointer?
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return 0 }
            defer { sqlite3_finalize(stmt) }
            sqlite3_bind_int64(stmt, 1, selfId)
            for (idx, wpId) in insideWaypointIds.enumerated() {
                sqlite3_bind_int64(stmt, Int32(idx + 2), wpId)
            }
            sqlite3_step(stmt)
            let changed = Int(sqlite3_changes(db))
            if changed > 0 {
                usersSubject.send(loadUsers())
            }
            return changed
        }
    }

    // MARK: - NoShowAlerts

    @discardableResult
    func upsertNoShowAlert(_ a: NoShowAlert) -> NoShowAlert {
        var result = a
        queue.sync {
            if a.id == 0 {
                let sql = "INSERT INTO noShowAlerts (watchedUserId, waypointId, expectedAt, graceSeconds, fired, oneShot) VALUES (?, ?, ?, ?, ?, ?);"
                var stmt: OpaquePointer?
                guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return }
                defer { sqlite3_finalize(stmt) }
                sqlite3_bind_int64(stmt, 1, a.watchedUserId); bindOptionalInt64(stmt, 2, a.waypointId)
                sqlite3_bind_int64(stmt, 3, Int64(a.expectedAt.timeIntervalSince1970))
                sqlite3_bind_double(stmt, 4, a.graceSeconds)
                sqlite3_bind_int(stmt, 5, a.fired ? 1 : 0); sqlite3_bind_int(stmt, 6, a.oneShot ? 1 : 0)
                if sqlite3_step(stmt) == SQLITE_DONE { result.id = sqlite3_last_insert_rowid(db) }
            } else {
                let sql = "UPDATE noShowAlerts SET fired = ? WHERE id = ?;"
                var stmt: OpaquePointer?
                guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return }
                defer { sqlite3_finalize(stmt) }
                sqlite3_bind_int(stmt, 1, a.fired ? 1 : 0); sqlite3_bind_int64(stmt, 2, a.id); sqlite3_step(stmt)
            }
            noShowAlertsSubject.send(loadNoShowAlerts())
        }
        return result
    }

    func deleteNoShowAlert(id: Int64) {
        queue.sync {
            _ = execInt64("DELETE FROM noShowAlerts WHERE id = ?;", value: id)
            noShowAlertsSubject.send(loadNoShowAlerts())
        }
    }

    private func loadNoShowAlerts() -> [NoShowAlert] {
        var out: [NoShowAlert] = []
        let sql = "SELECT id, watchedUserId, waypointId, expectedAt, graceSeconds, fired, oneShot FROM noShowAlerts;"
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return out }
        defer { sqlite3_finalize(stmt) }
        while sqlite3_step(stmt) == SQLITE_ROW {
            out.append(NoShowAlert(
                id: sqlite3_column_int64(stmt, 0), watchedUserId: sqlite3_column_int64(stmt, 1),
                waypointId: optInt64(stmt, 2),
                expectedAt: Date(timeIntervalSince1970: TimeInterval(sqlite3_column_int64(stmt, 3))),
                graceSeconds: sqlite3_column_double(stmt, 4),
                fired: sqlite3_column_int(stmt, 5) != 0, oneShot: sqlite3_column_int(stmt, 6) != 0
            ))
        }
        return out
    }

    func deleteUser(_ u: User) {
        queue.sync {
            exec("BEGIN IMMEDIATE;")
            let ok1 = execInt64("DELETE FROM users WHERE id = ?;", value: u.id)
            let ok2 = execInt64("DELETE FROM locationValues WHERE userid = ?;", value: u.id)
            exec((ok1 && ok2) ? "COMMIT;" : "ROLLBACK;")
            usersSubject.send(loadUsers())
            reloadLocations()
        }
    }

    private func loadUsers() -> [User] {
        var out: [User] = []
        // pqcEncryptionKey/lastWaypointId/sharingAutoToggleAt columns added via idempotent
        // migrations; SELECT explicitly to handle older dbs (see rc-fallback below).
        let sql = "SELECT id, name, photo, locationName, sendingEnabled, requestStatus, lastLocationChangeTime, encryptionKey, platform, pqcEncryptionKey, lastWaypointId, sharingAutoToggleAt, sharingAutoToggleWaypointId, inboundPairId, outboundPairId FROM users;"
        var stmt: OpaquePointer?
        let rc = sqlite3_prepare_v2(db, sql, -1, &stmt, nil)
        if rc != SQLITE_OK {
            // Fallback: older schema without the newer columns (should be migrated, but be safe during dev).
            sqlite3_finalize(stmt)
            stmt = nil
            let sql2 = "SELECT id, name, photo, locationName, sendingEnabled, requestStatus, lastLocationChangeTime, encryptionKey, platform FROM users;"
            guard sqlite3_prepare_v2(db, sql2, -1, &stmt, nil) == SQLITE_OK else { return out }
            defer { sqlite3_finalize(stmt) }
            while sqlite3_step(stmt) == SQLITE_ROW {
                out.append(User(
                    id: sqlite3_column_int64(stmt, 0),
                    name: text(stmt, 1) ?? "",
                    photo: text(stmt, 2),
                    locationName: text(stmt, 3) ?? "",
                    sendingEnabled: sqlite3_column_int(stmt, 4) != 0,
                    requestStatus: RequestStatus(rawValue: text(stmt, 5) ?? "MUTUAL_CONNECTION") ?? .mutualConnection,
                    lastLocationChangeTime: Date(timeIntervalSince1970: TimeInterval(sqlite3_column_int64(stmt, 6))),
                    encryptionKey: text(stmt, 7),
                    platform: text(stmt, 8),
                    pqcEncryptionKey: nil,
                    lastWaypointId: nil,
                    sharingAutoToggleAt: nil
                ))
            }
            return out
        }
        defer { sqlite3_finalize(stmt) }
        while sqlite3_step(stmt) == SQLITE_ROW {
            out.append(User(
                id: sqlite3_column_int64(stmt, 0),
                name: text(stmt, 1) ?? "",
                photo: text(stmt, 2),
                locationName: text(stmt, 3) ?? "",
                sendingEnabled: sqlite3_column_int(stmt, 4) != 0,
                requestStatus: RequestStatus(rawValue: text(stmt, 5) ?? "MUTUAL_CONNECTION") ?? .mutualConnection,
                lastLocationChangeTime: Date(timeIntervalSince1970: TimeInterval(sqlite3_column_int64(stmt, 6))),
                encryptionKey: text(stmt, 7),
                platform: text(stmt, 8),
                pqcEncryptionKey: text(stmt, 9),
                lastWaypointId: optInt64(stmt, 10),
                sharingAutoToggleAt: optInt64(stmt, 11).map { Date(timeIntervalSince1970: TimeInterval($0)) },
                sharingAutoToggleWaypointId: optInt64(stmt, 12),
                inboundPairId: text(stmt, 13),
                outboundPairId: text(stmt, 14)
            ))
        }
        return out
    }

    func user(id: Int64) -> User? {
        usersSubject.value.first { $0.id == id }
    }

    // MARK: - Waypoints

    func upsertWaypoint(_ w: Waypoint) -> Waypoint {
        var result = w
        queue.sync {
            result = upsertWaypointLocked(w)
            waypointsSubject.send(loadWaypoints())
        }
        return result
    }

    private func upsertWaypointLocked(_ w: Waypoint) -> Waypoint {
        var result = w
        if w.id == 0 {
            let sql = "INSERT INTO waypoints (name, range, lat, lon) VALUES (?, ?, ?, ?);"
            var stmt: OpaquePointer?
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return result }
            defer { sqlite3_finalize(stmt) }
            bindText(stmt, 1, w.name)
            sqlite3_bind_double(stmt, 2, w.range)
            sqlite3_bind_double(stmt, 3, w.coord.lat)
            sqlite3_bind_double(stmt, 4, w.coord.lon)
            if sqlite3_step(stmt) == SQLITE_DONE {
                result.id = sqlite3_last_insert_rowid(db)
            }
        } else {
            let sql = "INSERT OR REPLACE INTO waypoints (id, name, range, lat, lon) VALUES (?, ?, ?, ?, ?);"
            var stmt: OpaquePointer?
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return result }
            defer { sqlite3_finalize(stmt) }
            sqlite3_bind_int64(stmt, 1, w.id)
            bindText(stmt, 2, w.name)
            sqlite3_bind_double(stmt, 3, w.range)
            sqlite3_bind_double(stmt, 4, w.coord.lat)
            sqlite3_bind_double(stmt, 5, w.coord.lon)
            sqlite3_step(stmt)
        }
        return result
    }

    func deleteWaypoint(_ w: Waypoint) {
        queue.sync {
            _ = execInt64("DELETE FROM waypoints WHERE id = ?;", value: w.id)
            waypointsSubject.send(loadWaypoints())
        }
    }

    private func loadWaypoints() -> [Waypoint] {
        var out: [Waypoint] = []
        let sql = "SELECT id, name, range, lat, lon FROM waypoints;"
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return out }
        defer { sqlite3_finalize(stmt) }
        while sqlite3_step(stmt) == SQLITE_ROW {
            out.append(Waypoint(
                id: sqlite3_column_int64(stmt, 0),
                name: text(stmt, 1) ?? "",
                range: sqlite3_column_double(stmt, 2),
                coord: Coord(lat: sqlite3_column_double(stmt, 3), lon: sqlite3_column_double(stmt, 4))
            ))
        }
        return out
    }

    // MARK: - LocationValues

    func insertLocationValue(_ l: LocationValue) {
        queue.sync {
            insertLocationValueLocked(l)
            reloadLocations()
        }
    }

    func insertLocationValues(_ list: [LocationValue]) {
        guard !list.isEmpty else { return }
        queue.sync {
            exec("BEGIN IMMEDIATE;")
            for l in list {
                insertLocationValueLocked(l)
            }
            exec("COMMIT;")
            reloadLocations()
        }
    }

    private func insertLocationValueLocked(_ l: LocationValue) {
        let sql = "INSERT INTO locationValues (userid, lat, lon, speed, acc, timestamp, battery, source, reportedAt) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?);"
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return }
        defer { sqlite3_finalize(stmt) }
        sqlite3_bind_int64(stmt, 1, l.userid)
        sqlite3_bind_double(stmt, 2, l.coord.lat)
        sqlite3_bind_double(stmt, 3, l.coord.lon)
        sqlite3_bind_double(stmt, 4, Double(l.speed))
        sqlite3_bind_double(stmt, 5, Double(l.acc))
        sqlite3_bind_int64(stmt, 6, Int64(l.timestamp.timeIntervalSince1970))
        sqlite3_bind_double(stmt, 7, Double(l.battery))
        bindText(stmt, 8, l.source)
        bindOptionalInt64(stmt, 9, l.reportedAt.map { Int64($0.timeIntervalSince1970) })
        sqlite3_step(stmt)
    }

    func deleteLocationValuesOlderThan(_ cutoff: Date) {
        queue.sync {
            _ = execInt64("DELETE FROM locationValues WHERE timestamp < ?;", value: Int64(cutoff.timeIntervalSince1970))
            reloadLocations()
        }
    }

    func locationsFor(userid: Int64) -> [LocationValue] {
        locationValuesSubject.value.filter { $0.userid == userid }
    }

    private func loadLocationValues() -> [LocationValue] {
        var out: [LocationValue] = []
        let sql = "SELECT id, userid, lat, lon, speed, acc, timestamp, battery, source, reportedAt FROM locationValues;"
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return out }
        defer { sqlite3_finalize(stmt) }
        while sqlite3_step(stmt) == SQLITE_ROW {
            out.append(LocationValue(
                id: sqlite3_column_int64(stmt, 0),
                userid: sqlite3_column_int64(stmt, 1),
                coord: Coord(lat: sqlite3_column_double(stmt, 2), lon: sqlite3_column_double(stmt, 3)),
                speed: Float(sqlite3_column_double(stmt, 4)),
                acc: Float(sqlite3_column_double(stmt, 5)),
                timestamp: Date(timeIntervalSince1970: TimeInterval(sqlite3_column_int64(stmt, 6))),
                battery: Float(sqlite3_column_double(stmt, 7)),
                source: text(stmt, 8) ?? "LIVE",
                reportedAt: optInt64(stmt, 9).map { Date(timeIntervalSince1970: TimeInterval($0)) },
                pairId: nil
            ))
        }
        return out
    }

    // MARK: - Temporary links

    func upsertTemporaryLink(_ link: TemporaryLink) -> TemporaryLink {
        var result = link
        queue.sync {
            result = upsertTemporaryLinkLocked(link)
            temporaryLinksSubject.send(loadTemporaryLinks())
        }
        return result
    }

    private func upsertTemporaryLinkLocked(_ link: TemporaryLink) -> TemporaryLink {
        var result = link
        if link.id == 0 {
            let sql = "INSERT INTO temporaryLinks (name, key, publicKey, deleteAt, pqcPublicKey, pqcKey, pqcSeed) VALUES (?, ?, ?, ?, ?, ?, ?);"
            var stmt: OpaquePointer?
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return result }
            defer { sqlite3_finalize(stmt) }
            bindText(stmt, 1, link.name)
            bindText(stmt, 2, link.key)
            bindText(stmt, 3, link.publicKey)
            sqlite3_bind_int64(stmt, 4, Int64(link.deleteAt.timeIntervalSince1970))
            bindOptionalText(stmt, 5, link.pqcPublicKey)
            bindOptionalText(stmt, 6, link.pqcKey)
            bindOptionalText(stmt, 7, link.pqcSeed)
            if sqlite3_step(stmt) == SQLITE_DONE {
                result.id = sqlite3_last_insert_rowid(db)
            }
        } else {
            let sql = "INSERT OR REPLACE INTO temporaryLinks (id, name, key, publicKey, deleteAt, pqcPublicKey, pqcKey, pqcSeed) VALUES (?, ?, ?, ?, ?, ?, ?, ?);"
            var stmt: OpaquePointer?
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return result }
            defer { sqlite3_finalize(stmt) }
            sqlite3_bind_int64(stmt, 1, link.id)
            bindText(stmt, 2, link.name)
            bindText(stmt, 3, link.key)
            bindText(stmt, 4, link.publicKey)
            sqlite3_bind_int64(stmt, 5, Int64(link.deleteAt.timeIntervalSince1970))
            bindOptionalText(stmt, 6, link.pqcPublicKey)
            bindOptionalText(stmt, 7, link.pqcKey)
            bindOptionalText(stmt, 8, link.pqcSeed)
            sqlite3_step(stmt)
        }
        return result
    }

    /// Bulk-imports a backup snapshot in a single transaction with one reload at the end
    /// (avoiding O(N^2) per-row table reloads on large location histories).
    func importSnapshot(
        users: [User],
        waypoints: [Waypoint],
        locationValues: [LocationValue],
        temporaryLinks: [TemporaryLink]
    ) {
        queue.async { [weak self] in
            guard let self else { return }
            self.exec("BEGIN IMMEDIATE;")
            for u in users { self.upsertUserLocked(u) }
            for w in waypoints { _ = self.upsertWaypointLocked(w) }
            for l in locationValues { self.insertLocationValueLocked(l) }
            for t in temporaryLinks { _ = self.upsertTemporaryLinkLocked(t) }
            self.exec("COMMIT;")
            self.loadAllLocked()
        }
    }

    func deleteTemporaryLink(_ link: TemporaryLink) {
        queue.sync {
            _ = execInt64("DELETE FROM temporaryLinks WHERE id = ?;", value: link.id)
            temporaryLinksSubject.send(loadTemporaryLinks())
        }
    }

    private func loadTemporaryLinks() -> [TemporaryLink] {
        var out: [TemporaryLink] = []
        // Try new schema first; fallback to old if column missing.
        let sql = "SELECT id, name, key, publicKey, deleteAt, pqcPublicKey, pqcKey, pqcSeed FROM temporaryLinks;"
        var stmt: OpaquePointer?
        let rc = sqlite3_prepare_v2(db, sql, -1, &stmt, nil)
        if rc != SQLITE_OK {
            sqlite3_finalize(stmt)
            stmt = nil
            let sql2 = "SELECT id, name, key, publicKey, deleteAt FROM temporaryLinks;"
            guard sqlite3_prepare_v2(db, sql2, -1, &stmt, nil) == SQLITE_OK else { return out }
            defer { sqlite3_finalize(stmt) }
            while sqlite3_step(stmt) == SQLITE_ROW {
                out.append(TemporaryLink(
                    id: sqlite3_column_int64(stmt, 0),
                    name: text(stmt, 1) ?? "",
                    key: text(stmt, 2) ?? "",
                    publicKey: text(stmt, 3) ?? "",
                    deleteAt: Date(timeIntervalSince1970: TimeInterval(sqlite3_column_int64(stmt, 4))),
                    pqcPublicKey: nil,
                    pqcKey: nil,
                    pqcSeed: nil
                ))
            }
            return out
        }
        defer { sqlite3_finalize(stmt) }
        while sqlite3_step(stmt) == SQLITE_ROW {
            out.append(TemporaryLink(
                id: sqlite3_column_int64(stmt, 0),
                name: text(stmt, 1) ?? "",
                key: text(stmt, 2) ?? "",
                publicKey: text(stmt, 3) ?? "",
                deleteAt: Date(timeIntervalSince1970: TimeInterval(sqlite3_column_int64(stmt, 4))),
                pqcPublicKey: text(stmt, 5),
                pqcKey: text(stmt, 6),
                pqcSeed: text(stmt, 7)
            ))
        }
        return out
    }

    // MARK: - SQLite helpers

    private func exec(_ sql: String) {
        var err: UnsafeMutablePointer<Int8>?
        if sqlite3_exec(db, sql, nil, nil, &err) != SQLITE_OK {
            let msg = err.map { String(cString: $0) } ?? "?"
            dbLog.error("SQLite error executing statement: \(msg, privacy: .public)")
            sqlite3_free(err)
        }
    }

    @discardableResult
    private func execInt64(_ sql: String, value: Int64) -> Bool {
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
            dbLog.error("SQLite prepare failed: \(String(cString: sqlite3_errmsg(self.db)), privacy: .public)")
            return false
        }
        defer { sqlite3_finalize(stmt) }
        sqlite3_bind_int64(stmt, 1, value)
        guard sqlite3_step(stmt) == SQLITE_DONE else {
            dbLog.error("SQLite step failed: \(String(cString: sqlite3_errmsg(self.db)), privacy: .public)")
            return false
        }
        return true
    }

    /// Returns true if `column` already exists on `table`. Used to make ALTER TABLE
    /// migrations idempotent across launches (SQLite has no ADD COLUMN IF NOT EXISTS).
    private func columnExists(table: String, column: String) -> Bool {
        let sql = "PRAGMA table_info(\(table));"
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return false }
        defer { sqlite3_finalize(stmt) }
        while sqlite3_step(stmt) == SQLITE_ROW {
            if let cstr = sqlite3_column_text(stmt, 1), String(cString: cstr) == column {
                return true
            }
        }
        return false
    }

    private func text(_ stmt: OpaquePointer?, _ idx: Int32) -> String? {
        guard let cstr = sqlite3_column_text(stmt, idx) else { return nil }
        return String(cString: cstr)
    }

    /// Reads a nullable INTEGER column, returning nil for SQL NULL.
    private func optInt64(_ stmt: OpaquePointer?, _ idx: Int32) -> Int64? {
        if sqlite3_column_type(stmt, idx) == SQLITE_NULL { return nil }
        return sqlite3_column_int64(stmt, idx)
    }

    private func bindText(_ stmt: OpaquePointer?, _ idx: Int32, _ s: String) {
        sqlite3_bind_text(stmt, idx, (s as NSString).utf8String, -1, unsafeBitCast(-1, to: sqlite3_destructor_type.self))
    }

    private func bindOptionalText(_ stmt: OpaquePointer?, _ idx: Int32, _ s: String?) {
        if let s = s {
            bindText(stmt, idx, s)
        } else {
            sqlite3_bind_null(stmt, idx)
        }
    }

    private func bindOptionalInt64(_ stmt: OpaquePointer?, _ idx: Int32, _ v: Int64?) {
        if let v = v {
            sqlite3_bind_int64(stmt, idx, v)
        } else {
            sqlite3_bind_null(stmt, idx)
        }
    }
}
