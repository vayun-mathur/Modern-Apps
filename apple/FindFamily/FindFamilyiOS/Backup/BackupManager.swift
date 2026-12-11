import Foundation
import UIKit
import SwiftUI
import UniformTypeIdentifiers
import OSLog

private let backupLog = Logger(subsystem: "cc.findfamily.ios.swift", category: "Backup")

/// Exports a JSON snapshot of the DB (users, waypoints, locationValues, temporaryLinks)
/// and re-imports it. Keeps things simple — no zip dependency, just one JSON file.
enum BackupManager {
    struct Snapshot: Codable {
        var users: [User]
        var waypoints: [Waypoint]
        var locationValues: [LocationValue]
        var temporaryLinks: [TemporaryLink]
        var userid: Int64
    }

    @MainActor
    static func export() async throws -> URL {
        let snap = Snapshot(
            users: Database.shared.usersSubject.value,
            waypoints: Database.shared.waypointsSubject.value,
            locationValues: Database.shared.locationValuesSubject.value,
            temporaryLinks: Database.shared.temporaryLinksSubject.value,
            userid: Networking.shared.userid
        )
        return try await Task.detached(priority: .userInitiated) {
            let encoder = JSONEncoder()
            encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
            encoder.dateEncodingStrategy = .secondsSince1970
            let data = try encoder.encode(snap)
            let url = FileManager.default.temporaryDirectory
                .appendingPathComponent("findfamily-backup-\(Int(Date().timeIntervalSince1970)).json")
            try data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            return url
        }.value
    }

    static func cleanupTemporaryExport(at url: URL) {
        do {
            if FileManager.default.fileExists(atPath: url.path) {
                try FileManager.default.removeItem(at: url)
            }
        } catch {
            backupLog.warning("Could not remove temporary backup file: \(error.localizedDescription)")
        }
    }

    static func `import`(from url: URL) async throws {
        let snap: Snapshot = try await Task.detached(priority: .userInitiated) {
            let needsRelease = url.startAccessingSecurityScopedResource()
            defer { if needsRelease { url.stopAccessingSecurityScopedResource() } }
            let data = try Data(contentsOf: url)
            let decoder = JSONDecoder()
            decoder.dateDecodingStrategy = .secondsSince1970
            return try decoder.decode(Snapshot.self, from: data)
        }.value
        let validWaypoints = snap.waypoints.filter {
            $0.coord.lat.isFinite && $0.coord.lon.isFinite && $0.range.isFinite && $0.range > 0
        }
        let validLocations = snap.locationValues.compactMap { raw -> LocationValue? in
            guard raw.coord.lat.isFinite, raw.coord.lon.isFinite else { return nil }
            var clean = raw
            clean.speed = raw.speed.isFinite ? max(0, raw.speed) : 0
            clean.acc = raw.acc.isFinite ? max(0, raw.acc) : 0
            clean.battery = raw.battery.isFinite ? min(100, max(0, raw.battery)) : 0
            return clean
        }
        Database.shared.importSnapshot(
            users: snap.users,
            waypoints: validWaypoints,
            locationValues: validLocations,
            temporaryLinks: snap.temporaryLinks
        )
    }
}

// MARK: - Document picker wrappers

struct ExportDocumentPicker: UIViewControllerRepresentable {
    let url: URL
    let onDismiss: () -> Void

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let vc = UIDocumentPickerViewController(forExporting: [url], asCopy: true)
        vc.delegate = context.coordinator
        return vc
    }
    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}
    func makeCoordinator() -> Coordinator { Coordinator(onDismiss: onDismiss) }

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let onDismiss: () -> Void
        init(onDismiss: @escaping () -> Void) { self.onDismiss = onDismiss }
        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) { onDismiss() }
        func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) { onDismiss() }
    }
}

struct ImportDocumentPicker: UIViewControllerRepresentable {
    let onPicked: (URL) -> Void

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let vc = UIDocumentPickerViewController(forOpeningContentTypes: [.json], asCopy: true)
        vc.delegate = context.coordinator
        return vc
    }
    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}
    func makeCoordinator() -> Coordinator { Coordinator(onPicked: onPicked) }

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let onPicked: (URL) -> Void
        init(onPicked: @escaping (URL) -> Void) { self.onPicked = onPicked }
        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            if let u = urls.first { onPicked(u) }
        }
        func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {}
    }
}
