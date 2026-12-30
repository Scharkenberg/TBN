import AVFoundation
import CoreLocation

/// Live messages: iOS lets an app run on after it was left while it follows the location or plays sound. This does so, only to stay awake:
/// the locations go nowhere, the sound is silence.
@MainActor @Observable
final class StayAwake: NSObject, CLLocationManagerDelegate {
    enum Choice: String, CaseIterable, Identifiable {
        case off = "Off", location = "Location", sound = "Silent audio", both = "Both"

        var id: Self { self }
        var locates: Bool { self == .location || self == .both }
        var sounds: Bool { self == .sound || self == .both }
    }

    private(set) var on = false
    /// Location access, as the user or the device has it.
    private(set) var access = CLAuthorizationStatus.notDetermined
    @ObservationIgnored private let manager = CLLocationManager()

    override init() {
        super.init()
        manager.delegate = self
        // Apple's pages promise to keep the app running whatever the accuracy, and suggest 3 km to save power. Its engineers say on the forum
        // that since iOS 16.4 an app with a coarser accuracy than this, or a distance filter, may be put to sleep: staying awake comes first.
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        manager.pausesLocationUpdatesAutomatically = false
        // A call ends the silence, and the system's sound service may start anew.
        for name in [AVAudioSession.interruptionNotification, AVAudioSession.mediaServicesWereResetNotification] {
            Task { for await _ in NotificationCenter.default.notifications(named: name).map({ _ in }) { Sound.resumeSilence() } }
        }
    }

    var refused: Bool { access == .denied || access == .restricted }

    /// The system asks once.
    func ask() { if access == .notDetermined { manager.requestWhenInUseAuthorization() } }

    /// Before the app is out of sight: later iOS would not let the location begin.
    func start(_ choice: Choice) {
        let locates = choice.locates && (access == .authorizedWhenInUse || access == .authorizedAlways)
        guard !on, locates || choice.sounds else { return }
        on = true
        if locates {
            // This alone keeps the app running and shows that it uses the location; no CLBackgroundActivitySession is needed beside it.
            manager.allowsBackgroundLocationUpdates = true
            manager.showsBackgroundLocationIndicator = true
            manager.startUpdatingLocation()
        }
        if choice.sounds { Sound.silence(true) }
    }

    func stop() {
        guard on else { return }
        on = false
        manager.stopUpdatingLocation()
        Sound.silence(false)
    }

    // The manager answers on the thread it was made on: the main one.
    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let now = manager.authorizationStatus
        MainActor.assumeIsolated { access = now }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {}
    nonisolated func locationManager(_ manager: CLLocationManager, didFailWithError error: any Error) {}
}
