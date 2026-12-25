import SwiftUI
import UIKit
import CoreLocation
import UserNotifications

final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        UIDevice.current.isBatteryMonitoringEnabled = true
        // BGTaskScheduler registrations must happen before didFinishLaunchingWithOptions returns.
        LocationService.shared.registerBackgroundTasks()

        // Request notification permission early (best-effort).
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) { _, _ in }

        Task { @MainActor in
            // Kick off the network / identity layer.
            await Networking.shared.start()
            // One long-lived relay socket: connects now if we're in the foreground and
            // whenever the app becomes active (tracking and location wakes also start it).
            RelaySocket.shared.beginLifecycle()
            // Subscribe to sharing-state, saved-place CRUD, power, and connectivity changes first,
            // then start adaptive location tracking only when we're actually sharing with someone.
            LocationService.shared.beginMonitoring()
            LocationService.shared.reconcileSharingState()
        }
        return true
    }
}
